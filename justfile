# Task runner for humans and agents. `just --list` shows every recipe.
set shell := ["bash", "-uc"]

default:
    @just --list

# Build the Rust workspace.
build:
    cargo build --workspace --locked

# Run the host test suite.
test:
    cargo test --workspace --locked

# Check formatting (what CI runs).
fmt-check:
    cargo fmt --all -- --check

# Format the workspace.
fmt:
    cargo fmt --all

# Lint with warnings as errors.
lint:
    cargo clippy --workspace --all-targets --locked -- -D warnings

# Regenerate the Kotlin bindings (JNI backend). See plan.md section 7.
bindings:
    cargo run -p bindgen -- bindings src:launcher_core core/generated

# Assemble the debug APK. Needs JDK, Android SDK/NDK, and cargo-ndk.
apk:
    gradle :app:assembleDebug

# Everything the Rust CI job runs.
ci: fmt-check lint test
