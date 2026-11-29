# DATA-01 — live private-file grant wiring audit (v16)

**Source state:** connected to the active Android service, offline-library catalogue, transfer receiver, portal projection and MainActivity/WebView UI in this source bundle.  
**Acceptance state:** partial; Android compilation, instrumentation, semantic grant acknowledgements, clear human identity confirmation and physical-device tests remain open.

## Identity binding

The active `MeshDeviceIdentity.nodeId` is a compact URL-safe identifier, not the 64-hex identifier required by the grant schema. `PrivateFileIdentityBinding.stableIdForNodeId()` maps it deterministically to `SHA-256(UTF-8(nodeId))`; the encoded public key has a separate fingerprint `SHA-256(UTF-8(publicKey))`. Before either mapping is trusted, the Android adapter calls `MeshDeviceIdentity.verifyPublicKeyBinding(publicKey, nodeId)` and verifies the P-256 key derives the actual compact node ID. The stable-ID mapping is covered by three pure-JVM regression tests.

## Active path connections

1. `MeshForegroundService.publishPrivateOfflineContent()` stores the file in the existing content-addressed library, changes its visibility to private, persists a tombstone for the former public revision, creates an owner-signed recipient grant and routes the grant as a directed `~L1G` control. If grant creation or queueing fails, the item remains private locally and the method fails closed.
2. `AndroidPrivateFileAccessRuntime` composes `FilePrivateFileGrantPersistence` over `AndroidGroupDeliveryRuntime.blobs`. That adapter is a group-namespaced AES-GCM SQLite blob store using the Android Keystore key provider. If the encrypted runtime cannot be initialized, private transfers remain blocked.
3. On receipt of `~L1G`, the service decodes the bounded envelope, checks the authenticated outer sender against the ACTIVE roster and grant owner, verifies the owner's P-256 signature, exact group/recipient/device fingerprint, expiry and monotonic version, then records only the private catalogue entry. Revocations remove the remote listing and cancel pending requests.
4. A private download uses `~L1Q2`, not the legacy public `~L1Q`. The recipient signs a bounded `RecipientApproval`; the owner validates that signature against the exact authenticated outer origin and the current owner grant for that requester. The owner-side path deliberately does not call the recipient-local `authorize()` API as though the owner were the recipient.
5. `MeshFileTransfer` calls the injected authorizer before accepting a manifest, on every chunk, before completion/recovery, when listing completed files and before export/read. A missing private catalogue row is not a public fallback when persisted grant history exists. Revoked or expired access fails closed at the next enforcement boundary.
6. The generic HTTP portal lists only local non-private items. The service JSON projection hides remote private items unless current READ and DOWNLOAD grants remain valid; a local owner can still see its own private catalogue item.
7. Removing a local private item first creates higher-version owner-signed revoked grants for prior recipients whose old public key still matches the recorded fingerprint, attempts to queue those revocations, then persists the catalogue tombstone and removes the local blob.
8. The runtime exposes only locally ACTIVE peers whose public keys pass the cryptographic node-ID binding check. `MainActivity` exposes private-publish/grant/revoke bridge methods, and `PhoneWorkspace` provides recipient selection, private publishing, per-recipient grant/revoke controls and explicit privacy-boundary disclosure. A cancelled private document picker clears the pending recipient selection.

## Explicit scope limits — do not overclaim

- This is owner-enforced application-level authorization and visibility filtering, **not end-to-end confidentiality against other members of the shared-key group**. Directed control frames still use the existing group transport; the group key is shared.
- The offline-library content blob itself is not made per-recipient encrypted at rest by this change. Grant records are stored in the existing group-scoped encrypted SQLite blob store; that does not imply the file content is encrypted there.
- Only `READ` and `DOWNLOAD` are enforced in the active path. `FORWARD` and `DELETE` remain policy vocabulary, not active guarantees.
- Grant/revoke messages use the directed router/outbox path, but this slice does not add a recipient-level semantic acknowledgement that the peer installed a grant or revoke. A transport queue/ACK is not proof of application acceptance.
- Recipient approval is a signed per-request consent token; it is not a durable approval-history ledger.
- The UI displays truncated device IDs, not user-verified names. Users must confirm the recipient's device identity out of band before granting access. The UI can queue grant/revoke actions but cannot show authoritative remote installation state.
- A device can retain or copy bytes it already downloaded. Remote revocation blocks future authorized transfer/read/export boundaries in this app; it cannot erase another device's saved or independently copied file.
- Membership is a locally observed signed roster replica. An incomplete/conflicted roster fails closed; this is not a globally authoritative membership service.
- The active Android adapter/service/UI code has not been compiled by a real Gradle/Android SDK or dependency-backed TypeScript build in this offline environment. The local harness tests pure-JVM identity/policy modules only; static source guards do not prove Android SQLite/Keystore or browser runtime behavior.

## Acceptance gates still open

1. Add a trustworthy display-name/identity-confirmation flow and show authoritative installed-grant state; current recipient UI displays truncated node IDs and exposes actions, not a confirmed application-level installed state.
2. Add recipient-side durable grant/revocation acknowledgement and retry semantics, plus recovery behavior for a recipient that was offline during revocation.
3. Decide whether `FORWARD` and `DELETE` are supported; otherwise remove them from user-facing capability claims.
4. Add per-recipient content encryption if privacy from other shared-group members is required; review threat model and key lifecycle before claiming E2E.
5. Run Android Gradle compilation, Android SQLite/Keystore instrumentation, expiry/revocation race tests, process restart, and physical two/three-device transfer tests.
6. Reconcile already-downloaded copies and backups through explicit recipient disclosure/policy; no remote-erasure guarantee is possible.

**Conclusion:** the active source path now has application-level owner-grant checks from catalogue discovery through transfer and portal filtering, with a basic native/WebView control surface. This is a material source integration step, but it does not close DATA-01 product acceptance or make the product release-ready.
