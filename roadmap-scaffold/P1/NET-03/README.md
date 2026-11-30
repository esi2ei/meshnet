# NET-03 — persisted IP overlay retry state

The active Android group runtime composes `GroupScopedEncryptedIpRetryStore` over `SqliteRoadmapBlobPersistence`. The queue is authenticated-encrypted and bound to the current group namespace. It stores packet ID, target node, bounded fragment set, wall-clock creation/next-attempt times and attempt count.

`MeshIpPacketRouter` commits the initial queue row before sending, persists each retry claim before resending, and commits ACK removal before removing the in-memory pending record. Startup rejects corrupt/unreadable retry state and production does not fall back to memory-only storage.

The same `GroupScopedEncryptedIpRetryStore` now persists the receiver's completed `(sourceNodeId, packetId)` replay ledger under a separate versioned encrypted blob key (`vpn-received-packet-ledger-v1`) in the existing group namespace/database. It retains up to 512 IDs for 60 seconds, restores them after receiver process restart and re-ACKs duplicate fragments without delivering the packet again. The receiver sends an ACK only after the completion marker is durably committed; corrupt/unreadable blobs and SQLite presence-query failures fail closed. At capacity it withholds delivery/ACK for new packets rather than evicting live replay markers.

Limits: 32 pending packets, 1,500 bytes per packet, 15-second age, four total attempts and 64-byte fragments. Missing ACK is not proof of receiver offline. Expiry/attempt exhaustion is a bounded drop policy, not a delivery guarantee.

See `queue/EncryptedIpRetryQueue.kt`, `tests/EncryptedIpRetryQueueTest.kt` and `MeshIpPacketRouterTest.encryptedRetryQueueRestoresAfterRouterRestartAndCommitsAckRemoval`. PR #64 exact-head MeshNet CI #601 passed Android API 36 instrumentation (**454 passed, 0 failed, 0 skipped**), APK build/signature/checksum and Node/offline checks; native E2EE #277 passed. Physical BLE/Wi-Fi/VPN process-death and OEM lifecycle tests and capacity/performance measurements remain unexecuted. Delivery is still at-least-once: a crash after TUN write but before the durable completion marker commits can cause redelivery; exactly-once is not claimed.
