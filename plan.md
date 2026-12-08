# Oxide Launcher: Implementation Plan

Name: **Oxide Launcher**, package `dev.oxide.launcher`.
Goal: minimal launcher. Type letters, launch app. No network. Small. Auditable.
Status: M0-M7 are implemented and verified on API 29 and API 37 (section 10).

## 0. Decisions

- Implementation: Rust core + thin Kotlin shell (section 1). No other language/runtime.
- `minSdk` 29 (Android 10), `compileSdk`/`targetSdk` 37 (Android 17). The pinned `uniffi-bindgen-kotlin-jni` backend defaults to `java.lang.ref.Cleaner`, which is API 33, so `core/uniffi.toml` sets `java_8_compatible`: the generated bindings then use a built-in `PhantomReference` cleaner and replace `Reference.reachabilityFence` with a volatile write. The shell's one API 33 call, `OnBackInvokedDispatcher`, is version-gated with an `onBackPressed` fallback, and below API 30 the window asks for `adjustResize` because androidx only reports the IME inset when the window may resize. `RoleManager` (API 29) stays unconditional; private space (API 34/35) is version-gated at runtime (section 11).
- No network, no analytics, no telemetry. No `INTERNET` permission, ever.
- Rust `edition = "2024"`.
- Bindings: UniFFI 0.33 with the JNI Kotlin backend (`uniffi-bindgen-kotlin-jni`), not the JNA backend. No JNA dependency. Fallback: the standard JNA Kotlin backend if the JNI backend proves unusable.

## 1. Rust verdict

Pure Rust launcher: not practical.

- Launcher needs PackageManager, LauncherApps, ShortcutManager, AppWidgetHost, ContactsContract. All Java/Kotlin APIs. Rust reaches them only via JNI, hand-written, unsafe, verbose.
- Rust UI stacks (egui, Slint, Makepad) on Android: weak IME, accessibility (TalkBack), predictive back, widget hosting. Bad fit for home screen.

Recommended split:

- **Kotlin shell**: Activity, views, system APIs, permissions. Thin. No logic.
- **Rust core** via UniFFI: app index, fuzzy search, frecency ranking, persistence, settings schema. Pure functions over plain data. Unit-testable on host without Android.

Honest tradeoffs:

- Memory safety gain is small. Launcher risk surface is Android permissions and exported components, not buffer bugs. Rust core buys testability and clean boundary, not major security.
- Size: Rust `.so` per ABI adds roughly 300 KB to 1 MB. Release ships arm64-v8a only; debug also builds x86_64 so the emulator exercises the same JNI path.
- Build complexity up: NDK, cargo-ndk, 2 toolchains, reproducible build harder.

## 2. Non-goals

- No home-screen grid, wallpaper engine, icon pack marketplace, cloud sync, analytics, ads.
- Web search is in scope, but only as an outbound intent: the app never performs the request itself. It launches `ACTION_VIEW` on the configured engine URL in the user's browser (fallback `ACTION_WEB_SEARCH`). No `INTERNET` permission, ever.

## 3. Architecture

```
README.md                 short overview, permissions and threat model
app/ (Kotlin)
  MainActivity            HOME activity, search box + result list, role prompt
  AppRepository           LauncherApps -> list of Entry -> core; owns the id -> component map
  AppKey                  user serial + package + class -> stable id
  LabelSanitizer          strips control/format chars, truncates by code point
  IconLoader              off-main decode, LruCache
  SearchAdapter           ListAdapter diffed by Entry.id
  WebSearch               outbound search intent; no network access
  CoreHolder              process-wide Core handle; off-main flush
  Settings                app-private preferences: feature toggles + search template
  SettingsActivity        exported="false" settings screen; contact permission flow
  ClockSettingsActivity   exported="false" clock sub-screen; Display / Time / Date controls
  WebSearchSettingsActivity  exported="false" engine, custom URL and web-row switch
  FavouritesSettingsActivity exported="false" order, handedness and visibility switches
  ContactsProvider        ContactsContract -> Entry -> core; owns the id -> contact map
  ContactKey              provider contact id -> stable core id
core/ (Rust, crate `launcher_core`, cdylib + rlib — top-level UniFFI crate)
  entry.rs                Entry/Kind: data the shell hands over
  index.rs                Vec<Entry>, add/remove/update
  search.rs               nucleo-matcher fuzzy + frecency score
  calc.rs                 safe arithmetic evaluation for the calculator row
  history.rs              launch counts, decay, pruning, persistence
  store.rs                postcard file, atomic write
  engine.rs               Core, the stateful facade; the exported surface
  lib.rs                  re-exports + include! of the JNI scaffolding
  build.rs                uniffi_bindgen_kotlin_jni::generate_scaffolding() (JNI, no JNA)
bindgen/ (Rust, bin crate)  uniffi-bindgen-kotlin-jni `bindings` binary
fuzz/ (Rust, not in the workspace)  cargo-fuzz targets: search, calc, store
```

