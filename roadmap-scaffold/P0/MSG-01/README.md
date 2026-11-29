# MSG-01 workstream


## Receiver crash recovery and receipt outbox

`FileGroupInboundStore` stores the encrypted body, signed snapshot and replay marker in one atomic blob transaction. `GroupDeliveryRouterIntegration` emits/retries the receipt even when the frame is a duplicate, because a prior process can crash after message commit but before receipt dispatch. `PerMemberReceiptTransport` derives a deterministic receipt ID from group/message/member/type/snapshot; `FileReceiptDispatchOutbox` retains the exact signed bytes and sent marker for idempotent retry after reconnect. The real app-owned SQLite adapter is still required for production scale and must commit the same state on the existing Outbox database transaction boundary.
