#!/usr/bin/env python3
"""Run mobsfscan over the shell and core sources and gate on ERROR/WARNING.

The deterministic manifest audit (`scripts/apk-audit.py`) enforces the things
this project promises; this is the independent scanner pass plan.md section 7
asks for. It scans source plus the **merged release** manifest (the source
manifest has no `uses-sdk`, which makes the task-hijacking rules guess), prints
every finding, and fails on anything above INFO.

mobsfscan shells out to semgrep, so both must be on PATH. CI installs them.

Usage: python3 scripts/security-scan.py [--output app/build/reports/mobsfscan.json]
"""

from __future__ import annotations

import argparse
import glob
import json
import os
import subprocess
import sys

SEVERITIES = {"ERROR", "WARNING"}


def merged_manifest() -> str:
    candidates = sorted(
        glob.glob("app/build/intermediates/merged_manifest/release/*/AndroidManifest.xml")
        + glob.glob("app/build/intermediates/merged_manifests/release/*/AndroidManifest.xml")
    )
    if not candidates:
        raise SystemExit(
            "no merged release manifest; run ./gradlew :app:assembleRelease first"
        )
    return candidates[0]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", default="app/build/reports/mobsfscan.json")
    args = parser.parse_args()

    sources = [
        "app/src/main/java",
        "app/src/test",
        "app/src/androidTest",
        "core/src",
        merged_manifest(),
        "app/build.gradle.kts",
        "build.gradle.kts",
        "settings.gradle.kts",
        "gradle/libs.versions.toml",
    ]
    sources = [path for path in sources if os.path.exists(path)]

    os.makedirs(os.path.dirname(args.output), exist_ok=True)
    result = subprocess.run(
        ["mobsfscan", "--type", "android", "--json", "-o", args.output, "--no-fail", *sources],
        capture_output=True,
        text=True,
    )
    if result.returncode != 0:
        print(result.stdout, file=sys.stderr)
        print(result.stderr, file=sys.stderr)
        raise SystemExit(f"mobsfscan exited {result.returncode}")

    with open(args.output, encoding="utf-8") as handle:
        report = json.load(handle)
    if report.get("errors"):
        raise SystemExit(f"mobsfscan errors: {report['errors']}")

    failed = False
    findings = report.get("results", {})
    for rule, info in sorted(findings.items()):
        severity = info.get("metadata", {}).get("severity", "?")
        files = sorted({entry["file_path"] for entry in info.get("files", [])})
        print(f"[{severity}] {rule}: {', '.join(files) or '(no file)'}")
        failed |= severity in SEVERITIES
    print(f"report: {args.output} ({len(findings)} finding(s))")
    if failed:
        raise SystemExit("mobsfscan reported an ERROR or WARNING finding")


if __name__ == "__main__":
    main()
