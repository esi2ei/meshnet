# MSG-01 implementation boundary

The workspace contains the binary v7 frame, signed immutable snapshot provider, atomic SQLite sender outbox/recipient rows, durable replay and inbound-message persistence, per-member signed receipt verification/state, bounded chunk transport and group-scoped Android persistence adapters. The Android service/router now carries signed capability statements over the authenticated v6 ephemeral overlay and connects the v7 packet/receipt sender and receiver to the application path behind explicit per-group opt-in.

A v7 send is accepted only when the local device has opted in, its locally observed membership projection is complete/conflict-free, and every snapshotted ACTIVE peer has a fresh signed profile bound to the roster key. Receivers also require local opt-in, an ACTIVE sender and a fresh matching capability lease. A v7-selected send never silently downgrades to v6. With opt-in disabled, normal chat continues to use v6. This is a source prototype, not a formally approved or release-ready wire protocol.

The shared group key remains the payload cipher; per-device E2E, ratchet and forward secrecy are not implemented. Android Gradle/Instrumentation, cross-language interop, physical-device behavior and independent crypto review are not verified. Keep the explicit readiness gates and do not market the experimental path as E2E or production-grade until those gates are completed.


## v12 progress UI boundary

The active service now exposes read-only delivery progress from the v7 SQLite outbox: message state, immutable recipient count and each member's highest committed receipt. The WebView dashboard shows these persisted facts. Missing receipt is `unconfirmed`; it is not labelled as offline or delivered.

Explicit cancellation is available only while an outbox message is OPEN and has no dispatch attempts. `noteDispatchAttempt` claims the first dispatch before network I/O; after that, cancellation is rejected because already-sent chunks cannot be recalled. Terminal cancellation is never counted as delivery. v7 app data now has an experimental opt-in service path. It remains release-gated: every local/remote device must opt in and advertise a fresh signed profile, membership must be complete, and no v6 downgrade is attempted. Shared group-key encryption is not per-device E2E; Android device interoperability and independent crypto review remain open.
