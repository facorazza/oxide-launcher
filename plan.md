# Minimal Search Launcher: Implementation Plan

Working name: `ferrous-launcher` (rename freely).
Goal: minimal launcher. Type letters, launch app. No network. Small. Auditable.

## 0. Decisions

- Implementation: Rust core + thin Kotlin shell (section 1). No other language/runtime.
- `minSdk` 33 (Android 13), `targetSdk` = latest stable at release. The pinned `uniffi-bindgen-kotlin-jni` backend uses `java.lang.ref.Cleaner` for object lifetime, which is API 33; on a lower `minSdk` the generated scaffolding fails at class initialisation and the launcher crashes. `minSdk` 33 also makes `GLOBAL_ACTION_LOCK_SCREEN` (API 28), `RoleManager` (API 29) and predictive back (API 33) unconditional; private space (API 34/35) stays version-gated at runtime. Revisit if the backend gains a guarded `Cleaner` or the JNA fallback is taken (section 11).
- No network, no analytics, no telemetry. No `INTERNET` permission, ever.
- Rust `edition = "2024"`.
- Bindings: UniFFI 0.33 with the JNI Kotlin backend (`uniffi-bindgen-kotlin-jni`), not the JNA backend. No JNA dependency. Fallback: the standard JNA Kotlin backend if the JNI backend proves unusable.

## 1. Rust verdict

Pure Rust launcher: not practical.

- Launcher needs PackageManager, LauncherApps, ShortcutManager, AppWidgetHost, ContactsContract, AccessibilityService (double-tap lock). All Java/Kotlin APIs. Rust reaches them only via JNI, hand-written, unsafe, verbose.
- Rust UI stacks (egui, Slint, Makepad) on Android: weak IME, accessibility (TalkBack), predictive back, widget hosting. Bad fit for home screen.

Recommended split:

- **Kotlin shell**: Activity, views, system APIs, permissions. Thin. No logic.
- **Rust core** via UniFFI: app index, fuzzy search, frecency ranking, persistence, settings schema. Pure functions over plain data. Unit-testable on host without Android.

Honest tradeoffs:

- Memory safety gain is small. Launcher risk surface is Android permissions and exported components, not buffer bugs. Rust core buys testability and clean boundary, not major security.
- Size: Rust `.so` per ABI adds roughly 300 KB to 1 MB. Ship arm64-v8a only plus optional armeabi-v7a/x86_64 splits.
- Build complexity up: NDK, cargo-ndk, 2 toolchains, reproducible build harder.

## 2. Non-goals

- No home-screen grid, wallpaper engine, icon pack marketplace, cloud sync, analytics, ads.
- Web search is in scope, but only as an outbound intent: the app never performs the request itself. It launches `ACTION_WEB_SEARCH` (fallback `ACTION_VIEW`) in the user's browser. No `INTERNET` permission, ever.

## 3. Architecture

```
app/ (Kotlin)
  MainActivity            HOME activity, search box + result list
  AppRepository           LauncherApps -> list of AppEntry -> core
  IconLoader              LRU bitmap cache, adaptive icons
  ContactsProvider        optional, runtime permission
  SettingsActivity
  LockService             optional AccessibilityService (double-tap lock)
  WebSearch               builds the outbound search intent; no network access
core/ (Rust, crate `launcher_core`, cdylib + rlib — top-level UniFFI crate)
  index.rs                Vec<Entry>, add/remove/update
  search.rs               nucleo-matcher fuzzy + frecency score
  history.rs              launch counts, decay, persistence
  store.rs                postcard file, atomic write
  lib.rs                  #[uniffi::export] surface + include! of JNI scaffolding
  build.rs                uniffi_bindgen_kotlin_jni::generate_scaffolding() (JNI, no JNA)
bindgen/ (Rust, bin crate)  uniffi-bindgen-kotlin-jni `bindings` binary
```

Data flow: shell enumerates apps, pushes `Entry{id, label, package, user, kind}` to core. Query string in, ranked `Vec<Hit>` out. Shell resolves id -> intent, launches, calls `core.record_launch(id)`.

## 4. Security model

Manifest:

