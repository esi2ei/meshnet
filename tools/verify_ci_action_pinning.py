#!/usr/bin/env python3
"""Reject mutable third-party GitHub Actions references in repository workflows."""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WORKFLOWS = ROOT / ".github" / "workflows"
USES_PATTERN = re.compile(r"^\s*(?:-\s*)?uses:\s*([^\s#]+)", re.MULTILINE)
IMMUTABLE_ACTION = re.compile(r"^[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)+@[0-9a-fA-F]{40}$")


def main() -> int:
    files = sorted([*WORKFLOWS.glob("*.yml"), *WORKFLOWS.glob("*.yaml")])
    if not files:
        print("FAIL: no GitHub Actions workflow files found", file=sys.stderr)
        return 1

    checked = 0
    violations: list[str] = []
    for path in files:
        text = path.read_text(encoding="utf-8")
        for match in USES_PATTERN.finditer(text):
            reference = match.group(1)
            line = text.count("\n", 0, match.start()) + 1
            # Repository-local composite actions are versioned by the checked-out tree.
            if reference.startswith("./"):
                continue
            checked += 1
            if not IMMUTABLE_ACTION.fullmatch(reference):
                violations.append(
                    f"{path.relative_to(ROOT)}:{line}: mutable or invalid action ref: {reference}"
                )

    if violations:
        print("FAIL: every external GitHub Action must be pinned to a full 40-character commit SHA")
        for violation in violations:
            print(violation)
        return 1

    print(
        f"PASS: {checked} external GitHub Action reference(s) across "
        f"{len(files)} workflow file(s) use immutable full commit SHAs"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
