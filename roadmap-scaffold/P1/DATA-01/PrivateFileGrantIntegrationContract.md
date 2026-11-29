> **Production status: PARTIALLY WIRED IN SOURCE.** Active service/catalogue/transfer/portal hooks and a native/WebView recipient-selection/grant-management UI now exist in v16, but Android/device acceptance and semantic grant-state confirmation remain open.

# DATA-01 — private-file grant contract (v16 source integration)

**Status:** owner policy, recipient approval, encrypted grant persistence and source-level enforcement hooks are connected to the active Android service paths. `READ` and `DOWNLOAD` are guarded in source; `FORWARD` and `DELETE` are not active guarantees.

## Security contract

A private-file read is authorized only by an owner-signed `FileAccessGrant` that binds all of the following fields in a domain-separated canonical payload:

- SHA-256 content ID and group ID;
- owner node ID, recipient node ID and the recipient device-key fingerprint;
- a non-empty explicit permission set (`READ`, `DOWNLOAD`, `FORWARD`, `DELETE`);
- issue time, expiry time, monotonic grant version and revocation state.

The owner signature is verified before persistence and again at the point of authorization. The requested file, group, owner, recipient, recipient key fingerprint and permission must exactly match the grant. Expired, revoked, malformed, wrong-group, wrong-recipient, wrong-device-key and unverified grants fail closed. A revocation is represented by a newer owner-signed grant version with `revoked=true`; stale versions cannot replace a newer grant.

A separate `RecipientApproval` is signed by the recipient device. It binds the same file/group/owner/recipient/device tuple and a bounded approval window. The verifier is explicitly called with the recipient identity, not the owner identity. Recipient approval is evidence of recipient consent; it does not replace the owner's access grant.

## Persistence contract

`FilePrivateFileGrantPersistence` stores records in a bounded, versioned binary format using `AtomicBlobPersistence`. The store is group-bound and uses a distinct backing key per group, caps entries, rejects duplicate keys, requires strictly increasing versions, returns defensive copies and fails closed on malformed/truncated/future-format data. For production, its `AtomicBlobPersistence` must be the encrypted, group-scoped Android Keystore-backed SQLite adapter; a plaintext file adapter is only for local JVM tests.

The active Android composition `AndroidPrivateFileAccessRuntime` now configures this repository over `AndroidGroupDeliveryRuntime.blobs`, the current group's AES-GCM/Android Keystore-backed SQLite blob adapter. Android Keystore/SQLite behavior, migration, backup/restore and key invalidation are still unverified in this environment. See `integration/PrivateFileGrantLiveWiringAudit.md` for the connected source paths and exact limits.

## Remaining production wiring and acceptance gates

1. Improve the recipient picker with verified human-readable identity confirmation and show authoritative installed-grant state; the current UI displays truncated node IDs and queues signed actions but cannot prove remote application-level installation.
2. Add recipient-level semantic acknowledgements and retry/reconciliation for grants and revocations. A directed transport queue/ACK is not proof the recipient installed the policy.
3. Decide whether `FORWARD` and `DELETE` are supported; only `READ` and `DOWNLOAD` are enforced by the current active source path.
4. If privacy against other shared-key group members is required, add per-recipient content encryption, onboarding, key rotation/revocation and forward secrecy; current directed frames still use the shared group key and are not E2E.
5. Add Android SQLite/Keystore migration, backup/restore, key invalidation and corruption tests, then test on at least two physical devices.
6. Document that a recipient can retain/copy bytes already downloaded; remote grant revocation cannot remotely erase existing copies.

Until these gates pass, do not mark the DATA-01 private-file authorization acceptance item complete and do not claim end-to-end confidentiality, encrypted content-at-rest, or guaranteed remote erasure. Existing public catalogue content remains public unless it is explicitly converted through the private service path.

## Local verification scope

The v16 pure-JVM harness executes the policy/storage helpers and compact-node-ID mapping, including exact identity binding, owner/recipient signature roles, expiry, revocation, capacity, version monotonicity, restart persistence and corrupt-store fail-closed behavior. Three new tests cover deterministic stable-ID and key-fingerprint mapping. The Android adapter, service/router, real SQLite/Keystore behavior, HTTP portal and physical-device transfer path have not been compiled or executed by this harness; see the v16 live-wiring audit for the source-level integration boundary.
