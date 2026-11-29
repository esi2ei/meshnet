# Implementation dependency order

1. `P0/CORE`: primitives, group namespace, Android identity adapters, keystore storage and transactional blob APIs.
2. `P0/SEC-01`: threat model, identity binding, signed transcript rules and key lifecycle review.
3. `P0/MSG-01`: signed membership snapshot -> signed v7 immutable frame -> atomic SQLite outbox -> chunk transport -> receiver signature/snapshot validation -> authenticated decrypt -> atomic receive/replay commit -> durable per-member receipt -> sender receipt verification/SQLite progress.
4. `P1/NET-*`: multi-hop, MTU, route churn, loss/reorder and real transport validation.
5. `P1/DATA-01`: privacy boundaries, group-scoped file catalogues, encrypted persistence and retention/ACL.
6. `P1/QA-01`: real Gradle build, JUnit/Instrumentation, database migration/rollback and reproducible-build checks.
7. `P1/UX-01`: wire the validated service API into the composer and display per-member delivery state.
8. `P1/PAY-01`: only after security/legal dependencies and contract audit.
9. `P1/REL-01` + `EXTERNAL`: signing, release evidence, multiple physical Android devices and independent audit.
10. `DEFERRED/IOS-01`: remains deferred per the roadmap.

No downstream feature is marked accepted merely because its source file exists.

## v12 status update

The read-only service/UI projection for persisted per-member delivery evidence is now wired. Pre-dispatch cancellation is bounded by an atomic `attempts = 0` predicate. This is partial UX/MSG integration; composer-to-live-v7 sending and receipt transport remain blocked until the v7 wire/session protocol is approved and Android multi-device verification passes.


## v13 NET-03 update

The router now uses the current group's Keystore-encrypted SQLite blob adapter for bounded retry persistence. Source tests cover codec integrity and an Android Instrumentation test source covers router restart and durable ACK removal; real Android/VPN validation remains a release gate.


## v14 consolidated validation update

The local source workspace harness now runs 95 pure-JVM methods with zero failures. `MeshIpPacketRouter` constructor callback ordering was corrected for Kotlin trailing-lambda compatibility; DNS-response validation and packet-drop rate limiting were extracted into `MeshVpnDiagnostics.kt` to keep pure policy independently testable. The durable NET-03 queue remains a short bounded retry mechanism, not guaranteed delivery. Android Instrumentation and device tests remain open.
