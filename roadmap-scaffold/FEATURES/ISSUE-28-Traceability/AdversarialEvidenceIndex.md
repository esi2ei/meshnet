# Adversarial evidence index

| Risk | Source guard / code path | Automated test slot | External gate | State |
|---|---|---|---|---|
| Group ACK retires broadcast | `MeshQueueStore.acknowledge`, `MeshRouter` | `P0/MSG-01/tests/AdversarialReceiptTest.kt` | Android instrumentation | Source guard added; device run pending |
| Snapshot substitution | `MeshGroupDeliverySnapshot.verify` | `ProtocolV7FrameTest.kt` | Cross-version vectors | Existing v6 snapshot guard; v7 pending |
| Replay/equivocation | v7 `ReplayProtection` module | `OfflineReconnectDeliveryTest.kt` | Persistent store fault injection | Policy module added; production adapter pending |
| Key substitution/downgrade | device identity + v7 guard interfaces | SEC-01 tests | Independent crypto review | Provider and approval integration pending |
| Private file disclosure | `PrivateFileAuthorization` policy | `UnauthorizedPrivateFileAccessTest.kt` | Two-device file test | Policy source added; wire integration pending |
| Address claim spoofing | authenticated claim verifier contract | NET-01 tests | Multi-peer partition test | Verifier adapter required |
| Double settlement | escrow program and wallet policy | PAY-01 tests | Anchor program test/audit | Devnet-oriented source only |

Evidence records must contain exact commit/archive hash, tool version, test command, result and artifact reference. Do not replace a failed test with a source-presence claim.
