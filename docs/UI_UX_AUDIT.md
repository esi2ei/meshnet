# MeshNet UI/UX audit and design decisions

**Date:** 2026-11-30  
**Scope:** Android APK launcher identity, bundled React/WebView dashboard, navigation and Android JavaScript bridge coverage.

## Baseline findings

- The WebView header used a generic activity glyph while Android used a separate circular hexagon/medical-cross mark. Web colors were near-black/cyan while Android resources declared navy/teal.
- The 1,673-line device workspace exposed six task sections. On narrow screens its six-column navigation compressed labels; several secondary labels and metadata were rendered at 9–11 px. Inputs and buttons frequently used 40–44 px minimum heights.
- The Kotlin bridge and TypeScript NativeBridge declaration both contained 82 methods. The component called 80 methods directly; the application shell called getRuntimeStatus, while getOfflineWalletAddress was a redundant read path without a user-visible action.
- Advanced group, trust, arbitration, relay and settlement controls were already surfaced in the Group / Wallet / Network areas. The main issue was discoverability and density, not a need to duplicate service implementations.

## Online and platform references

- Android accessibility guidance calls for at least 48 dp interactive targets, 4.5:1 contrast for ordinary text, readable text sizing, and descriptions for UI elements: https://developer.android.com/design/ui/mobile/guides/foundations/accessibility
- Android adaptive UI guidance recommends responsive layouts, multipane content and navigation rails for expanded layouts: https://developer.android.com/guide/topics/large-screens/user-interface
- Android navigation guidance adapts primary navigation to window size rather than forcing one pattern across phone and expanded screens: https://developer.android.com/design/ui/mobile/guides/layout-and-content/layout-and-nav-patterns
- Tailscale's device web interface separates read-only device information from authenticated changes, and exposes settings appropriate to the platform: https://tailscale.com/docs/features/client/device-web-interface

The implementation borrows these interaction principles without copying another product's branding or implying MeshNet has hosted coordination or operational guarantees it does not provide.

## Changes in this pass

