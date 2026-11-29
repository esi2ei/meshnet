#!/usr/bin/env python3
"""Offline structural validation for the populated MeshNet roadmap workspace."""
from __future__ import annotations

import csv
import hashlib
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCAFFOLD = ROOT / "roadmap-scaffold"
INNER_ZIP = ROOT / "roadmap-scaffold.zip"
REGISTER = SCAFFOLD / "STATUS_REGISTER.csv"
BASELINE = SCAFFOLD / "ORIGINAL_151_SLOT_BASELINE.csv"
GRADLE = ROOT / "mobile" / "app" / "build.gradle.kts"
RUST_ENTRY = ROOT / "solana" / "programs" / "meshnet-escrow" / "src" / "lib.rs"
CANONICAL_RUST = SCAFFOLD / "P1" / "PAY-01" / "solana" / "program" / "lib.rs"


def fail(message: str) -> None:
    print(f"FAIL: {message}", file=sys.stderr)
    raise SystemExit(1)


def main() -> None:
    for path in (SCAFFOLD, INNER_ZIP, REGISTER, BASELINE, GRADLE, RUST_ENTRY, CANONICAL_RUST):
        if not path.exists():
            fail(f"missing required path: {path.relative_to(ROOT)}")

    files = [p for p in SCAFFOLD.rglob("*") if p.is_file()]
    empty = [p.relative_to(SCAFFOLD).as_posix() for p in files if p.stat().st_size == 0]
    if empty:
        fail(f"empty roadmap work products remain: {empty[:10]}")

    with REGISTER.open(newline="", encoding="utf-8") as handle:
        reader = csv.DictReader(handle)
        expected_columns = ["path", "workstream", "roadmap_state", "task_status", "purpose", "current_source_boundary"]
        if reader.fieldnames != expected_columns:
            fail(f"STATUS_REGISTER.csv columns differ from schema: {reader.fieldnames}")
        rows = list(reader)
    if not rows:
        fail("STATUS_REGISTER.csv has no work-product rows")
    registered_paths = [r.get("path", "") for r in rows]
    duplicate_paths = sorted({path for path in registered_paths if registered_paths.count(path) > 1})
    if duplicate_paths:
        fail(f"duplicate status-register paths: {duplicate_paths[:10]}")
    blank_cells = [
        (r.get("path", "<unknown>"), key)
        for r in rows for key in expected_columns
        if not (r.get(key) or "").strip()
    ]
    if blank_cells:
        fail(f"blank status-register fields: {blank_cells[:10]}")
    actual_paths = {p.relative_to(SCAFFOLD).as_posix() for p in files if p != REGISTER}
    registered_set = set(registered_paths)
    missing = sorted(registered_set - actual_paths)
    unregistered = sorted(actual_paths - registered_set)
    if missing:
        fail(f"registered paths missing from workspace: {missing[:10]}")
    if unregistered:
        fail(f"workspace files without status-register rows: {unregistered[:10]}")
    empty_registered = [r["path"] for r in rows if (SCAFFOLD / r["path"]).stat().st_size == 0]
    if empty_registered:
        fail(f"registered empty work products: {empty_registered[:10]}")

    with BASELINE.open(newline="", encoding="utf-8") as handle:
        baseline_reader = csv.DictReader(handle)
        baseline_columns = ["original_path", "workstream", "original_was_zero_byte", "current_size_bytes", "role_type", "population_state"]
        if baseline_reader.fieldnames != baseline_columns:
            fail(f"original slot baseline columns differ from schema: {baseline_reader.fieldnames}")
        baseline_rows = list(baseline_reader)
    baseline_paths = [r.get("original_path", "") for r in baseline_rows]
    if len(baseline_rows) != 151 or len(set(baseline_paths)) != 151:
        fail(f"original roadmap slot baseline must contain 151 unique rows; found {len(baseline_rows)}")
    baseline_invalid = [
        r.get("original_path", "<unknown>") for r in baseline_rows
        if r.get("original_was_zero_byte") != "true"
        or r.get("population_state") != "POPULATED"
        or not (SCAFFOLD / r.get("original_path", "__missing__")).is_file()
        or (SCAFFOLD / r.get("original_path", "__missing__")).stat().st_size == 0
        or r.get("original_path") not in registered_set
    ]
    if baseline_invalid:
        fail(f"original 151 roadmap roles missing, empty, unregistered or misclassified: {baseline_invalid[:10]}")

    implementation_status = ROOT / "ROADMAP_IMPLEMENTATION_STATUS.csv"
    if not implementation_status.is_file():
        fail("missing root ROADMAP_IMPLEMENTATION_STATUS.csv")
    with implementation_status.open(newline="", encoding="utf-8") as handle:
        impl_reader = csv.DictReader(handle)
        impl_rows = list(impl_reader)
        impl_columns = ["path", "workstream", "task_status", "build_source_set", "integration_state", "evidence_state"]
        if impl_reader.fieldnames != impl_columns:
            fail(f"ROADMAP_IMPLEMENTATION_STATUS.csv columns differ from schema: {impl_reader.fieldnames}")
    impl_paths = [r.get("path", "") for r in impl_rows]
    if len(impl_paths) != len(set(impl_paths)):
        fail("ROADMAP_IMPLEMENTATION_STATUS.csv contains duplicate paths")
    if set(impl_paths) != registered_set:
        fail(f"root implementation status path inventory differs from roadmap register (status={len(impl_paths)}, register={len(registered_set)})")
    impl_blanks = [(r.get("path", "<unknown>"), k) for r in impl_rows for k in impl_columns if not (r.get(k) or "").strip()]
    if impl_blanks:
        fail(f"blank root implementation-status fields: {impl_blanks[:10]}")

    kotlin = list(SCAFFOLD.rglob("*.kt"))
    wrong_packages = []
    for path in kotlin:
        first = next((line.strip() for line in path.read_text(encoding="utf-8").splitlines() if line.strip()), "")
        if first != "package com.meshnet.app.roadmap":
            wrong_packages.append(path.relative_to(SCAFFOLD).as_posix())
    if wrong_packages:
        fail(f"Kotlin files do not use isolated package: {wrong_packages[:10]}")

    gradle_text = GRADLE.read_text(encoding="utf-8")
    for token in ("roadmapSourceDirectory", "prepareRoadmapMainSources", "prepareRoadmapAndroidTestSources", "addGeneratedSourceDirectory", "variant.sources.kotlin", "variant.androidTest?.sources?.kotlin", "BuildNativeE2ee", "variant.sources.jniLibs", "BuildNativeE2ee::outputDirectory", 'exclude("**/tests/**", "**/*Test.kt", "**/*Tests.kt")', 'include("**/tests/**/*.kt", "**/*Test.kt", "**/*Tests.kt")'):
        if token not in gradle_text:
            fail(f"Android Gradle source-set integration missing: {token}")

    if 'jniLibs.srcDir(nativeE2eeJniLibs)' in gradle_text:
        fail("JNI libraries must use the Variant API, not AndroidSourceSet.srcDir(Provider)")

    expected_include = 'include!("../../../../roadmap-scaffold/P1/PAY-01/solana/program/lib.rs");'
    if expected_include not in RUST_ENTRY.read_text(encoding="utf-8"):
        fail("Solana crate entry does not include the canonical roadmap source")

    with zipfile.ZipFile(INNER_ZIP) as archive:
        bad = archive.testzip()
        if bad:
            fail(f"inner roadmap ZIP CRC error: {bad}")
        archive_files = {name for name in archive.namelist() if not name.endswith("/")}
        expected_files = {f"roadmap-scaffold/{p.relative_to(SCAFFOLD).as_posix()}" for p in files}
        if archive_files != expected_files:
            fail(f"inner roadmap ZIP file inventory differs (zip={len(archive_files)}, tree={len(expected_files)})")
        for path in files:
            name = f"roadmap-scaffold/{path.relative_to(SCAFFOLD).as_posix()}"
            if archive.read(name) != path.read_bytes():
                fail(f"inner ZIP content differs from expanded source: {name}")

    main_sources = [p for p in kotlin if "/tests/" not in p.as_posix() and not p.name.endswith(("Test.kt", "Tests.kt"))]
    test_sources = [p for p in kotlin if "/tests/" in p.as_posix() or p.name.endswith(("Test.kt", "Tests.kt"))]
    digest = hashlib.sha256(INNER_ZIP.read_bytes()).hexdigest()
    print("PASS: populated roadmap workspace structure")
    print(f"registered work-product rows: {len(rows)}")
    print(f"original roadmap zero-byte slots now populated: {len(baseline_rows)}/151")
    print(f"non-empty workspace files: {len(files)}")
    print(f"Kotlin main sources: {len(main_sources)}")
    print(f"Kotlin test sources: {len(test_sources)}")
    print(f"inner roadmap ZIP SHA-256: {digest}")


if __name__ == "__main__":
    main()