- No `INTERNET`, no `QUERY_ALL_PACKAGES`. Use `LauncherApps.getActivityList()`; launcher role sees launchable apps without it.
- `READ_CONTACTS` optional, runtime-requested, feature off by default.
- Only `MainActivity` exported (HOME needs it). `SettingsActivity`, receivers, services: `exported="false"`. Dynamic receivers: `RECEIVER_NOT_EXPORTED`.
- `android:allowBackup="false"`, `dataExtractionRules` excluding all. Or include only settings, never history.
- `usesCleartextTraffic="false"`, `networkSecurityConfig` deny-all (defense in depth).
- AccessibilityService: separate opt-in, `canRetrieveWindowContent="false"`, only `GLOBAL_ACTION_LOCK_SCREEN` (API 28+; satisfied by `minSdk` 33). Prefer `DeviceAdmin`-free path. Document why in README. If unneeded, omit entirely (removes most scary scanner flags).
- `targetSdk` = latest stable at release. `minSdk` 33 (Android 13). See section 0 for rationale.
- `android:hasFragileUserData="false"`, `android:debuggable` never in release.

Build and supply chain:

- R8 full mode, resource shrinking.
- `cargo-deny` + `cargo-audit` in CI. Pin versions, commit `Cargo.lock`, `--locked`.
- Dependencies in core: `uniffi` (`default-features = false`), `uniffi-bindgen-kotlin-jni-runtime`, `nucleo-matcher`, `postcard`, `serde`, `thiserror`. Build-time only: `uniffi-bindgen-kotlin-jni`. Nothing else without review. No JNA.
- Gradle: dependency verification (`gradle/verification-metadata.xml`), Kotlin deps minimal (AndroidX core, appcompat optional). `junit` is test-only.
- Reproducible builds: fixed NDK version, `--remap-path-prefix`, `SOURCE_DATE_EPOCH`. Target F-Droid reproducible-build verification.
- Sign release with offline key. Publish APK + PGP signature + SHA256.
- `unsafe` in Rust core: `#![deny(unsafe_code)]`. The generated JNI scaffolding contains `unsafe` (and is edition-2021-style), so `forbid` is impossible; it is included in a module with `#[allow(unsafe_code)]` + `#[allow(unsafe_op_in_unsafe_fn)]`. Everything hand-written stays denied.

Threat list to cover in tests/review:

- Malicious app label (huge, RTL override, control chars): sanitize and truncate in shell before core.
- Intent injection via exported activity: ignore extras except none. HOME launch takes no input.
- Web search injection: the query is URL-encoded (`Uri.encode`) and only ever handed to `ACTION_WEB_SEARCH` / `ACTION_VIEW`; the app never opens a socket and never holds `INTERNET`.
- Shortcut/intent spoofing: launch only via `LauncherApps.startMainActivity` / `startShortcut`, never raw `Intent` from stored strings.
- Persisted file tamper: postcard decode failure -> reset history, never crash.
- Work profile / private space: keep `UserHandle` in `Entry`, never mix.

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
pub struct Entry { pub id: String, pub label: String, pub package: String, pub user: u32 }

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
    pub fn record_launch(&self, id: String);
    pub fn flush(&self) -> Result<(), CoreError>;
}
```

Objects are freed by the JVM GC (no `Disposable`); no manual `close()` is needed. `flush()` stays explicit for persistence.

Ranking: `score = fuzzy(query, label) * (1 + ln(1 + decayed_launches))`. Empty query -> top-N by frecency. Decay: halve counts every 30 days, lazily at load.

Persistence: write temp file, `fsync`, rename. File in app-private `filesDir`. Cap size.

Tests (host, `cargo test`): ranking order, unicode labels, empty query, 10k entries search < 5 ms, corrupt file recovery, proptest on query strings. Section 8 covers the full strategy and determinism rules (injected clock, golden fixtures).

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

- `LauncherApps.registerCallback` for install/uninstall/update; debounce, push delta to core.
- `LauncherApps.getProfiles()` for work profile and private space; badge icons via `getBadgedIcon`.
- UI: single `EditText` + `RecyclerView`. Edge-to-edge, `OnBackInvokedCallback` (predictive back), TalkBack labels, large font scaling.
- Wallpaper: transparent window, `windowShowWallpaper=true`. No wallpaper code.
- Icons: decode off main thread, `LruCache`, size by `ActivityManager.getLauncherLargeIconSize()`.
- Kill-safe: all state in core file; no singleton assumptions across process death.
- Set-as-default prompt via `RoleManager.ROLE_HOME`.
- Web search: always show a "Search the web for <query>" row pinned to the bottom whenever the query is non-empty (no weak-match heuristic). Fire `ACTION_WEB_SEARCH` first; if nothing handles it, fall back to `ACTION_VIEW` on a user-configurable search URL (default a privacy-respecting engine). The app performs no DNS or HTTP. Declare the `https` `ACTION_VIEW` and `ACTION_WEB_SEARCH` intents in `<queries>` so a handler can be checked; catch `ActivityNotFoundException` and hide the row.

## 7. Build pipeline and CI

Local build — one entry point so humans and agents run the same commands:

- One script, `./ci.sh`, runs exactly what CI runs (fmt check, clippy, tests, Android lint + JVM tests). No extra task runner. Document the individual commands in `AGENTS.md` (section 9).
- Rust -> Android: `cargo-ndk -t arm64-v8a -t x86_64 -o app/src/main/jniLibs build --release`. Release packages arm64 only; debug also packages x86_64 so the emulator can run the same JNI path.
- Kotlin bindings (JNI backend): `cargo run -p bindgen -- bindings src:launcher_core <out-dir>`. The `bindgen` binary depends on `uniffi-bindgen-kotlin-jni` and calls `uniffi_bindgen_kotlin_jni::main`. Bindings are generated, never committed.
- No JNA: the shell must not pull `net.java.dev.jna:jna`. This is a property of the JNI backend and is enforced in CI.
- Gradle wires both before `preBuild` via plain Exec tasks (fewer moving parts than `org.mozilla.rust-android-gradle`).
- ABI splits in Gradle; ship a universal APK for F-Droid parity.
- Pin every tool that produces artifacts: Gradle wrapper, AGP, NDK, `cargo-ndk`, `cargo-fuzz`, `cargo-deny`. Bump deliberately, in their own commits, never implicitly. Follow the Rust `stable` channel (via `rust-toolchain.toml`) rather than a dated pin; the MSRV lives in `Cargo.toml`.

CI (GitHub Actions), required on every PR. Pin actions by commit SHA; cache with `Swatinem/rust-cache` and `gradle/actions/setup-gradle`.

- Rust: `cargo fmt --check`, `cargo clippy --all-targets -- -D warnings`, `cargo test --locked`, `cargo test --doc`, `cargo deny check`, `cargo audit`.
- Bindings drift: regenerate Kotlin bindings and `git diff --exit-code` — fails when a Rust change wasn't reflected in the build.
- No-JNA: assert `net.java.dev.jna:jna` is absent from the runtime classpath (guards the JNI-backend decision).
- Android: `./gradlew lint testDebugUnitTest assembleDebug assembleRelease`.
- Cross-compile: build the core `.so` for every target ABI, then assert each is present in the release APK.
- Manifest invariants: `aapt2 dump permissions` / `apkanalyzer` on the release APK asserts **no `INTERNET`** and no dangerous permissions by default; fail on regression. This is the plan's headline claim, so it is enforced, not documented.
- Size: report APK + per-ABI `.so` size against the section 12 budget; fail on overage and comment the diff on the PR.
- Reproducible build: rebuild with fixed `SOURCE_DATE_EPOCH` and `--remap-path-prefix`, compare SHA256 to the release artifact.
- Scanner: `apkanalyzer`; optional MobSF, fail on high.
- Scheduled (nightly): `cargo fuzz` smoke for a fixed budget; `cargo bench` trend for 10k-entry search.
- Artifacts on tags: signed APK + SHA256 + PGP signature + test/size reports.

CI is the source of truth: a change is not done until `./ci.sh` passes locally and the PR pipeline is green.

## 8. Testing

Layers, cheapest first:

- Host unit tests (`cargo test`, no Android): index add/remove/update, ranking order, score normalization, tie-breaks, empty query, unicode/RTL/emoji labels, control-char sanitization, corrupt-file recovery.
- Property tests (`proptest`): arbitrary query strings never panic; scores are finite and totally ordered; every returned `Hit.id` exists in the entry set.
- Determinism: frecency decay takes a `trait Clock`; core logic never calls `SystemTime::now()`. Tests inject a fixed clock, so results are reproducible across machines.
- Fuzz (`cargo-fuzz`): `search` and store decode on adversarial bytes; nightly smoke plus longer scheduled runs.
- Benchmarks (`criterion`): search over a committed 10k-entry fixture against the 5 ms budget; CI tracks regressions.
- Golden fixtures: a checked-in synthetic dataset (very long names, Unicode, RTL, emoji, duplicate labels) shared by tests and manual runs.
- Android instrumentation (`androidTest`): HOME role registration, app enumeration, launch intent, install/uninstall callback -> index update, set-as-default flow, the web-search row is always present for a non-empty query, and the fired intent carries an encoded query with the `ACTION_WEB_SEARCH` -> `ACTION_VIEW` fallback. Separate emulator-matrix workflow (API 33 and latest).
- APK invariants: the manifest/permission assertions from section 7, plus a smoke test that the app starts with no network permission granted.

## 9. LLM-assisted development

Expect this repo to be built largely with LLM agents. Shape it for that:

- `AGENTS.md` at the root is the single source of commands (build/test/lint/bindings/`ci`), the layout, the "never commit generated code" rule, and the rule "add a dependency only after updating section 4."
- One deterministic entry point: `./ci.sh` runs exactly what CI runs. Agents run it before finishing; no bespoke commands.
- Host-testable core: every `core/` module is pure and covered by `cargo test`, so an agent can iterate without a device. Every behaviour change lands with a test in the same change.
- Deterministic tests and fixtures (section 8): an agent can verify behaviour without flaky time or ordering.
- Small, self-contained modules over shared mutable state: `index.rs`, `search.rs`, `history.rs`, `store.rs` (section 3) are natural, independently reviewable agent tasks.
- Guardrails, not trust: generated code is untrusted input to review; `#![forbid(unsafe_code)]`, pinned deps, `cargo-deny`/`audit`, and the manifest-invariant job all run in CI and block the merge.
- Keep context in-repo and current: `plan.md` (this file), `AGENTS.md`, and the threat model are the working spec; update them when behaviour changes.
- No invented versions or tool names: versions live in `rust-toolchain.toml`, the Gradle version catalog, and the pinned dependency list; agents read them, they don't guess.
- Review gate: LLM-authored changes ship only through a human-reviewed PR with a green pipeline.