- Introduced one MeshNet mesh-node mark for the web favicon/header and Android adaptive launcher icon; aligned core colors around navy and teal.
- Prioritized device controls above telemetry on phone-sized viewports while retaining a side-by-side console on wide displays.
- Reflowed navigation from six compressed columns to a 3-column phone layout and six-column wide layout; added an icon, accessible name and task summary for each section.
- Increased dashboard copy to at least 12 px and established a 48 px minimum for interactive controls. Muted labels use slate-400, measuring 7.17:1 against the base navy (#0B1520) and 6.30:1 on the control-card surface (#122232); the prior slate-500 measured 3.86:1 on the base navy. Focus treatment was strengthened.
- Added an explicit offline-wallet address refresh action so the read API is also accessible from the wallet screen.
- Added tools/verify_ui_feature_coverage.py to fail when Kotlin bridge methods, TypeScript declarations, UI calls or navigation panels drift apart, or when low-contrast muted tokens, sub-12 px dashboard copy or undersized controls return. The verifier is part of the offline validation entry point.

## Verification boundary

Static bridge/navigation verification checks the source-level contract, not the usability of actual Android interactions. The React production build, APK packaging, Android TalkBack review, measured color contrast, small/large-screen device review and physical-device usability checks require exact-head CI and device evidence. No source-only check is described as physical-device or release acceptance.


## Follow-up: guided everyday workflows

**Implementation branch:** `feat/ux-guided-workflows-20261130`

- Added a Home landing panel as the default control-center view. It explains the first steps, reports whether the Android runtime and local mesh are ready, and links directly to messaging, files, group management and wallet tools.
- Added plain-language descriptions for each navigation destination and a short glossary for mesh, end-to-end encryption, control plane and Devnet. The product language remains English by design; this pass does not change localization.
- Made the most recent action result visible in the section helper strip, instead of requiring users to discover the Activity tab before understanding the result.
- Kept the normal mesh start/stop controls visible and explained what starting a local mesh does and does not enable.
- Grouped secondary/technical functions behind disclosure panels: identity export, traffic diagnostics, protocol compatibility, governance, disputes, manager/member administration, recovery/revocation, Internet gateway, relay capacity, policy projections, record history and delivery evidence. No underlying bridge actions or modules are removed.
- Moved the control center ahead of live topology and low-level telemetry on both phone and wide layouts. Technical diagnostics remain available in a clearly labeled disclosure and are no longer the first task a new user encounters.
- Extended the offline UI verifier to guard the Home entry point, plain-language helper content, seven navigation destinations, advanced-feature disclosures and the retained diagnostics entry.

## Validation still required

The source verifier checks the UI contract and discoverability markers, not whether a first-time user can complete each task without help. Exact-head CI must pass, and the changed APK still needs visual inspection on a narrow phone and a larger screen plus a brief human usability walkthrough. Hardware permissions, radio behavior, E2EE readiness and external service availability remain dependent on the actual device and deployment configuration.

- Moved the decrypted E2EE inbox into the Messages section, adjacent to the composer, and added an explicit empty state plus a note that acknowledgement is device-local rather than proof of group-wide delivery.
- Kept message author controls beside the message workflow and left delivery receipts under a separate technical disclosure.
- Added a plain-language wallet boundary at the point of use: local vouchers are provisional device-to-device test records, not cash, cryptocurrency or a guaranteed global balance. Escrow lookup, bilateral settlement and receiver attestation are grouped into an advanced disclosure so they do not interrupt the common local-wallet path.
- The dashboard pauses its 1.5-second native-status polling while the Android app is backgrounded, then refreshes and resumes polling when the app returns to the foreground.

- Set the advanced disclosure headers to a 48 px minimum touch target on mobile, matching the dashboard's existing control target floor; the offline verifier now guards this too.


## Follow-up: Android resilience and dedicated settings

**Implementation branch:** `fix/android-crash-settings-ux-20261130`

- Added a dedicated Settings destination for device permissions, privacy/online integration consent, group E2EE, the optional global bridge, experimental v7 delivery, identity export and explicit credential/data removal. Destructive actions still require Android-side confirmation.
- Added a direct Android app-settings deep link so users can review nearby-device, Bluetooth, Wi-Fi, microphone, camera, notification and VPN permissions in the operating system.
- Preserved safe defaults: online integrations, global relaying and experimental delivery remain opt-in. Controls stay unavailable only when actual platform or protocol prerequisites are not met; Settings explains those prerequisites.
- Changed primary navigation to a responsive 2-column phone grid, 4-column medium-screen grid and 8-column expanded-screen grid, keeping all eight destinations visible without horizontal scrolling.
- Added WebView main-frame failure and renderer-process recovery. A failed renderer is detached and destroyed, the local dashboard is rebuilt up to a bounded retry count, and a native fallback screen offers retry and Android settings instead of leaving a blank screen.
- Reset the bounded WebView recovery counter after the active bundled dashboard finishes loading successfully, so the retry limit applies to consecutive failures rather than the entire Activity lifetime; the source verifier now guards this lifecycle transition.
- Wrapped native runtime-status reads with a complete fallback snapshot and added explicit service-bind/unbind error handling so an optional status provider or service transition cannot take down the dashboard UI.
- Removed the redundant duplicate startup status read and changed foreground polling from 1.5 to 3 seconds. Native callbacks still publish immediate updates after user actions.
- Added instrumentation coverage for launching the Android Activity and source-level assertions for the Settings route and actions. CI is the final execution point for the requested end-of-work test pass.

## Verification boundary

A device logcat is needed to identify the original force-close stack trace with certainty. These changes cover the missing WebView lifecycle recovery path and contain status-provider failures; they do not prove every possible native exception is eliminated. Android permission grants, radio behavior, wallet-provider handoff and a human visual walkthrough still depend on the target phone.


## Targeted relationship audit: runtime status and Settings state

- Completed a field-level contract check between `NativeRuntimeStatus` and the Android JSON snapshot. The service-disconnected branch previously omitted `optedIn` and all five group-capability counters; it now returns explicit false/zero defaults matching the browser initial state and the safe-fallback state.
- The optional online-integration checkbox was controlled by `runtime.onlineIntegrationsEnabled`, while the Android setter only wrote SharedPreferences. It now updates React state immediately and Android publishes the persisted runtime snapshot back through `MeshNetUI.onNativeEvent`.
- Extended the offline verifier and bundled-dashboard instrumentation assertion to guard both relationships against regression.
- Targeted paths: disconnected-service status, settings preference write/readback, JavaScript bridge method parity, and settings control state synchronization.


### Follow-up: service-bound but not-yet-ready state

- The first status audit covered a null Activity service reference, but the normal Android path often binds the service before any group or router is initialized. The Service's own not-initialized JSON branch also needed explicit zero counters; these are now present at their actual source of truth.
- Confirmed that `append()` already publishes the updated `NativeRuntimeStatus`. The online-integration setter therefore persists the preference and reports the event once; an extra duplicate publish was removed. The React checkbox still updates optimistically and is reconciled from that native snapshot.
- The verifier now inspects `MeshForegroundService.groupCapabilityStatusJson()`, not just the Activity's disconnected fallback, and asserts the full zero-valued capability contract.


### Follow-up: keep every destination visible on mobile

- Replaced the horizontally scrolling eight-tab strip with a responsive 2-column phone grid, 4-column medium-screen grid and 8-column expanded-screen grid. All eight sections are visible without requiring a swipe to discover Settings or Activity.
- The source verifier now guards the responsive navigation layout and all eight destination panels.


### Follow-up: consume native event snapshots once

- `publishRuntimeStatus` already includes the full runtime snapshot. The React callback previously set that state and then immediately fetched the same snapshot again. It now consumes the event payload directly, initializes the E2EE HTTPS endpoint from the same payload when needed, and only falls back to a read when the event has no status object.
- The offline verifier guards against reintroducing a duplicate bridge read on native events.


### Follow-up: group-action prerequisites and truthful operation results

- Group E2EE, v7 delivery and global-bridge preferences are group-scoped. The native service clears the active membership when the mesh stops, so those writes cannot be committed while stopped even when a local opt-in value was previously set. Settings and the duplicate Group controls now keep those switches disabled until the mesh is running, and Settings explains why.
- The Group policy rebroadcast action now reports the Boolean returned by Native instead of silently ignoring it.
- The device-revocation ACK action now parses the control-plane result and reports success only when the server returns `acknowledged: true`; it refreshes pending events after a confirmed acknowledgement. A failed or rejected ACK is no longer shown as success.
- The offline verifier guards both active-mesh prerequisites and truthful operation-result handling.


### Follow-up: group-action availability

- Group policy rebroadcast and server-acknowledgement of owner-signed device revocation both require the active local group/control-plane context in the Android service. Their UI buttons are now disabled while the mesh is stopped, matching the native prerequisites.
- The offline verifier guards both active-mesh conditions.

### Follow-up: truthful Devnet transfer feedback

- Changed the Android JavaScript bridge to return whether the Devnet transfer request passed local checks and was accepted for wallet handoff. Validation failures (including disabled optional-online consent, missing wallet authorization, invalid amount/address and wallet-association setup failures) return `false`; asynchronous wallet signing/chain submission remains a later operation and is not reported as completed by this return value.
- Hardened the shared synchronous UI-bridge dispatcher: a timeout cancels a callback only while it is still queued; if execution has started, the caller waits for the real result. This prevents a false rejection followed by a late privileged operation.
- Updated the TypeScript bridge contract to `boolean` and the wallet button to distinguish “accepted by Android; waiting for wallet authorization” from “Android did not start the transfer”. The UI no longer shows a successful wallet handoff merely because the user tapped the button.
- Added an Android instrumentation regression for rejection while optional online integrations are disabled, and extended the offline source verifier to guard the consent check ordering, Kotlin/TypeScript return type and non-optimistic UI copy.
- Verification boundary: this test exercises local consent rejection only; real MWA wallet approval, signing, Devnet submission and confirmation still require the external wallet/device and network.

### Startup and service lifecycle follow-up

- Opening the bundled dashboard now binds only to an already-running `MeshForegroundService`; it does not create the stopped foreground service as a side effect of launching the UI. The explicit user-initiated mesh-start path retains `BIND_AUTO_CREATE`.
- Startup recovery of the offline-library catalogue keeps individually verified entries available in memory when the best-effort index rewrite fails. A targeted instrumentation regression injects that write failure.
- Restoring pending offline-wallet chunks is guarded against a failed SharedPreferences rewrite so that a persistence error does not abort foreground-service initialization. The validated in-memory state remains available for a later retry; this failure is logged and is not reported as durable persistence success.
- The explicit mesh-start path now enters foreground immediately after notification-channel and user-intent validation, before Keystore credential reads or old-group SQLite cleanup. Startup rejection paths remove the temporary foreground notification, and the offline verifier guards the ordering and cleanup.
- Service `onCreate()` now only prepares the notification channel. SQLite queue, Keystore credential, wallet and offline-library stores are initialized lazily after foreground promotion on `ACTION_START`; the explicit forget-credentials path initializes them before cleanup. STOP/destroy paths tolerate an uninitialized service instance, and the verifier guards this lifecycle boundary.
- Group startup now places OfflineLibrary, membership store/event, Router and transport construction inside one guarded initialization boundary. Unexpected setup exceptions are logged, the partially initialized mesh is cleaned up best-effort and the foreground notification is removed instead of letting an uncaught service exception terminate the app. The source verifier checks that the guard covers these cross-layer constructors.

### Home navigation and Android system Back follow-up

- The Home overview now explains all eight primary destinations, including Home and Settings, rather than omitting two entries from the section guide.
- Android system Back is routed through the bundled dashboard. From any secondary destination it returns to Home; when Home is already selected (or the WebView bridge is unavailable), Android retains the normal Activity Back behavior. A bounded 750 ms fallback ensures an unresponsive WebView cannot trap Back indefinitely. The foreground mesh service is not stopped by leaving the dashboard.
- Added an API 36 instrumentation regression that selects Settings, invokes the Activity Back callback, verifies that Home becomes selected and checks that the Activity remains open. The source verifier also guards the React callback, Android delegation and complete Home overview.

### Message receipt durability follow-up

- Fresh v6 message delivery now commits its replay marker to the durable receiver store before generating an ACK or forwarding the frame. If the replay-marker write fails, the router returns a retryable failure and does not issue a receipt that could cause the sender to retire its durable copy.
- Added Android instrumentation regressions proving the receipt is queued only after the marker commit and that an injected storage failure withholds the receipt. The source verifier guards the persist → ACK → relay ordering.
- Boundary: this protects the router's replay/receipt ordering; application payload handlers still need their own idempotency/atomicity contracts for side effects that span other stores.

### Group passphrase validation before cleanup

- Centralized the native minimum group-passphrase length at 24 characters. The Network setup blocks a non-empty shorter value and the foreground service rejects it before opening persistent stores, reading saved credentials or clearing previous-group queues and membership. Blank input remains the explicit reuse-saved-credential path.
- Added a boundary instrumentation test for exactly 24 characters and source guards for validation ordering and preservation of old group data on rejection.

### Group-switch rollback follow-up

- A replacement group passphrase is now committed before the previous group's membership/outbox data is deleted. The service snapshots verified membership events first; if the following SQLite outbox transaction fails, it restores those events and the prior saved credential. If credential rollback itself fails, it clears the old encrypted outbox best-effort so old-key ciphertext cannot be replayed under the new key.
- Added `MeshGroupMembershipStore.allEvents()` for a verified all-group snapshot and an instrumentation test proving a snapshot survives clear/restore across multiple groups. The source verifier guards the save → membership clear → outbox clear order and compensating paths.

### Encrypted E2EE vault credential-removal boundary

- The destructive Settings action now deletes the encrypted `MeshE2eeStateStore` record and Android Keystore AES key as well as native group credentials, the mesh outbox, membership, and offline-library namespaces. It also clears the local E2EE opt-in/control-plane preferences and reports incomplete deletion rather than success if any part fails.
- E2EE state removal increments a durable generation and installs a forgotten-state fence. Existing coordinators cannot write into the new generation, even after a later explicit opt-in. A new coordinator can activate only after the encrypted AtomicFile base, backup and staging copies are all confirmed absent.
- Added instrumentation coverage for deletion, stale-writer rejection and explicit re-activation. The source verifier guards the Settings deletion path and the vault lifecycle fence.


### Exact-head CI validation for Draft PR #55

**Validated head:** `d1fb89d2dd4d76229bc9e2e3c15f12a8c39a5ae3` (2026-11-30)

- Node 22 TypeScript typecheck and production dashboard build passed.
- Offline infrastructure and roadmap validation passed; the Python suite reported 23 tests passed.
- Native vodozemac tests passed (6/6); Android native libraries built and ABI verification passed.
- Android debug APK assembly and APK signature/checksum verification passed.
- The complete API 36 emulator instrumentation suite finished **443/443 tests, with 0 skipped and 0 failed**. This includes the new launcher/settings/Back-path instrumentation in this branch.

This is emulator CI evidence for the unmerged Draft branch. It does not replace a real-phone launch/recovery check, permission and TalkBack walkthrough, BLE/GATT or Wi-Fi Aware/Direct interoperability, OEM background/process-death testing, or the unavailable crash stack trace from the originally affected device. No physical-device acceptance is claimed.

### E2EE Forget/queued-opt-in race follow-up

- The Android service now owns one synchronized E2EE coordinator instance. The explicit opt-in path captures that coordinator (and its lifecycle generation) before submitting asynchronous enrollment work, rather than constructing it later inside the executor task.
- Credential Forget waits on the same coordinator lock before removing the encrypted vault and detaching the coordinator. A delayed opt-in task from the prior generation therefore remains fenced and cannot reactivate a new vault after Forget.
- The durable lifecycle-generation fence remains the final fail-closed boundary for stale writes. This is source-level lifecycle protection; device-level process-death, Keystore invalidation and real multi-device interoperability still require the documented Android/device acceptance matrix.

- Mutating/network-facing coordinator operations re-check their captured lifecycle generation at entry, before fetching, publishing, sending, retrying or changing inbox/epoch state. The coordinator lock serializes active work with Forget; the generation check rejects stale work that reaches a later phase after deletion.


## Follow-up — AI-assisted product UI redesign (2026-12-01)

**Implementation branch:** `fix/ui-ux-redesign-20261201`  
**Research:** see [AI-assisted UI/UX redesign research](AI_ASSISTED_UI_UX_REDESIGN.md).

The next redesign pass addresses information architecture rather than adding decorative polish:

- Four everyday destinations (Home, Messages, Network and Files) remain directly visible; Group & safety, Wallet, Settings and Activity move to an accessible More menu. All eight destinations and their existing native actions remain available.
- Home now prioritizes the live mesh state, a primary next action, four common task shortcuts, a compact connection-readiness summary and a collapsed product explanation.
- The previous long Home checklist/tab directory is removed from the first screen.
- The Android/WebView shell and existing feature panels receive a shared neutral/teal visual system, with responsive layouts and clearer status hierarchy.
- No Kotlin/Rust/JNI/native bridge signatures, persistence paths, protocol semantics, offline-first routing or optional-consent defaults are changed.

**Validation boundary:** source-level navigation and content changes are committed on the working branch. Exact-head Node build, Android API 36 instrumentation, APK artifact/signature, phone/tablet visual review, TalkBack and real-user task testing remain acceptance gates. The implementation is not declared UX-accepted until those checks and human usability review are complete.


### Accessibility and redesigned-navigation follow-up — 2026-12-01

A focused source review of the redesigned dashboard found that the Home help disclosure overrode the shared 48 px touch-target rule with a 46 px minimum, and multiple helper labels used 9–11 px text. The redesign branch now restores the disclosure to 48 px and raises dashboard CSS text declarations to a 12 px minimum. The offline verifier checks both invariants.

The More navigation now exposes the current secondary destination through an accessible label and `aria-current` state on its entries. Pressing Escape dismisses the menu and restores focus to its toggle. The Android system-Back instrumentation was updated to open More, select Settings, verify the current-section announcement, press Back, and assert that Home is selected without finishing the launcher Activity.
The More toggle now synchronizes its state ref before an Android Back callback can arrive, and both Escape and Android Back restore focus to the toggle. Selecting a secondary destination also restores focus after the new section is rendered, so focus never remains on a removed menu item. API 36 instrumentation exercises Back while More is open, verifies the menu is dismissed and checks the active element before continuing through More → Settings → Home.

These are source changes and a revised instrumentation test on the unmerged UI redesign branch. Exact-head Android/API 36 execution is still required. TalkBack, font scaling, 320 px layouts, larger-screen visual review and human task testing remain open acceptance work; no device-level accessibility acceptance is claimed.


### Text contrast follow-up — 2026-12-01

The responsive light-surface theme initially retained several muted foreground colors from the dark dashboard palette. Contrast calculations showed some new 12 px helper labels between 3.2:1 and 4.1:1 on their actual light surfaces. The redesign now uses darker secondary-text tokens across the top bar, navigation, More descriptions, Home shortcuts, readiness summaries, help copy, legacy feature-panel text and input placeholders. The source verifier calculates WCAG relative luminance and requires at least 4.5:1 for the covered normal-text pairs. This is a targeted token audit; a complete rendered-state contrast review across every conditional panel and status color is still required.
