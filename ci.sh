#!/usr/bin/env bash
# Everything CI runs. Run this before you finish a change (AGENTS.md).
set -euo pipefail
cd "$(dirname "$0")"

cargo fmt --all -- --check
cargo clippy --workspace --all-targets --locked -- -D warnings
cargo test --workspace --locked
# Advisory database against Cargo.lock; warnings (e.g. unmaintained) do not
# fail, but vulnerabilities do.
cargo audit
# Licences, duplicate versions, wildcard requirements and unknown sources.
cargo deny check
# The 10 ms per-keystroke budget (plan.md section 8) on the host benchmark.
python3 scripts/bench-budget.py
# The promotion site generator: its tests, then a build that must be
# self-contained (no scripts, no external media, every link resolving).
python3 -m unittest discover -s site/tests
python3 scripts/build-site.py
./gradlew :app:lintDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest :app:assembleRelease

# The release APK's permission and component inventory (plan.md section 7).
python3 scripts/apk-audit.py app/build/outputs/apk/release/app-release-unsigned.apk

# The independent scanner pass. It needs mobsfscan + semgrep on PATH
# (`pip install mobsfscan semgrep`); CI installs them, a bare checkout skips.
if command -v mobsfscan >/dev/null 2>&1; then
    python3 scripts/security-scan.py
else
    echo "mobsfscan not installed; skipping the independent scan (CI runs it)"
fi

# The Gradle build generates the Kotlin bindings; a fresh generation must match
# it byte-for-byte (plan.md section 7).
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cargo run -q -p bindgen -- bindings src:launcher_core "$tmp/bindings"
diff -r "$tmp/bindings" app/build/generated/uniffi