Data flow: shell enumerates apps, pushes `Entry{id, label, package, user, kind}` to core. Query string in, ranked `Vec<Hit>` out. Shell resolves id -> intent, launches, calls `core.record_launch(id)`.

## 4. Security model

Manifest:

- No `INTERNET`, no `QUERY_ALL_PACKAGES`. Use `LauncherApps.getActivityList()`, but declare the `MAIN`/`LAUNCHER` intent in `<queries>`: `LauncherApps` obeys package visibility (the HOME role does not exempt it), so without the declaration only apps the launcher has already interacted with are visible.
- `READ_CONTACTS`: opt-in contact search, requested at runtime only when the user enables it; off by default. Contact rows are never persisted (the core drops `Kind::Contact` on flush) and contact launches are not added to history, so names and ids stay in the provider.
- Only `MainActivity` is exported (HOME needs it). `SettingsActivity` and every sub-screen (`ClockSettingsActivity`, `WebSearchSettingsActivity`, `FavouritesSettingsActivity`), receivers and services: `exported="false"`. Dynamic receivers: `RECEIVER_NOT_EXPORTED`.
- `android:allowBackup="false"`, `dataExtractionRules` excluding all. Or include only settings, never history.
- `usesCleartextTraffic="false"`, `networkSecurityConfig` deny-all (defense in depth).
- No accessibility service and no device admin: every feature stays inside the activity and its permissions.
- `compileSdk`/`targetSdk` = 37 (Android 17). `minSdk` 29 (Android 10). See section 0 for rationale.
- `android:hasFragileUserData="false"`, `android:debuggable` never in release.

Build and supply chain:

- R8 full mode, resource shrinking.
- `cargo-deny` + `cargo-audit` in CI (`ci.sh` and the PR workflow). `Cargo.lock` is committed and every build passes `--locked`.
- Dependencies in core: `uniffi` (`default-features = false`), `uniffi-bindgen-kotlin-jni-runtime`, `nucleo-matcher`, `postcard`, `serde`, `thiserror`. Build-time only: `uniffi-bindgen-kotlin-jni`. Test/bench-only: `proptest`, `tempfile`, `criterion`. Nothing else without review. No JNA.
- Gradle: AndroidX `core-ktx` + `recyclerview` and `kotlinx-coroutines-android`; `junit` is test-only. `androidx.profileinstaller` and `androidx.startup` are excluded from every configuration: the launcher ships no baseline profile or startup initialiser, and their manifest components would otherwise appear in the release APK. Dependency verification is committed in `gradle/verification-metadata.xml` (SHA-256, metadata checked): an unknown or modified artifact fails the build.
- Reproducible builds: fixed NDK version, `--remap-path-prefix`, `SOURCE_DATE_EPOCH`. Two clean release builds are compared byte-for-byte in CI today; target F-Droid reproducible-build verification.
- Sign release with offline key. Publish APK + PGP signature + SHA256: `scripts/sign-release.sh` does the three steps with `apksigner`, `sha256sum` and an optional `gpg --detach-sign`.
- Licence: GPL-3.0-or-later (`LICENSE`, declared in `Cargo.toml`), compatible with F-Droid and with the MPL-2.0 dependencies.
- `unsafe` in Rust core: `#![deny(unsafe_code)]`. The generated JNI scaffolding contains `unsafe` (and is edition-2021-style), so `forbid` is impossible; it is included in a module with `#[allow(unsafe_code)]` + `#[allow(unsafe_op_in_unsafe_fn)]`. Everything hand-written stays denied.

Threat list to cover in tests/review:

- Malicious app label (huge, RTL override, control chars): sanitize and truncate in shell before core.
- Intent injection via exported activity: ignore extras except none. HOME launch takes no input.
- Web search injection: the query is URL-encoded (`Uri.encode`) and only ever handed to `ACTION_VIEW` / `ACTION_WEB_SEARCH`; the app never opens a socket and never holds `INTERNET`.
- Shortcut/intent spoofing: launch only via `LauncherApps.startMainActivity` / `startShortcut`, never raw `Intent` from stored strings.
- Persisted file tamper: postcard decode failure -> reset history, never crash.
- Work profile / private space: keep `UserHandle` in `Entry`, never mix.
- Contact exposure: read only while the opt-in setting is on and `READ_CONTACTS` is held; never baked into the store or history; launches open the system contact card by provider id, never a URI built from stored text.

