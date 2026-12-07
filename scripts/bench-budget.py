#!/usr/bin/env python3
"""Run the search benchmark and fail when a case misses the 10 ms budget.

The budget in plan.md section 8 is per keystroke on a mid-range device. This
runs on the host (and in CI) as a canary: the release `.so` is built with
`opt-level = "z"`, so a host result well inside 10 ms is the only guarantee we
can get without a device. Criterion's bencher output is one line per case:

    test search 10k, 3-letter query ... bench:   1655808 ns/iter (+/- 315606)

Usage: python3 scripts/bench-budget.py [--budget-ns 10000000]
"""

from __future__ import annotations

import argparse
import re
import subprocess
import sys

LINE = re.compile(r"^test (.+?) \.\.\. bench:\s+(\d+) ns/iter", re.M)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--budget-ns", type=int, default=10_000_000)
    args = parser.parse_args()

    result = subprocess.run(
        ["cargo", "bench", "--bench", "search", "--", "--output-format", "bencher"],
        check=True,
        capture_output=True,
        text=True,
    )
    cases = LINE.findall(result.stdout)
    if not cases:
        print("no benchmark results parsed", file=sys.stderr)
        print(result.stdout[-2000:], file=sys.stderr)
        raise SystemExit(1)

    failed = False
    for name, nanos in cases:
        mark = "ok" if int(nanos) <= args.budget_ns else "OVER"
        print(f"[{mark}] {name}: {int(nanos) / 1e6:.2f} ms (budget {args.budget_ns / 1e6:.1f} ms)")
        failed |= int(nanos) > args.budget_ns
    if failed:
        print("search missed the per-keystroke budget", file=sys.stderr)
        raise SystemExit(1)


if __name__ == "__main__":
    main()