## 10. Milestones

1. **M0, 2-3 d**: Lock the manifest/permission list and exported-component inventory. Pin `uniffi`, `uniffi-bindgen-kotlin-jni`, NDK, and AGP; track the Rust stable channel in `rust-toolchain.toml`. Spike the JNI bindgen end-to-end on a hello-world (one object, one record) before committing to it. Stand up `ci.sh`, `AGENTS.md`, and the CI skeleton (section 7) so every later milestone lands green. Confirm `minSdk` 33 device coverage and confirm `#![forbid(unsafe_code)]` works with UniFFI macro output (else fall back to `deny` + documented allow-list).
2. **M1, 3-4 d**: Core crate: index, search, tests on host. No Android.
3. **M2, 3-4 d**: Android skeleton, HOME role, enumerate apps via `LauncherApps`, launch app, UniFFI wired, ABI builds.
4. **M3, 3 d**: Frecency history + persistence, install/uninstall callbacks, icons.
5. **M4, 2-3 d**: Work profile and private space, accessibility labels, predictive back, settings screen.
6. **M5, 2-3 d**: Optional features: web search (outbound intent), contacts, calc, double-tap lock. Each behind a setting, each with its own permission rationale.
7. **M6, 3 d**: Hardening: manifest audit, fuzz core (`cargo-fuzz`), reproducible build, scanner reports, README threat model.
8. **M7**: F-Droid metadata, signed release, changelog.

Total: roughly 3-4 weeks solo part-time to usable; M0-M3 gives daily-drivable build.

## 11. Risks

- Rust adds size and build friction. Revisit after M2 with a measured APK size report.
- Android launcher edge cases (profiles, shortcuts, OEM quirks) dominate effort, not search.
- AccessibilityService triggers store/scanner warnings regardless of intent. Keep optional or drop.
- UniFFI version churn: pin the version, regenerate bindings in CI, never commit generated code. The 0.33 JNI backend also forces `minSdk` 33 (`java.lang.ref.Cleaner`); if that cost proves too high, the JNA fallback is the escape hatch.
- `uniffi-bindgen-kotlin-jni` is experimental (Mozilla's own label) and sparsely documented. Pin 0.33.x exactly, keep the standard JNA Kotlin backend as the documented fallback, and keep the exported API small so a switch stays cheap.

## 12. Definition of done

- Cold start to usable search < 300 ms on mid-range device.
- APK < 1.5 MB arm64-only, with a per-component budget (core `.so`, AndroidX, resources) tracked in CI. No JNA artifact (the JNA backend would add roughly 1.5 MB of code).
- Manifest: zero dangerous permissions by default, and no exported component beyond the HOME activity and the optional accessibility service (exported only behind `BIND_ACCESSIBILITY_SERVICE`).
- `./ci.sh` green: `cargo fmt --check`, `clippy -D warnings`, `cargo test`, bindings-drift check, Gradle `lint`/unit tests, cross-compile, manifest-invariant check, size budget.
- Web search always offers a row for a non-empty query and opens the browser with a URL-encoded query; the release APK still requests no `INTERNET` permission.
- Instrumentation tests pass on the API 33 + latest emulator matrix.
- Clean `cargo audit`, `cargo deny`, scanner report with no high findings.
- Reproducible build verified by a second builder.