## 5. Rust core details

`Cargo.toml`:

```toml
[package]
name = "launcher_core"
version = "0.1.0"
edition = "2024"

[lib]
crate-type = ["cdylib", "rlib"]

[dependencies]
uniffi = { version = "0.33", default-features = false }  # drop macro-scaffolding (JNI backend)
uniffi-bindgen-kotlin-jni-runtime = "0.33"
nucleo-matcher = "0.3"
postcard = { version = "1", features = ["alloc"] }
serde = { version = "1", features = ["derive"] }
thiserror = "1"

[build-dependencies]
uniffi-bindgen-kotlin-jni = "0.33"

[profile.release]
opt-level = "z"
lto = true
codegen-units = 1
strip = true
# panic stays "unwind": UniFFI converts panics to exceptions via catch_unwind.
# panic = "abort" would crash whole app on any core panic.
```

`build.rs` calls `uniffi_bindgen_kotlin_jni::generate_scaffolding()`, and `lib.rs` does `include!(concat!(env!("OUT_DIR"), "/uniffi_bindgen_kotlin_jni.uniffi.rs"))`. That is the JNI scaffolding: no `setup_scaffolding!`, no JNA, and no `--language kotlin` CLI step.

Surface sketch:

```rust
#[derive(uniffi::Record, Clone)]
pub struct Entry { pub id: String, pub label: String, pub package: String, pub user: u32, pub kind: Kind }

#[derive(uniffi::Record)]
pub struct Hit { pub id: String, pub score: u32 }

#[derive(uniffi::Object)]
pub struct Core { /* Mutex<Inner> */ }

#[uniffi::export]
impl Core {
    #[uniffi::constructor]
    pub fn open(data_dir: String) -> Result<Arc<Self>, CoreError>;
    pub fn set_entries(&self, entries: Vec<Entry>);
    pub fn search(&self, query: String, limit: u32) -> Vec<Hit>;
    pub fn calculate(&self, query: String) -> Option<String>;
    pub fn record_launch(&self, id: String);
    pub fn flush(&self) -> Result<(), CoreError>;
}
```

Objects are freed by the JVM GC (no `Disposable`); no manual `close()` is needed. `flush()` stays explicit for persistence.

Ranking: `score = fuzzy(query, label) * (1 + ln(1 + decayed_launches))`. Empty query -> top-N by frecency, then label compared without regard to case (the raw label breaks remaining ties). Decay: halve counts every 30 days, lazily at read time. The query is literal text (`Pattern::new(..., AtomKind::Fuzzy)`), not nucleo's CLI syntax: `!`, `^`, `$`, `'` and `\` match as typed.

Persistence: write temp file, `fsync`, rename, then best-effort `fsync` of the parent directory. File in app-private `filesDir`, refused above 8 MiB. History is a `BTreeMap`, so identical state serialises to identical bytes; `flush()` prunes first (records whose decayed count is zero are dropped, then a 10 000-record cap keeps the most frecency). The snapshot is version 2: it adds the favourite app ids in carousel order, and version 1 files are upgraded on read with an empty favourite set, so an update keeps the entries and history instead of starting over.

Tests (host, `cargo test`): ranking order, unicode/RTL/emoji labels, empty query, tie-breaks, literal pattern characters, decay/prune, corrupt-file recovery, proptest on query strings. Section 8 covers the full strategy and determinism rules (injected clock, golden fixtures).

## 6. Android shell details

HOME activity:

```xml
<activity
    android:name=".MainActivity"
    android:exported="true"
    android:launchMode="singleTask"
    android:stateNotNeeded="true"
    android:windowSoftInputMode="adjustResize"
    android:theme="@style/Theme.Launcher">
    <intent-filter>
        <action android:name="android.intent.action.MAIN" />
        <category android:name="android.intent.category.HOME" />
        <category android:name="android.intent.category.DEFAULT" />
    </intent-filter>
