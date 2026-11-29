# MeshNet v26 — source-work record (not a test report)

**Date:** 2026-11-29  
**Mode:** offline source editing and manual source inspection. The user explicitly requested that no tests be run and that module connection/code completion take priority. Accordingly, no test suite, validator, compiler, typecheck, Android build, web build or runtime deployment was executed for this continuation.

## Source changes included

1. Connected signed control-plane group proposal create/list/vote actions through a dedicated `MeshForegroundService` executor, `MainActivity` native bridge and `PhoneWorkspace` Group screen. The API freezes the ACTIVE voter snapshot, stores votes immutably, and returns only the caller's own vote as `my_vote`.
2. Connected owner-authorized gateway quota configuration and short-lived, one-use bearer-session requests. Credentials are held in memory only, expire out of service status, and are cleared from UI status on quota changes.
3. Corrected the Android gateway protocol contract check to accept the server's actual descriptive `HTTP CONNECT … TCP 80/443` protocol value, rather than expecting the short literal `http-connect`.
4. Hardened gateway quota changes in the control plane: serialize them with session issuance using the group row lock; calculate today's committed bytes and outstanding reservations; reject a quota below that floor; expire unclaimed `ACTIVE` tokens after a policy change; preserve already claimed sessions only within their pre-reserved cap.
5. Connected read-only finalized escrow event lookup by order PDA from the Wallet screen through the signed control-plane client to the optional settlement indexer.
6. Connected the existing E2EE edit/delete policy through the author-only PhoneWorkspace controls, native bridge, signed control-plane mutation, revision/expiry/author checks, Megolm replacement encryption and encrypted local owned-message history. The feature remains per-group opt-in; pending offline creates must first be accepted by the server.
7. Connected the existing owner manager-registry and suspend/replace endpoints to the PhoneWorkspace Group screen. The UI calls the native bridge; the service applies the `ManagerSuspensionAndReplacement` owner-signature policy and the server atomically updates the role with generation compare-and-set.
8. Updated the integration graph, module disposition notes, README, source-integration history, offline build status, bundle contents and completion report with the actual connections and their boundaries.

## Important product and trust boundaries

- Server-recorded proposal outcomes are not automatic execution of manager changes, access control, arbitration rulings or financial actions.
- The HTTP CONNECT gateway allows TCP ports 80 and 443 only. It is not a general VPN, TUN, UDP relay or NAT service. The operator must separately deploy/enable the service with suitable TLS and a reachable host. The template's `localhost` host is not suitable for remote phones.
- A gateway policy change expires unclaimed tokens. Already claimed sessions drain only within the byte reservations created before the policy change. Disabling the group prevents new credentials; it does not forcibly kill an already-established TCP stream.
- The escrow lookup displays an event already ingested by the optional indexer; it does not send money, create a transaction, prove global balance, or reconcile the offline voucher system.
- E2EE edit/delete is connected for locally authored accepted messages. The non-E2EE chat history is not part of this signed revision contract, and queued offline creates cannot be mutated until the server accepts the CREATE event.
- The roadmap scaffold count is now 72/104 wired/release-gated and 32 source-only. One previously misclassified source-only row (`MessageEditDeleteExpiry`) was promoted because its signed E2EE app path is demonstrably connected; no new scaffold source file was added.

## Not executed by design

No test script, test case, source validator, syntax checker, type checker, compiler, Gradle task, npm build, Rust/Cargo/Anchor build, Docker service or live network/chain action was executed in this v26 continuation. The v25 test outcomes remain historical; they must not be interpreted as validation of the v26 changes.

## Current external acceptance gates

Android Gradle wrapper/SDK/dependency availability, Android runtime and Keystore/SQLite behavior, browser/native dashboard build, device-to-device proposal delivery and offline interoperability, PostgreSQL deployment, HTTPS certificates, public gateway host and TLS, gateway traffic/abuse controls, Solana Devnet program deployment/initialization and finalized indexer operations, chain reconciliation, and independent security/financial review remain unverified.


### Further source wiring correction

- Corrected the roadmap disposition for `MessageEditDeleteExpiry`: the E2EE author edit/delete path already reaches the app UI, native bridge, `MeshForegroundService`, `MeshE2eeCoordinator`, device-bound detached signature, server revision guard, encrypted Megolm replacement and encrypted owned-message history. The register now marks that module as live app integration rather than source-only. E2EE is still explicit per-group opt-in; queued offline creates cannot be mutated until server acceptance.
- Gateway policy changes are serialized with new credential issuance using the group-row lock. An enabled quota cannot be lowered below today's committed traffic plus outstanding ACTIVE/IN_USE reservations. Unclaimed ACTIVE tokens are expired on a successful policy change; already-claimed streams may drain only within their existing reserved byte cap and expiry. Disabling issuance does not forcibly kill an in-use TCP stream.
- Settlement BIGINT base-unit amounts are returned as decimal strings to avoid JavaScript number rounding. The UI is read-only and performs no transfer.
- Manager suspension timestamps are serialized by the server in seconds but consumed by the local manager policy in milliseconds; the service now performs an explicit checked seconds-to-milliseconds conversion. The server requires JSON integers for manager generation/time.
- Fixed the `GroupManagerRegistry` UI type to include its optional read-error reason, matching the fields consumed by the screen.
- Owner manager lifecycle controls are connected from the Group screen through the signed native service. Suspension/replacement needs an online control plane and an owner whose enrolled device identity is active; server generation checks reject stale transitions. A group vote does not cause a role transition.

No test, source validator, compiler or build was run.
