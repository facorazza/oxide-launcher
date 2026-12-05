#!/usr/bin/env bash
# Everything CI runs. Run this before you finish a change (AGENTS.md).
set -euo pipefail
cd "$(dirname "$0")"

cargo fmt --all -- --check
cargo clippy --workspace --all-targets --locked -- -D warnings
cargo test --workspace --locked
./gradlew :app:lintDebug :app:testDebugUnitTest