</activity>
```

Points:

- `LauncherApps.registerCallback` for install/uninstall/update; debounce (300 ms) and re-enumerate all profiles, swapping the id -> component map atomically so a launch on the main thread never sees a half-built catalogue.
- `LauncherApps.getProfiles()` for work profile and private space; key rows by user *serial number* (stable across reboots), not profile index; badge icons via `getBadgedIcon`.
- UI: a bottom-anchored `EditText` with a `RecyclerView` above it. The empty query is the home screen: no app rows, just the optional clock and the pinned carousel. Typing brings up the app list, whose results stack upward so the top-ranked row sits nearest the thumb and the box rides above the keyboard. The box keeps focus on arrival but the IME stays closed until it is tapped, so the keyboard does not cover half the app list. Edge-to-edge (status, navigation and IME insets), `OnBackInvokedCallback` (predictive back), TalkBack labels, large font scaling.
- Favourites: long-press an app row for an Add/Remove favourite dialog. Pinned apps form a horizontal carousel directly above the search box on the empty query; new pins append to the end, and long-pressing an icon picks it up. While the finger stays over the carousel the rows move under it, and releasing there stores the new order; leaving the carousel shows a rust "Release to remove" sheet over the search box and releases unpins the app. The carousel is a home dock, so it hides while a query is typed and the space goes to the results; "Show while searching" (Settings → Favourites settings) keeps it in reach instead. When it stays visible, usage order still comes from the empty-query ranking, not from the current matches. Favourites are app ids only (a contact can never be pinned), kept in carousel order and living in the core store, not in the history file.
- Carousel order: manual by default, so pins stay where they were dragged. "Most used first" (Settings → Favourites settings) instead ranks the pins by frecency, reusing the empty-query ranking; dragging is disabled in that mode, with a toast pointing back to the setting. Handedness anchors the carousel and its first slot to the thumb side: right-handed (the default) mirrors the layout so slot 0 is on the right edge, left-handed leaves it on the left.
- Empty query: no app rows; the core still ranks the full launchable-app catalogue (most-frecent first, then by label) for the carousel's usage mode. A typed query shows the best matches, capped at 50; it is the only way to browse the app list.
- Clock: a home-screen `TextView` above the empty result area, ticking once a second off the main looper and hidden while a query is typed. Settings → Clock opens a dedicated screen: Display (on/off, small/medium/large, white/rust/dim), Time (12/24-hour, seconds) and Date (on/off, locale-aware short/medium/long/full style). It is shell-only UI; the core's injected `Clock` stays a determinism seam and is not user-configurable.
- Wallpaper: transparent window, `windowShowWallpaper=true`. No wallpaper code.
- Icons: decode off main thread, `LruCache`, size by `ActivityManager.getLauncherLargeIconSize()`.
- Kill-safe: all state in core file; no singleton assumptions across process death.
- Set-as-default prompt via `RoleManager.ROLE_HOME`, on a fresh start only. It must be a **result-bearing** launch (`startActivityForResult`): the permission controller resolves the requester with `Activity.getCallingPackage()`, which is null for a plain `startActivity`, and then silently ignores the request.
- Label: `Oxide Launcher` (`app_name`); the package id stays `dev.oxide.launcher`.
- Web search: show a "Search the web for <query>" row whenever the query is non-empty (no weak-match heuristic), but only when a handler exists. It is appended last, so in the upward stack it sits at the far end, out of the way of the top-ranked match. Fire `ACTION_VIEW` on the configurable search URL first (default a privacy-respecting engine), so the engine chosen in Settings is used; if no browser handles it, fall back to `ACTION_WEB_SEARCH` with the query. A query that is itself a full `http`/`https` URL (scheme, host, no whitespace or embedded credentials) is a destination rather than a search: it replaces the web-search row with an "Open <url>" row shown first, which fires `ACTION_VIEW` on the address verbatim, so tapping a typed link never wraps it in the engine. Bare hosts stay searches; no DNS lookup decides. The app performs no DNS or HTTP. Declare the `https` `ACTION_VIEW` and `ACTION_WEB_SEARCH` intents in `<queries>` so `queryIntentActivities` can answer without `QUERY_ALL_PACKAGES`; catch `ActivityNotFoundException`/`SecurityException` and tell the user.
- Calculator: when the query is a complete arithmetic expression, show `<expression> = <result>` as the first row, evaluated locally by the core's `calc` parser (no network, no permission). Tapping the row copies the result; `None` for anything incomplete, division by zero, or a non-finite result, so app names never produce a calculator row. The parser is total (no panics), caps input length and parenthesis depth, and rejects rather than guesses.
- Contacts: opt-in and off by default. Enabling asks for `READ_CONTACTS` at runtime; a denied request leaves the feature off and says why. Names are read in the shell, sanitized like app labels, and ranked by the core; only a non-empty query can return them (the empty-query list excludes `Kind::Contact`). Tapping a row opens the system contact card; contact launches are not recorded and contact rows are never persisted. A content observer keeps the index current while the feature is on.
- Settings: a small `exported="false"` activity with web-search, calculator, contacts, carousel-order, handedness, show-while-searching and clock toggles and the search-engine URL template. The template must be an absolute `https` URL with exactly one `{query}` placeholder; the shell substitutes `Uri.encode(query)` literally, so no format specifiers or alternate schemes reach the browser. Values live in app-private `SharedPreferences` (`allowBackup="false"`, so they never leave the device); an invalid edit is rejected and the last valid template stays active.
- Settings layout: the landing screen is grouped into Search, Results, Favourites and Clock sections, each sub-screen row carrying a title and a description of what it contains. Web search opens a screen with the engine spinner (DuckDuckGo default, Google, Bing, Brave Search, Startpage and Custom) and the custom URL field, shown only for Custom. Favourites opens a screen with the order, handedness and visibility switches. Clock opens a screen grouped into Display (show/size/colour), Time (12/24-hour, seconds) and Date (show, style). There is no Save button: every control writes straight to `SharedPreferences`, and the URL commits on Done, focus loss or leaving the screen. All five activities inset their content below the status bar and above the navigation bar themselves, and the launcher lifts its bottom search box above the keyboard with the IME inset, since the window is edge-to-edge on targetSdk 37.

## 7. Build pipeline and CI

Local build — one entry point so humans and agents run the same commands:

- One script, `./ci.sh`, runs exactly what CI runs (fmt check, clippy, tests, Android lint + JVM tests). No extra task runner. Document the individual commands in `AGENTS.md` (section 9).
- Rust -> Android: `cargo-ndk -t arm64-v8a -t x86_64 -o <build-dir>/generated/jniLibs build --release`. Release packages arm64 only; debug also packages x86_64 so the emulator runs the same JNI path.
- Kotlin bindings (JNI backend): `cargo run -p bindgen -- bindings src:launcher_core <out-dir>`. The `bindgen` binary depends on `uniffi-bindgen-kotlin-jni` and calls `uniffi_bindgen_kotlin_jni::main`. Bindings are generated, never committed.
- No JNA: the shell must not pull `net.java.dev.jna:jna`. Today it is simply absent from the dependency graph; CI asserts it stays absent from the release runtime classpath.
- Gradle wires both before `preBuild` via plain Exec tasks (fewer moving parts than `org.mozilla.rust-android-gradle`).
- One universal APK per build type, no ABI splits yet; F-Droid parity is the eventual goal.
- Pin every tool that produces artifacts: Gradle wrapper, AGP, NDK, `cargo-ndk`, `cargo-fuzz`, `cargo-deny`. Bump deliberately, in their own commits, never implicitly. Follow the Rust `stable` channel (via `rust-toolchain.toml`) rather than a dated pin; the MSRV lives in `Cargo.toml`.

CI (GitHub Actions), required on every PR. Pin actions by commit SHA; cache with `Swatinem/rust-cache` and `gradle/actions/setup-gradle`. Pinned versions: Gradle 9.7.1 (wrapper, with `distributionSha256Sum`), AGP 9.5.3 with its built-in Kotlin (KGP 2.2.10, no separate Kotlin plugin), build-tools 36.0.0, NDK 27.1, `cargo-ndk` 4.1.2, Rust `stable`.

Implemented today (`.github/workflows/ci.yml`):

- Rust: `cargo fmt --all -- --check`, `cargo clippy --workspace --all-targets --locked -- -D warnings`, `cargo test --workspace --locked` (includes doc tests), `cargo build --workspace --release --locked`, `cargo audit` against `Cargo.lock`, and `cargo deny check` for licences, duplicate/wildcard requirements and unknown sources.
- Android: `./gradlew :app:lintDebug :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease`. The Gradle Rust tasks run `cargo ndk` and `bindgen` themselves; debug packages arm64-v8a + x86_64, release arm64 only. Test-only Android dependencies are `androidx.test:runner`, `androidx.test.ext:junit`, `espresso-core` and `espresso-intents`; they are not in the app.
- Manifest invariant: `scripts/apk-audit.py` reads the release APK with `aapt2` and fails on any permission outside the inventory (`READ_CONTACTS` plus AndroidX's synthetic receiver permission; `INTERNET` and `QUERY_ALL_PACKAGES` are called out explicitly), any component outside the declared activities/services, a missing `MAIN`/`LAUNCHER` declaration in `<queries>`, a debuggable or backup-enabled application, cleartext traffic, or an APK over 1.5 MB. Providers and receivers are expected to be absent, so a dependency that quietly adds one fails the build.
- Size budget: the release APK must stay at or under 1.5 MB (1,572,864 bytes) and `liblauncher_core.so` at or under 800 KB.
- No-JNA assertion: the release runtime classpath is scanned for `net.java.dev.jna`.
- Generated bindings are never committed: CI fails if `core/generated` is tracked, and regenerating them must match the Gradle output byte-for-byte.
- Reproducible build: after a clean rebuild, the unsigned release APK must be byte-identical to the first build.
- Instrumentation: a separate CI job boots an API 29 and an API 37 `google_apis` x86_64 emulator and runs `:app:connectedDebugAndroidTest` on each; the tests grant `ROLE_HOME` through the shell and wake the device themselves.
- Independent static scan: `scripts/security-scan.py` runs `mobsfscan` (with `semgrep`) over the Kotlin/Rust sources and the merged release manifest, fails on ERROR/WARNING findings, prints every finding and uploads the JSON report. It runs after the release build in the Android job; `ci.sh` runs it when `mobsfscan` is on PATH.
- Dependency verification: `gradle/verification-metadata.xml` pins the SHA-256 of every Maven artifact and its metadata; an unknown or modified artifact fails any Gradle task.
- Promotion site: `site/` holds the copy, palette, markup and screenshots; `scripts/build-site.py` renders them into a self-contained `site/dist` (inlined CSS, local assets, no scripts, webfonts or external requests) and fails on unrendered tokens, broken links or placeholder URLs. `site/tests` covers the renderer, WCAG contrast of the palette, output invariants and the version/minSdk wiring. `.github/workflows/pages.yml` builds with `--strict` (real repository URL, https base URL) and deploys to GitHub Pages; local builds are `noindex`.
- `./ci.sh` runs the same Rust and Android checks locally (including `cargo audit`, `cargo deny`, the APK audit, the search budget and the bindings diff), plus the site generator tests and build, and is the command agents run before finishing.

Deferred (not in the definition of done):

- Historical benchmark trend tracking (the absolute 10 ms budget is enforced today).
- Install/uninstall instrumentation needs a fixture APK.

CI is the source of truth: a change is not done until `./ci.sh` passes locally and the PR pipeline is green.

## 8. Testing

Layers, cheapest first:

- Host unit tests (`cargo test`, no Android): index add/remove/update, ranking order, score normalization, tie-breaks, empty query, unicode/RTL/emoji labels, favourite toggle, append-on-pin order, reorder persistence (including stale and duplicate ids), the version 1 store upgrade, and corrupt-file recovery. Label sanitization (control/format chars, truncation) is covered by JVM unit tests because it lives in the shell.
- Property tests (`proptest`): arbitrary query strings never panic; scores are finite and totally ordered; every returned `Hit.id` exists in the entry set.
- Determinism: frecency decay takes a `trait Clock`; core logic never calls `SystemTime::now()`. Tests inject a fixed clock, so results are reproducible across machines.
- Fuzz (`cargo-fuzz`): `fuzz/fuzz_targets/{search,calc,store}.rs` drive arbitrary queries, calculator input and stored bytes through the same code paths the app uses; `store::decode` is public so the decoder can be fuzzed in memory. A nightly workflow runs each target for 60 seconds (`-max_total_time=60`); run a longer pass locally when touching those paths. Corpora and artifacts stay ignored.
- Benchmarks (`criterion`): `core/benches/search.rs` builds a deterministic 10k-entry catalogue (plus frecency on the first hundred) and times a 3-letter query, the empty query and a no-match query. On the host, release profile: about 2.2 ms, 1.4 ms and 0.7 ms respectively, inside the 10 ms budget. `scripts/bench-budget.py` runs the benchmark and fails CI if any case exceeds 10 ms; historical trend tracking is not implemented.
- Fixtures: `core/tests/fixtures/labels.txt` is the small shared label list today; the adversarial golden set (very long names, RTL, emoji, duplicates) is planned.
- Android instrumentation (`androidTest`): `MainActivityTest` grants `ROLE_HOME` through the shell, wakes the device, resets settings, then checks that the app list enumerates but the home screen shows no app rows until a query is typed, the calculator row appears for `2*(3+4)` and not for `1/0`, the web-search row carries the typed query, the configured engine's `ACTION_VIEW` intent carries the encoded query, when no browser handles it the `ACTION_WEB_SEARCH` fallback carries the query as `SearchManager.QUERY`, and a typed full URL shows the direct "Open" row instead and fires its address verbatim. It also checks that the bottom search box sits below the upward-stacked results with position 0 nearest, that typed results stack upward and clear when the box is emptied, that the clock is shown on the home screen, hides while typing and honours the 24-hour/seconds/date/off, size, colour and date-pattern options, that the IME stays closed until the box is tapped, that back clears the query and never finishes the launcher, that long-pressing a row pins it to the carousel, that dragging an icon reorders the carousel and dropping one outside unpins it, that the app-row dialog unpins, that the carousel hides while typing by default but stays visible with the setting on (keeping its home order even when the query matches nothing), that the calculator is first and the web row last, that the content is edge-to-edge with the status bar inset applied once, and that the IME inset wins over the navigation bar. `SettingsActivityTest` checks the section headers, the described rows opening the right sub-screens and edge-to-edge content with one inset. `WebSearchSettingsActivityTest` checks the web-row default, that choosing Bing persists its template and hides the custom field, and that a custom URL is rejected then autosaved. `FavouritesSettingsActivityTest` checks the order/handedness/visibility defaults and persistence; `ClockSettingsActivityTest` covers the clock controls. `RoleRequestTest` drops the role, stubs the system dialog and asserts the `REQUEST_ROLE` intent names `ROLE_HOME`, then restores the role. CI runs `connectedDebugAndroidTest` on API 29 and API 37 `google_apis` emulators. Still not covered: install/uninstall callbacks (they need a fixture APK).
- APK invariants: the manifest/permission assertions in `scripts/apk-audit.py`, plus the instrumented tests, which run with no network permission because the APK never requests `INTERNET`.

Current coverage: the host `cargo test` suite (ranking including contact exclusion, decay/prune, persistence and corrupt-file recovery including contact rows never reaching the store, calculator evaluation including depth/length limits and a proptest on arbitrary input, proptest on queries) plus JVM unit tests for `AppKey`, `ContactKey`, `LabelSanitizer` and `SearchUrl` (including the built-in engine table) and instrumented tests for enumeration, the app list appearing only while typing, the home-screen clock and its format options, the favourite carousel pin/unpin flow, drag reordering and drop-outside removal, usage ordering and right/left handedness anchoring (with drags ignored in usage mode), the carousel staying visible during a search, the bottom-bar layout and single inset, the calculator/web order, the calculator row, the web-search row, the typed-URL direct link, the configured-engine `ACTION_VIEW` and its system-search fallback, the settings landing-screen rows, the web-search sub-screen (engine picker and URL autosave), the favourites sub-screen switches, the clock sub-screen and all its controls with locale date styles, and the first-run role request. A manual emulator pass on API 36.1 (x86_64) covers enumeration, search, launch, frecency re-ranking, history across force-stop, the web-search intent, granting `ROLE_HOME`, the bottom-bar layout and IME placement, the calculator row, pinning and unpinning through the long-press dialog with the carousel above the box, dragging icons to reorder and dropping one outside to unpin, usage ordering with both handedness anchors, the settings screen (sections, all toggles, engine picker, autosaved custom URL, invalid-URL error with the last valid template kept, and system-bar insets), and contacts (permission grant, denial, revocation, search, contact-card launch, and toggling off). The API 29 CI leg runs the same instrumentation, including the edge-to-edge and inset assertions.

## 9. LLM-assisted development

Expect this repo to be built largely with LLM agents. Shape it for that:

- `AGENTS.md` at the root is the single source of commands (build/test/lint/bindings/`ci`), the layout, the "never commit generated code" rule, and the rule "add a dependency only after updating section 4."
- One deterministic entry point: `./ci.sh` runs exactly what CI runs. Agents run it before finishing; no bespoke commands.
- Host-testable core: every `core/` module is pure and covered by `cargo test`, so an agent can iterate without a device. Every behaviour change lands with a test in the same change.
- Deterministic tests and fixtures (section 8): an agent can verify behaviour without flaky time or ordering.
- Small, self-contained modules over shared mutable state: `index.rs`, `search.rs`, `history.rs`, `store.rs` (section 3) are natural, independently reviewable agent tasks.
- Guardrails, not trust: generated code is untrusted input to review; `#![deny(unsafe_code)]` (the only allow is scoped to the generated scaffolding), pinned deps, the manifest-invariant job, and `cargo-deny`/`audit`/dependency verification all run in CI and block the merge.
- Keep context in-repo and current: `plan.md` (this file), `AGENTS.md`, and the threat model are the working spec; update them when behaviour changes.
- No invented versions or tool names: versions live in `rust-toolchain.toml`, the Gradle version catalog, and the pinned dependency list; agents read them, they don't guess.
- Review gate: LLM-authored changes ship only through a human-reviewed PR with a green pipeline.

