# Implementation slot index (legacy filename retained)

The original roadmap paths are **implementation work locations**, not display placeholders. The file names and directory hierarchy are intentionally preserved so each workstream has a stable place for source, tests, specifications and external evidence.

- Kotlin implementation roles are included in the Android main source set under `com.meshnet.app.roadmap`; they must be wired to the live app path before product acceptance.
- Kotlin test roles are included in the Android test source set. The local harness executes pure-JVM tests but does not execute Android SQLite Instrumentation.
- Rust/Anchor and TypeScript roles are source work products; their full toolchains/builds are currently unavailable in this offline environment.
- Design and protocol roles are reviewable specifications, not approved standards.
- EXTERNAL and DEFERRED roles are evidence forms/decision records. They must be completed from real device runs, owner decisions, legal review or independent audit; no evidence is invented.

Use `STATUS_REGISTER.csv` for every file's workstream, role, test scope and current integration boundary. `INDEX.md` is the current inventory, and `DEPENDENCY_ORDER.md` defines execution order.
