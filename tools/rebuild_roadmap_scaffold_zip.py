#!/usr/bin/env python3
"""Rebuild the checked-in roadmap ZIP from the expanded, registered source tree."""
from __future__ import annotations

import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCAFFOLD = ROOT / "roadmap-scaffold"
ARCHIVE = ROOT / "roadmap-scaffold.zip"


def main() -> None:
    if not SCAFFOLD.is_dir():
        raise SystemExit("roadmap-scaffold directory is missing")
    files = sorted(path for path in SCAFFOLD.rglob("*") if path.is_file())
    if not files:
        raise SystemExit("roadmap-scaffold contains no work products")
    temporary = ARCHIVE.with_suffix(".zip.tmp")
    try:
        with zipfile.ZipFile(temporary, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as output:
            for path in files:
                relative = path.relative_to(SCAFFOLD).as_posix()
                info = zipfile.ZipInfo(f"roadmap-scaffold/{relative}", date_time=(2024, 1, 1, 0, 0, 0))
                info.compress_type = zipfile.ZIP_DEFLATED
                info.create_system = 3
                info.external_attr = 0o100644 << 16
                output.writestr(info, path.read_bytes(), compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
        with zipfile.ZipFile(temporary) as output:
            bad = output.testzip()
            expected = {f"roadmap-scaffold/{path.relative_to(SCAFFOLD).as_posix()}" for path in files}
            actual = {name for name in output.namelist() if not name.endswith("/")}
            if bad or actual != expected:
                raise SystemExit(f"rebuilt ZIP failed inventory/CRC validation: bad={bad}, missing={sorted(expected-actual)[:5]}, extra={sorted(actual-expected)[:5]}")
        temporary.replace(ARCHIVE)
    finally:
        temporary.unlink(missing_ok=True)
    print(f"PASS: rebuilt {ARCHIVE.name} from {len(files)} expanded roadmap files")


if __name__ == "__main__":
    main()