## 10. Milestones

1. **M0, 2-3 d — done**: Lock the manifest/permission list and exported-component inventory. Pin `uniffi`, `uniffi-bindgen-kotlin-jni`, NDK, and AGP; track the Rust stable channel in `rust-toolchain.toml`. Spike the JNI bindgen end-to-end on a hello-world (one object, one record) before committing to it. Stand up `ci.sh`, `AGENTS.md`, and the CI skeleton (section 7) so every later milestone lands green. Confirm `minSdk` 29 device coverage and settle the unsafe policy (`#![deny(unsafe_code)]` with a scoped allow for the generated scaffolding; `forbid` is impossible).
2. **M1, 3-4 d — done**: Core crate: index, search, tests on host. No Android.
3. **M2, 3-4 d — done**: Android skeleton, HOME role, enumerate apps via `LauncherApps`, launch app, UniFFI wired, ABI builds.
4. **M3, 3 d — done**: Frecency history + persistence, install/uninstall callbacks, icons.
5. **M4, 2-3 d — done**: work profile/private space, badged icons, predictive back, TalkBack labels/large fonts and the settings screen.
6. **M5, 2-3 d — done**: web search (outbound intent), the calculator and opt-in contacts are in. Each stays behind a setting, each with its own permission rationale.
7. **M6, 3 d — done**: `cargo audit`, `cargo deny`, Gradle dependency verification, no-JNA, generated-bindings and bindings-reproducibility checks, the APK/`.so` size budget, a deterministic APK audit, an independent mobsfscan pass, a reproducible release build, the README threat model, a criterion benchmark whose 10 ms budget CI enforces, a nightly fuzz smoke and an API 29 + API 37 instrumentation matrix (including the fired web-search intent, its fallback and the first-run role request) are in. Historical benchmark trends and the install/uninstall instrumentation were deferred; neither is in the definition of done (section 12).
8. **M7 — done**: GPL-3.0-or-later, `CHANGELOG.md`, fastlane title/descriptions/changelogs, the release checklist in `docs/release.md`, and offline signing through `scripts/sign-release.sh` (tested with a throwaway key). The only open follow-up is the fdroiddata merge request, which lives outside this repository.

