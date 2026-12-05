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
  store.rs     atomic, versioned persistence
  engine.rs    Core, the stateful facade (exported over UniFFI)
  build.rs     generates the JNI scaffolding included by lib.rs
bindgen/     Rust binary that generates the Kotlin bindings (JNI backend)
app/         Android shell in Kotlin (HOME activity, LauncherApps, web search)
```

## Commands

Rust goes through `just` (see `justfile`); CI runs the same targets.

- `just test` — host test suite
- `just lint` — clippy with `-D warnings`
- `just fmt` / `just fmt-check`
- `just ci` — what CI runs: the Rust core plus Android lint + unit tests. Run it
  before you finish a change.
- `just bindings` — regenerate `core/generated/` (never commit it)
- `just apk` — assemble the debug APK
- `just android-check` — Android lint + JVM unit tests only

The Android app needs a JDK + Android SDK/NDK + `cargo-ndk`; it is built with
the checked-in wrapper (`./gradlew :app:assembleDebug`). The Gradle build invokes
`cargo ndk` and `bindgen` itself, so run it from the repo root. Versions are
pinned in `rust-toolchain.toml`, `gradle/libs.versions.toml`, the wrapper
properties, and the CI env; bump them in their own commits.

## Rules

- Keep the core free of Android dependencies. If something needs a `Context`,
  it belongs in the shell, not in `core/`.
- Never commit generated bindings (`core/generated/`) or build output.
- Every behaviour change lands with a test in the same change.
- Tests must be deterministic: the core takes a `Clock`, and core logic never
  calls `SystemTime::now()` directly. Inject `FixedClock` in tests.
- Do not add a dependency without updating `plan.md` section 4.
- `core` is `#![deny(unsafe_code)]`; the only `unsafe` is UniFFI's generated
  scaffolding, and the `allow` for it is scoped to that one module.
- Launch apps only through `LauncherApps`; never build an `Intent` from a
  stored string (plan.md section 4).
