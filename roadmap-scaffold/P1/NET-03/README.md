# NET-03 — persisted IP overlay retry state

The active Android group runtime composes `GroupScopedEncryptedIpRetryStore` over `SqliteRoadmapBlobPersistence`. The queue is authenticated-encrypted and bound to the current group namespace. It stores packet ID, target node, bounded fragment set, wall-clock creation/next-attempt times and attempt count.

`MeshIpPacketRouter` commits the initial queue row before sending, persists each retry claim before resending, and commits ACK removal before removing the in-memory pending record. Startup rejects corrupt/unreadable retry state and production does not fall back to memory-only storage.

Limits: 32 pending packets, 1,500 bytes per packet, 15-second age, four total attempts and 64-byte fragments. Missing ACK is not proof of receiver offline. Expiry/attempt exhaustion is a bounded drop policy, not a delivery guarantee.

See `queue/EncryptedIpRetryQueue.kt`, `tests/EncryptedIpRetryQueueTest.kt` and `MeshIpPacketRouterTest.encryptedRetryQueueRestoresAfterRouterRestartAndCommitsAckRemoval`. Android Instrumentation and real BLE/Wi-Fi process-death tests remain unexecuted.
