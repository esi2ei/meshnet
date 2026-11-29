# Roadmap implementation source index

This workspace contains **222 populated work products** (plus `STATUS_REGISTER.csv`): 151 Kotlin files (96 implementation/support sources and 55 test sources), 65 Markdown specifications/runbooks, 3 work-product CSVs plus `STATUS_REGISTER.csv` (4 CSV files total), 2 Rust files and 1 TypeScript files. Zero-byte files: 0.

The original **151 roadmap roles** were compared against the original `meshnet-roadmap-scaffold.zip`: that archive contained exactly 151 zero-byte work slots, and all 151 exact relative paths are present and non-empty now. `ORIGINAL_151_SLOT_BASELINE.csv` records the baseline paths and the workspace verifier rejects a missing, empty or unregistered original slot. These are implementation work locations, not display placeholders. Code-bearing roles contain role-specific source/adapters/tests; protocol and design roles contain specifications; external-proof roles contain evidence forms and remain open until genuine evidence is recorded. Source presence is not product acceptance.

The production application-data path remains protocol v6. The v7 group packet/receipt data plane remains disabled (`allowDataTransfers=false`); capability announcements are signed v6-only diagnostics. Sender-side persisted group delivery evidence and pre-dispatch cancellation are exposed in the Android/WebView dashboard, but live group snapshot enqueue, v7 sender/receiver transport and signed per-member receipt exchange remain unintegrated.

NET-03 adds a bounded, group-scoped encrypted SQLite VPN retry queue. Initial send, retry claim and ACK removal are persisted before the corresponding network/memory transition. This is short-lived best-effort retransmission, not guaranteed delivery. Android process-death, reboot, clock changes, OEM lifecycle and real-network behavior remain external validation gates.

See `STATUS_REGISTER.csv` for every file's role and boundary, `DEPENDENCY_ORDER.md` for prerequisites, and the root `ROADMAP_AUDIT.md` for the single current status summary.


## v15 DATA-01 source-only addition

Owner-signed grants, recipient-signed approval and bounded group-scoped persistence are now coded and covered by the pure-JVM harness. They are not yet wired to active library visibility, router requests, file manifests/chunks, portal downloads or export, so existing published files remain group-visible. See `P1/DATA-01/PrivateFileGrantIntegrationContract.md`.
