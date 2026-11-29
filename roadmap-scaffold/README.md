# MeshNet roadmap implementation workspace

This directory is an implementation workspace, not a gallery of empty placeholders. The planned roadmap slots now contain role-specific Kotlin source, automated test source, protocol/design specifications, status data, or external-evidence checklists.

## Organization
- `P0/CORE`: shared primitives, Android composition root, identity and storage adapters.
- `P0/MSG-01`: v7 frame/snapshot/outbox/receipt adapters and the experimental live service send/receive path, gated by explicit per-group opt-in, complete local membership and fresh signed capabilities.
- `P0/SEC-01`: threat model, identity/key boundaries and security work.
- `P1/NET-*`: packet, routing, VPN and transport modules.
- `P1/DATA-01`: group-scoped encrypted persistence, owner-signed private-file grants, recipient-signed approvals, revocation queue and file visibility policy.
- `P1/QA-01`: source checks, unit/instrumentation tests and build recipes.
- `P1/UX-01`, `P1/PAY-01`, `P1/REL-01`: product, financial, and release workstreams.
- `FEATURES`: issue-specific implementation/test slots.
- `EXTERNAL`: forms and checklists for real-device, independent security and legal/financial evidence. These are not fabricated results.
- `DEFERRED/IOS-01`: deferred iOS work.

## Build layout
Kotlin production sources are included through the Android app source-set configuration. Test-source paths are kept out of the APK source set and are mapped to the test source set. Keep one implementation per responsibility; shared primitives belong in `P0/CORE`, feature logic in its workstream, and tests beside the owning workstream.

## Current implementation caveat (v19)
The live message path supports legacy v6 by default and an experimental v7 path only after the user opts in for that group. A v7 send requires a complete, conflict-free local membership projection and a fresh signed capability profile from every recorded ACTIVE recipient; the sender stores an immutable recipient snapshot and durable outbox record, and the receiver persists replay/message state before returning a signed per-member receipt. A v7-selected send never silently downgrades to v6. The v7 payload still uses the shared group AES-GCM key: it is **not** per-device end-to-end encryption and has no ratchet or forward secrecy; Android multi-device tests and independent cryptographic review remain release gates.

Signed governance proposals, votes, reports, appeals, arbitration signals and endorsements are sent as bounded device-signed policy records and stored in a group-bound encrypted append-only journal. Replication is best-effort, tallies are advisory, and these events cannot change owner/manager/member authority or finalize a dispute. Message edit/delete, authoritative moderation, production video transport, internet gateway sharing and real-money settlement are not complete. See `ROADMAP_SOURCE_INTEGRATION.md` and `OFFLINE_BUILD_STATUS.md` for current boundaries.


## v15 scope note

The v15 pure-JVM harness runs 103 test methods. DATA-01 now includes a bounded persistent grant store and owner/recipient signature policies, but these have not been integrated into the active file-serving or export paths. Existing published files remain group-visible.

## v14 scope note

The workspace is an implementation source set, not a showcase-only catalogue. Every path has a role entry in `STATUS_REGISTER.csv`. The latest offline harness result is 95 pure-JVM tests passed; the workspace verifier requires unique, populated register rows and an exact byte-for-byte match with `roadmap-scaffold.zip`. Device/external evidence remains pending where marked.
