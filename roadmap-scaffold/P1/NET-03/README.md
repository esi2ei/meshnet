# NET-03 — persisted IP overlay retry state

The active Android group runtime composes `GroupScopedEncryptedIpRetryStore` over `SqliteRoadmapBlobPersistence`. The queue is authenticated-encrypted and bound to the current group namespace. It stores packet ID, target node, bounded fragment set, wall-clock creation/next-attempt times and attempt count.

`MeshIpPacketRouter` commits the initial queue row before sending, persists each retry claim before resending, and commits ACK removal before removing the in-memory pending record. Startup rejects corrupt/unreadable retry state and production does not fall back to memory-only storage.

Limits: 32 pending packets, 1,500 bytes per packet, 15-second age, four total attempts and 64-byte fragments. Missing ACK is not proof of receiver offline. Expiry/attempt exhaustion is a bounded drop policy, not a delivery guarantee.

See `queue/EncryptedIpRetryQueue.kt`, `tests/EncryptedIpRetryQueueTest.kt` and `MeshIpPacketRouterTest.encryptedRetryQueueRestoresAfterRouterRestartAndCommitsAckRemoval`. Android Instrumentation and real BLE/Wi-Fi process-death tests remain unexecuted.


## Receiver-side VPN replay ledger — PR #64

`GroupScopedEncryptedIpRetryStore` now persists recent `(sourceNodeId, packetId)` completion records under the separate versioned blob key `vpn-received-packet-ledger-v1`, using the existing `MeshQueueStore` / `SqliteRoadmapBlobPersistence` database and group-scoped authenticated-encryption namespace. The ledger is bounded to 512 entries and a 60-second TTL. It is restored after receiver process restart; duplicate fragments are re-ACKed without redelivering the packet. An ACK is sent only after the completion marker is durable. Corrupt/unreadable blobs and failed SQLite presence checks fail closed. At capacity, the receiver applies backpressure instead of evicting live markers.

PR #64 exact-head CI #601 and post-merge main CI #603 passed 454 Android API 36 instrumentation tests (0 failed, 0 skipped). PR #66 adds a capacity/backpressure instrumentation test; its post-merge checks #608/#283 were in progress at the time of this documentation update.

**Delivery limit:** at-least-once, not exactly-once. A process crash between TUN delivery and durable marker commit can still cause redelivery. Physical BLE/Wi-Fi/VPN, OEM lifecycle and multi-peer capacity/performance validation remain open; issue #32 remains open.