Total: roughly 3-4 weeks solo part-time to usable; M0-M3 gives daily-drivable build.

## 11. Risks

- Rust adds size and build friction. Revisit after M2 with a measured APK size report.
- Android launcher edge cases (profiles, shortcuts, OEM quirks) dominate effort, not search.
- UniFFI version churn: pin the version, regenerate bindings in CI, never commit generated code. The 0.33 JNI backend defaults to `java.lang.ref.Cleaner` (API 33); `java_8_compatible` in `core/uniffi.toml` swaps in a built-in `PhantomReference` cleaner, which is what keeps `minSdk` 29. The JNA fallback remains the escape hatch if the JNI backend proves unusable.
- `uniffi-bindgen-kotlin-jni` is experimental (Mozilla's own label) and sparsely documented. Pin 0.33.x exactly, keep the standard JNA Kotlin backend as the documented fallback, and keep the exported API small so a switch stays cheap.

## 12. Definition of done

- Cold start to usable search < 300 ms on mid-range device.
- APK < 1.5 MB arm64-only, with a per-component budget (core `.so`, AndroidX, resources) tracked in CI. No JNA artifact (the JNA backend would add roughly 1.5 MB of code). Current release: 995 KB, `lib/arm64-v8a/liblauncher_core.so` 608 KB.
- Manifest: no dangerous permission is requested or used by default (`READ_CONTACTS` is declared for the opt-in contacts feature and requested only when enabled), and no exported component beyond the HOME activity.
- `./ci.sh` green: `cargo fmt --check`, `clippy -D warnings`, `cargo test`, `cargo audit`, Gradle `lint`/unit tests, cross-compile, the APK audit, the search budget and the size budget.
- Web search offers a row for a non-empty query when enabled (the default) and opens the browser with a URL-encoded query; the release APK still requests no `INTERNET` permission.
- The calculator evaluates arithmetic locally: complete expressions yield a result row, incomplete ones do not, and no permission or network is involved.
- Instrumentation tests pass on the CI emulators (API 29 and API 37).
- Clean `cargo audit` (warnings reviewed), `cargo deny`, a mobsfscan report with no ERROR/WARNING findings, Gradle dependency verification, and a clean nightly fuzz smoke.
- Reproducible build: two clean builds produce byte-identical unsigned APKs.

Current state: the size, manifest, `./ci.sh` (including `cargo audit`, `cargo deny` and bindings reproducibility), dependency verification, no-JNA, generated-bindings, APK-audit, search-budget enforcement, reproducible-build, fuzz, mobsfscan, API 29 + 37 instrumentation, web-search, licence and release-metadata items hold. M7 is complete; the only follow-up is the fdroiddata merge request.
