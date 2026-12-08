#!/usr/bin/env python3
"""Audit a release APK against the manifest invariants in plan.md section 4.

This is the cheap, deterministic part of the scanner report: the permission
inventory, every exported component and the dangerous application flags. It is
not a replacement for MobSF, but it fails CI on the things we promise not to
ship.

Usage: python3 scripts/apk-audit.py app/build/outputs/apk/release/app-release-unsigned.apk
"""

from __future__ import annotations

import glob
import os
import re
import subprocess
import sys

REQUIRED_PERMISSIONS = {
    "android.permission.READ_CONTACTS",
}

ALLOWED_PERMISSIONS = REQUIRED_PERMISSIONS | {
    # Added by AndroidX's receiver registration helper; signature-level and
    # declared by the app itself.
    "dev.oxide.launcher.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
}

# component -> exported
EXPECTED_ACTIVITIES = {
    "dev.oxide.launcher.MainActivity": True,
    "dev.oxide.launcher.SettingsActivity": False,
    "dev.oxide.launcher.ClockSettingsActivity": False,
    "dev.oxide.launcher.WebSearchSettingsActivity": False,
    "dev.oxide.launcher.FavouritesSettingsActivity": False,
}

# component -> (exported, required permission)
EXPECTED_SERVICES: dict[str, tuple[bool, str]] = {}

ATTR = re.compile(r":([A-Za-z]+)\([^)]*\)=\"?([^\"\n]*)\"?")
COMPONENT = re.compile(r"^\s*E: (activity|service|provider|receiver)\b[^\n]*\n((?:\s*A: [^\n]*\n)*)", re.M)


def aapt2() -> str:
    override = os.environ.get("AAPT2")
    if override:
        return override
    found = None
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk and os.path.exists("local.properties"):
        for line in open("local.properties", encoding="utf-8"):
            if line.startswith("sdk.dir="):
                sdk = line.strip().split("=", 1)[1]
                break
    if sdk:
        candidates = sorted(glob.glob(os.path.join(sdk, "build-tools", "*", "aapt2")))
        if candidates:
            found = candidates[-1]
    if not found:
        found = "aapt2"
    return found


def dump(apk: str, *args: str) -> str:
    return subprocess.run(
        [aapt2(), "dump", *args, apk],
        check=True,
        capture_output=True,
        text=True,
    ).stdout


def attrs(block: str) -> dict[str, str]:
    return {name: value for name, value in ATTR.findall(block)}


def element(manifest: str, name: str) -> str:
    """The aapt2 xmltree block for one top-level element, by indentation."""
    lines = manifest.splitlines()
    for index, line in enumerate(lines):
        if not line.strip().startswith(f"E: {name}"):
            continue
        indentation = len(line) - len(line.lstrip())
        block = [line]
        for following in lines[index + 1 :]:
            if following.strip().startswith("E: "):
                if len(following) - len(following.lstrip()) <= indentation:
                    break
            block.append(following)
        return "\n".join(block)
    return ""


def fail(message: str) -> None:
    print(f"FAIL: {message}", file=sys.stderr)
    raise SystemExit(1)


def main() -> None:
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    apk = sys.argv[1]

    permissions = dump(apk, "permissions")
    requested = set(re.findall(r"uses-permission: name='([^']+)'", permissions))
    # The synthetic receiver permission is declared and requested by AndroidX;
    # treat the declaration as expected rather than as a surprise.
    unexpected = requested - ALLOWED_PERMISSIONS
    if unexpected:
        fail(f"unexpected permissions: {sorted(unexpected)}")
    missing = REQUIRED_PERMISSIONS - requested
    if missing:
        fail(f"missing expected permissions: {sorted(missing)}")
    for forbidden in ("android.permission.INTERNET", "android.permission.QUERY_ALL_PACKAGES"):
        if forbidden in requested:
            fail(f"{forbidden} must never be requested")
    print(f"[ok] permissions: {sorted(requested)}")

    manifest = dump(apk, "xmltree", "--file", "AndroidManifest.xml")

    # LauncherApps is filtered by package visibility, so the launchable
    # activities must be declared in <queries>; without it the app only sees
    # packages it has already interacted with.
    queries = element(manifest, "queries")
    for required in (
        "android.intent.action.MAIN",
        "android.intent.category.LAUNCHER",
    ):
        if required not in queries:
            fail(f"<queries> must declare {required}")
    print("[ok] visibility: MAIN/LAUNCHER declared in <queries>")

    activities: dict[str, bool] = {}
    services: dict[str, tuple[bool, str]] = {}
    unexported = []
    for kind, body in COMPONENT.findall(manifest):
        values = attrs(body)
        name = values.get("name", "")
        exported = values.get("exported") == "true"
        if kind == "activity":
            activities[name] = exported
        elif kind == "service":
            services[name] = (exported, values.get("permission", ""))
        else:
            unexported.append((kind, name))

    if unexported:
        fail(f"unexpected providers/receivers: {unexported}")
    if activities != EXPECTED_ACTIVITIES:
        fail(f"activities differ from the inventory: {activities}")
    if services != EXPECTED_SERVICES:
        fail(f"services differ from the inventory: {services}")
    print(f"[ok] activities: {activities}")
    print(f"[ok] services: {services}")

    application = re.search(
        r"^\s*E: application\b[^\n]*\n((?:\s*A: [^\n]*\n)*)", manifest, re.M
    )
    if not application:
        fail("no <application> element")
    app = attrs(application.group(1))
    if app.get("debuggable") == "true":
        fail("release APK is debuggable")
    if app.get("allowBackup") != "false":
        fail("allowBackup must be false")
    if app.get("usesCleartextTraffic") != "false":
        fail("usesCleartextTraffic must be false")
    print("[ok] application flags: debuggable=false, allowBackup=false, cleartext=false")

    size = os.path.getsize(apk)
    if size > 1_572_864:
        fail(f"APK is {size} bytes, over the 1.5 MB budget")
    print(f"[ok] APK size: {size} bytes")


if __name__ == "__main__":
    main()
