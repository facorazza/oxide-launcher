# AGENTS.md

How to build, test and change this repository. `plan.md` is the design source of
truth; this file is the short operational version.

## Layout

```
core/        Rust crate `launcher_core` — the core, host-testable
  entry.rs     data the shell hands over
  index.rs     the set of launchables
  history.rs   launch counts + frecency decay
  search.rs    fuzzy + frecency ranking
  calc.rs      safe arithmetic evaluation for the calculator row
  store.rs     atomic, versioned persistence
  engine.rs    Core, the stateful facade (exported over UniFFI)
  build.rs     generates the JNI scaffolding included by lib.rs
bindgen/     Rust binary that generates the Kotlin bindings (JNI backend)
fuzz/        cargo-fuzz targets (search, calc, store); own workspace
app/         Android shell in Kotlin (HOME activity, LauncherApps, web search)
site/        generated promotion site (content, theme, template, assets, tests)
scripts/     apk-audit, security-scan, bench-budget, sign-release, build-site
docs/        release.md
fastlane/    F-Droid title, descriptions and changelogs
fdroid/      fdroiddata metadata for the F-Droid merge request
```

## Commands

`./ci.sh` is the one entry point; it runs exactly what CI runs.

- `./ci.sh` — fmt check, clippy `-D warnings`, `cargo test`, `cargo audit`,
  `cargo deny`, the search budget, the site generator tests and build, Android
  lint + JVM unit tests + instrumentation compile + release APK, the APK
  permission/component audit and the mobsfscan pass when installed. Run it
  before you finish a change.
- `python3 scripts/apk-audit.py app/build/outputs/apk/release/app-release-unsigned.apk`
  — check the release APK's permissions, components, flags and size
- `python3 scripts/security-scan.py` — independent mobsfscan pass over the
  sources and merged release manifest; needs `pip install mobsfscan semgrep`
- `scripts/sign-release.sh <apk> [out-dir]` — sign, checksum and (given
  `GPG_KEY_ID`) PGP-sign a release APK; the release workflow calls it with the
  keystore from CI secrets
- `cargo test --workspace --locked` — host test suite only
- `cargo clippy --workspace --all-targets --locked -- -D warnings` — lint only
- `cargo audit` — RustSec advisories against `Cargo.lock`
- `cargo deny check` — licences, duplicate/wildcard requirements, sources
- `cargo bench --bench search` — search latency on a generated 10k catalogue
- `python3 scripts/bench-budget.py` — run it and fail if any case exceeds 10 ms
  (also part of `./ci.sh`)
- `python3 scripts/build-site.py` — generate the promotion site into
  `site/dist/` (ignored); no dependencies beyond Python 3. Add
  `--strict --repo <url> --base-url <https-url>` for a publishable build
- `python3 -m unittest discover -s site/tests` — the site generator's tests
  (also part of `./ci.sh`)
- `cargo +nightly fuzz run search` (and `calc`, `store`) — fuzz a target; the
  nightly workflow runs each one for 60 seconds
- `cargo fmt --all` / `cargo fmt --all -- --check` — format / verify
- `cargo run -p bindgen -- bindings src:launcher_core core/generated` —
  regenerate the Kotlin bindings (never commit the output)
- `./gradlew :app:assembleDebug` — debug APK
- `./gradlew :app:lintDebug :app:testDebugUnitTest` — Android checks only
- `./gradlew :app:connectedDebugAndroidTest` — instrumentation on a running
  emulator/device (grants `ROLE_HOME` itself)

The Android app needs a JDK + Android SDK/NDK + `cargo-ndk`; it is built with
the checked-in wrapper. The Gradle build invokes `cargo ndk` and `bindgen`
itself, so run it from the repo root. Versions are pinned in
`rust-toolchain.toml` (channel `stable`), `gradle/libs.versions.toml`, the
wrapper properties, and the CI env; bump them in their own commits.

## Rules

- Keep the core free of Android dependencies. If something needs a `Context`,
  it belongs in the shell, not in `core/`.
- Never commit generated bindings (`core/generated/`) or build output.
- The promotion site is generated, not hand-edited: change `site/content.json`,
  `site/theme.json`, `site/template.html` or `site/assets` and rebuild. Keep the
  output free of scripts, webfonts and external requests, and publish only
  through `.github/workflows/pages.yml`, which builds with `--strict` and so
  refuses a placeholder repository or a non-https base URL.
- Every behaviour change lands with a test in the same change.
- Tests must be deterministic: the core takes a `Clock`, and core logic never
  calls `SystemTime::now()` directly. Inject `FixedClock` in tests.
- Do not add a dependency without updating `plan.md` section 4. After adding a
  Gradle dependency, regenerate `gradle/verification-metadata.xml` with
  `./gradlew --write-verification-metadata sha256 <tasks>` and commit it; an
  unknown artifact fails every Gradle build.
- `core` is `#![deny(unsafe_code)]`; the only `unsafe` is UniFFI's generated
  scaffolding, and the `allow` for it is scoped to that one module.
- Launch apps only through `LauncherApps`; never build an `Intent` from a
  stored string (plan.md section 4).
- Read contacts only while the opt-in setting is on and `READ_CONTACTS` is
  held; contact rows stay out of the store and history (plan.md section 4).
- Do not add an accessibility service or device admin: the launcher has no
  feature that needs one (plan.md section 4).
