# AGENTS.md

How to build, test and change this repository. `plan.md` is the design source of
truth; this file is the short operational version.

## Layout

```
core/        Rust crate `launcher_core` — the whole core is host-testable
  entry.rs     data the shell hands over
  index.rs     the set of launchables
  history.rs   launch counts + frecency decay
  search.rs    fuzzy + frecency ranking
  store.rs     atomic, versioned persistence
  engine.rs    Core, the stateful facade
bindgen/     (planned) Rust binary that generates the Kotlin bindings
app/         (planned) Android shell in Kotlin
```

## Commands

Everything goes through `just` (see `justfile`); CI runs the same targets.

- `just test` — host test suite
- `just lint` — clippy with `-D warnings`
- `just fmt` / `just fmt-check`
- `just ci` — exactly what CI runs; run it before you finish a change

Without `just`, the underlying commands are `cargo test --workspace --locked`,
`cargo clippy --workspace --all-targets --locked -- -D warnings`, and
`cargo fmt --all -- --check`.

## Rules

- Keep the core free of Android dependencies. If something needs a `Context`,
  it belongs in the shell, not in `core/`.
- Never commit generated bindings. Regenerate with `just bindings`.
- Every behaviour change lands with a test in the same change.
- Tests must be deterministic: the core takes a `Clock`, and core logic never
  calls `SystemTime::now()` directly. Inject `FixedClock` in tests.
- Do not add a dependency without updating `plan.md` section 4.
- `core` is `#![forbid(unsafe_code)]`; keep it that way.
