#!/usr/bin/env python3
"""Verify that every Android JavaScript bridge method is surfaced by the UI."""

from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
ACTIVITY = ROOT / "mobile/app/src/main/java/com/meshnet/app/MainActivity.kt"
SERVICE = ROOT / "mobile/app/src/main/java/com/meshnet/app/MeshForegroundService.kt"
WORKSPACE = ROOT / "src/components/PhoneWorkspace.tsx"
APP = ROOT / "src/App.tsx"
ANDROID_TESTS = ROOT / "mobile/app/src/androidTest/java/com/meshnet/app/MainActivityLaunchTest.kt"


def fail(message: str) -> None:
    print(f"FAIL: {message}", file=sys.stderr)
    raise SystemExit(1)


activity = ACTIVITY.read_text(encoding="utf-8")
service = SERVICE.read_text(encoding="utf-8")
workspace = WORKSPACE.read_text(encoding="utf-8")
app = APP.read_text(encoding="utf-8")
android_tests = ANDROID_TESTS.read_text(encoding="utf-8")

bridge_block = re.search(r"type NativeBridge = \{(.*?)\n\};", workspace, re.S)
if not bridge_block:
    fail("NativeBridge type declaration was not found")

typed_methods = set(re.findall(r"^\s{2}([A-Za-z_]\w*):\s*\(", bridge_block.group(1), re.M))
android_methods = set(re.findall(r"@JavascriptInterface\s+fun\s+([A-Za-z_]\w*)\s*\(", activity))
ui_calls = set(re.findall(r"(?:native|bridge)\??\.([A-Za-z_]\w*)\s*\(", workspace + "\n" + app))

if typed_methods != android_methods:
    fail(
        "TypeScript/Kotlin bridge mismatch: "
        f"missing from Kotlin={sorted(typed_methods - android_methods)}, "
        f"missing from TypeScript={sorted(android_methods - typed_methods)}"
    )

# Keep the complete runtime-status contract aligned across TypeScript, Android
# snapshots, the safe fallback snapshot and the browser-preview initial state.
def extract_braced_block(source: str, marker: str, label: str) -> str:
    start = source.find(marker)
    if start < 0:
        fail(f"{label} declaration was not found")
    opening = source.find("{", start)
    if opening < 0:
        fail(f"{label} declaration has no opening brace")
    depth = 0
    for index in range(opening, len(source)):
        if source[index] == "{":
            depth += 1
        elif source[index] == "}":
            depth -= 1
            if depth == 0:
                return source[opening + 1:index]
    fail(f"{label} declaration has unbalanced braces")
    return ""


runtime_type = extract_braced_block(
    workspace, "type NativeRuntimeStatus =", "NativeRuntimeStatus"
)
runtime_fields = set(re.findall(r"^  ([A-Za-z_]\w*)\??\s*:", runtime_type, re.M))
initial_status = extract_braced_block(
    workspace, "const initialStatus: NativeRuntimeStatus =", "initialStatus"
)
initial_fields = set(re.findall(r"^  ([A-Za-z_]\w*)\s*:", initial_status, re.M))
if runtime_fields != initial_fields:
    fail(
        "NativeRuntimeStatus/browser initial-state mismatch: "
        f"missing defaults={sorted(runtime_fields - initial_fields)}, "
        f"unexpected defaults={sorted(initial_fields - runtime_fields)}"
    )

snapshot_start = activity.find("private fun runtimeStatusJson(): String {")
fallback_start = activity.find("private fun runtimeStatusUnavailableJson(): String =")
publish_start = activity.find("private fun publishRuntimeStatus(", fallback_start)
if min(snapshot_start, fallback_start, publish_start) < 0:
    fail("Android runtime-status snapshot/fallback boundaries were not found")
runtime_snapshot = activity[snapshot_start:fallback_start]
runtime_fallback = activity[fallback_start:publish_start]
json_keys = lambda source: set(re.findall(r'\.put\("([A-Za-z_]\w*)"\s*,', source))
snapshot_fields = json_keys(runtime_snapshot)
fallback_fields = json_keys(runtime_fallback)
if runtime_fields - snapshot_fields:
    fail(f"Android runtime snapshot is missing typed fields: {sorted(runtime_fields - snapshot_fields)}")
if runtime_fields - fallback_fields:
    fail(f"Android unavailable fallback is missing typed fields: {sorted(runtime_fields - fallback_fields)}")


unwired = typed_methods - ui_calls
unknown = ui_calls - android_methods
if unwired or unknown:
    fail(f"Unwired bridge methods={sorted(unwired)}; UI calls without Android implementation={sorted(unknown)}")

tab_state = re.search(r"const \[activeTab, setActiveTab\] = useState<([^>]+)>", workspace)
if not tab_state:
    fail("Active navigation state declaration was not found")

declared_tabs = set(re.findall(r"'([a-z]+)'", tab_state.group(1)))
nav_ids = set(re.findall(r"\{ id: '([a-z]+)', label:", workspace))
rendered_panels = set(re.findall(r"hidden=\{activeTab !== '([a-z]+)'\}", workspace))
if declared_tabs != nav_ids or declared_tabs - rendered_panels:
    fail(
        "Navigation/panel mismatch: "
        f"state={sorted(declared_tabs)}, nav={sorted(nav_ids)}, panels={sorted(rendered_panels)}"
    )

# Keep dashboard body copy readable against its dark surfaces and preserve tap-target sizing.
for relative in ("src/App.tsx", "src/components/PhoneWorkspace.tsx", "src/components/MeshSimulator.tsx", "src/components/SystemInfo.tsx"):
    source = (ROOT / relative).read_text(encoding="utf-8")
    if "text-slate-500" in source or "text-slate-600" in source:
        fail(f"Low-contrast muted text class remains in {relative}")
    if re.search(r"text-\[(?:9|10|11)px\]", source):
        fail(f"Dashboard text below 12 px remains in {relative}")

# The launcher manifest uses one mipmap name for both adaptive (API 26+) and
# pre-adaptive Android. Keep the generic fallback beside the API 26 override.
manifest = (ROOT / "mobile/app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
legacy_icon = ROOT / "mobile/app/src/main/res/mipmap-anydpi/ic_meshnet.xml"
adaptive_icon = ROOT / "mobile/app/src/main/res/mipmap-anydpi-v26/ic_meshnet.xml"
if 'android:icon="@mipmap/ic_meshnet"' not in manifest:
    fail("Android launcher manifest must reference the shared MeshNet mipmap")
if not legacy_icon.is_file() or "<vector" not in legacy_icon.read_text(encoding="utf-8"):
    fail("Legacy Android launcher mipmap fallback is missing or invalid")
if not adaptive_icon.is_file() or "<adaptive-icon" not in adaptive_icon.read_text(encoding="utf-8"):
    fail("Android API 26+ adaptive launcher icon is missing or invalid")

styles = (ROOT / "src/index.css").read_text(encoding="utf-8")

def relative_luminance(hex_color: str) -> float:
    channels = [int(hex_color[index:index + 2], 16) / 255 for index in (1, 3, 5)]
    linear = [
        channel / 12.92 if channel <= 0.04045 else ((channel + 0.055) / 1.055) ** 2.4
        for channel in channels
    ]
    return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]


def contrast_ratio(foreground: str, background: str) -> float:
    lighter, darker = sorted(
        (relative_luminance(foreground), relative_luminance(background)),
        reverse=True,
    )
    return (lighter + 0.05) / (darker + 0.05)


contrast_markers = (
    ".meshnet-topbar .text-slate-400 { color: #596c7a !important; }",
    ".mn-eyebrow {",
    ".mn-more-item small { color: #596c7a;",
    ".mn-context-label {",
    ".mn-shortcut-copy small { color: #596c7a;",
    ".mn-readiness-item small { color: #596c7a;",
    ".mn-help-content {",
    ".mn-workspace [class*=\"text-slate-500\"] { color: #596c7a !important; }",
    ".mn-workspace textarea::placeholder { color: #596c7a !important; }",
)
for marker in contrast_markers:
    if marker not in styles:
        fail(f"Dashboard secondary text contrast token is missing: {marker}")

for label, foreground, background in (
    ("top bar secondary text", "#596c7a", "#ffffff"),
    ("dashboard eyebrow labels", "#536b7d", "#f8fafb"),
    ("overview labels and helper copy", "#596c7a", "#f8fafb"),
    ("primary navigation labels", "#596c7a", "#f2f6f8"),
    ("More-menu descriptions", "#596c7a", "#ffffff"),
    ("section status labels", "#596c7a", "#fafcfc"),
    ("Home shortcut descriptions", "#596c7a", "#ffffff"),
    ("connection readiness descriptions", "#596c7a", "#f8fafb"),
    ("help disclosure copy", "#596c7a", "#fbfcfd"),
    ("legacy feature secondary text", "#596c7a", "#f6f9fa"),
    ("form placeholder text", "#596c7a", "#ffffff"),
):
    ratio = contrast_ratio(foreground, background)
    if ratio < 4.5:
        fail(f"{label} contrast is below WCAG AA for normal text: {ratio:.2f}:1")

if not re.search(r"\.meshnet-control\s+:is\(button, input, select, textarea\)\s*\{[^}]*min-height:\s*48px", styles, re.S):
    fail("Dashboard interactive controls must retain 48 px minimum targets")
if not re.search(r"\.mn-primary-action\s*,\s*\.mn-secondary-action\s*\{[^}]*min-height:\s*48px", styles, re.S):
    fail("Home primary and secondary action buttons must retain 48 px minimum touch targets")
if not re.search(r"\.meshnet-control\s+summary\s*\{[^}]*min-height:\s*48px", styles, re.S):
    fail("Dashboard disclosure summaries must retain 48 px minimum touch targets")
if not re.search(r"\.mn-help-disclosure\s+summary\s*\{[^}]*min-height:\s*48px", styles, re.S):
    fail("The Home help disclosure must not override the 48 px touch-target floor")
small_font_sizes = [float(size) for size in re.findall(r"font-size:\s*(\d+(?:\.\d+)?)px", styles) if float(size) < 12]
if small_font_sizes:
    fail(f"Dashboard CSS contains text below 12 px: {small_font_sizes}")


# Keep the everyday journey task-oriented without removing advanced controls.
if "useState<'home' |" not in workspace or "('home')" not in workspace:
    fail("Home must remain the default control-center view")
for required_marker in (
    "YOUR MESH, AT A GLANCE",
    "Set up your mesh",
    "Quick actions",
    "Connection status",
    "How MeshNet works",
    "mn-shortcut-grid",
    "mn-readiness-grid",
    "LATEST UPDATE",
    "Android app required",
    "Message acknowledged on this device",
    "File transfer cancellation requested",
):
    if required_marker not in workspace:
        fail(f"Task-oriented Home/dashboard marker is missing: {required_marker}")
if "mn-home-hero" not in workspace or "mn-help-disclosure" not in workspace:
    fail("The Home screen must keep a clear primary action and a collapsed contextual explanation")
if "This is a local voucher wallet" not in workspace:
    fail("The wallet must distinguish provisional local vouchers from real money")
if "Live mesh topology and technical diagnostics" not in app:
    fail("Technical telemetry must remain available in a clearly labeled diagnostics disclosure")
if "if (interval === null && !document.hidden)" not in app or "if (document.hidden) stopPolling()" not in app:
    fail("Android runtime polling must pause while the app is backgrounded")
if "window.setInterval(readNativeStatus, 3000)" not in app:
    fail("Runtime status polling must use the reduced foreground interval")
if "onRenderProcessGone" not in activity or "runtimeStatusUnavailableJson" not in activity:
    fail("Android WebView renderer recovery and safe runtime status fallback are required")
if "if (view === webView && url == DASHBOARD_URL) dashboardRecoveryAttempts = 0" not in activity:
    fail("A successfully loaded bundled dashboard must reset the consecutive WebView recovery budget")
if 'text = "MeshNet dashboard is unavailable"' not in activity or "MeshNet is still running" in activity:
    fail("Dashboard recovery fallback must not claim that the foreground mesh service is still running")
launcher_start = activity.find("override fun onStart()")
launcher_end = activity.find("private fun render()", launcher_start)
if min(launcher_start, launcher_end) < 0:
    fail("Android launcher binding boundaries were not found")
launcher_binding = activity[launcher_start:launcher_end]
if "bindService(Intent(this, MeshForegroundService::class.java), connection, 0)" not in launcher_binding:
    fail("Opening the dashboard must not create a stopped MeshForegroundService")
explicit_start = activity.find("private fun startMeshService()")
explicit_start_end = activity.find("private fun runWifiAction", explicit_start)
if min(explicit_start, explicit_start_end) < 0:
    fail("Explicit mesh-start service boundaries were not found")
if "bindService(Intent(this, MeshForegroundService::class.java), connection, BIND_AUTO_CREATE)" not in activity[explicit_start:explicit_start_end]:
    fail("An explicit user-initiated mesh start must still create and bind the foreground service")
if "localWebView.loadUrl(DASHBOARD_URL)" not in activity:
    fail("The WebView recovery target must use the single bundled-dashboard URL constant")
if "Runtime status event snapshot failed" not in activity or "getOrElse { JSONObject(runtimeStatusUnavailableJson()) }" not in activity:
    fail("Native status publication must contain runtime-provider failures instead of crashing the host Activity")
if "runCatching { restorePendingOfflinePayments() }.onFailure { error ->" not in service:
    fail("A failed pending-wallet startup rewrite must not abort MeshForegroundService initialization")
if "Pending offline payment state could not be rewritten during startup" not in service:
    fail("Wallet startup persistence failures must remain diagnosable in native logs")
service_create = service.find("override fun onCreate()")
service_initializer = service.find("private fun initializeLocalStores()", service_create)
if min(service_create, service_initializer) < 0:
    fail("Foreground service creation and lazy-store initialization boundaries were not found")
service_on_create = service[service_create:service_initializer]
for deferred_io in ("MeshQueueStore(this)", "secretStore.load()", "MeshOfflineLibrary(", "restorePendingOfflinePayments()"):
    if deferred_io in service_on_create:
        fail(f"Service onCreate must not perform storage/Keystore work before foreground promotion: {deferred_io}")
if "createNotificationChannel()" not in service_on_create:
    fail("The foreground notification channel must be prepared during fast service creation")
if "storesInitialized = true" not in service[service_initializer:service.find("override fun onStartCommand(", service_initializer)]:
    fail("The lazy local-store initializer must publish its initialized state only after stores are assigned")

service_start = service.find("override fun onStartCommand(")
service_end = service.find("override fun onBind(", service_start)
if min(service_start, service_end) < 0:
    fail("Foreground mesh service start-command boundaries were not found")
start_command = service[service_start:service_end]
consent_guard = start_command.find("ServiceLifecyclePolicy.canStartForeground(notificationChannelReady, userInitiated)")
foreground_promotion = start_command.find("startForeground(")
post_foreground_store_init = start_command.find("initializeLocalStores()", foreground_promotion)
supplied_passphrase = start_command.find("val supplied = intent?.getStringExtra(EXTRA_PASSPHRASE)")
invalid_passphrase_guard = start_command.find("supplied.length < MeshCrypto.MIN_PASSPHRASE_LENGTH")
credential_load = start_command.find("val stored = try { secretStore.load() }")
if min(supplied_passphrase, invalid_passphrase_guard) < 0 or not foreground_promotion < supplied_passphrase < invalid_passphrase_guard < post_foreground_store_init < credential_load:
    fail("A replacement passphrase must be validated before store initialization, Keystore reads or group cleanup")
if "existing group data was not changed" not in start_command[invalid_passphrase_guard:invalid_passphrase_guard + 500]:
    fail("A rejected short replacement passphrase must explicitly preserve existing group data")
if min(consent_guard, foreground_promotion, post_foreground_store_init, credential_load) < 0 or not consent_guard < foreground_promotion < post_foreground_store_init < credential_load:
    fail("The foreground service must be promoted before lazy store initialization and Keystore credential access")
for rejection in (
    "if (supplied == null)",
    "if (!cleared)",
    "catch (error: Exception)",
    "No saved group credentials. Open MeshNet",
):
    position = start_command.find(rejection)
    if position >= 0 and "stopForeground(STOP_FOREGROUND_REMOVE)" not in start_command[position:position + 500]:
        fail(f"Foreground startup rejection must remove its notification: {rejection}")
passphrase_start = start_command.find("val passphrase = try")
passphrase_end = start_command.find("return START_NOT_STICKY", passphrase_start)
if min(passphrase_start, passphrase_end) < 0:
    fail("Group credential transition boundaries were not found")
group_transition = start_command[passphrase_start:passphrase_end]
switch_start = group_transition.find("if (stored != supplied)")
switch_backup = group_transition.find("membershipStore.allEvents()", switch_start)
if switch_backup < 0:
    switch_backup = group_transition.find("membershipStore.events(previousGroupId)", switch_start)
credential_commit = group_transition.find("secretStore.save(supplied)", switch_start)
membership_delete = min(
    position for position in (
        group_transition.find("membershipStore.clearGroup(previousGroupId)", switch_start),
        group_transition.find("membershipStore.clearAll()", switch_start),
    ) if position >= 0
) if any(position >= 0 for position in (
    group_transition.find("membershipStore.clearGroup(previousGroupId)", switch_start),
    group_transition.find("membershipStore.clearAll()", switch_start),
)) else -1
outbox_delete = group_transition.find("outbox.clearAll()", membership_delete)
membership_restore = group_transition.find("membershipStore.merge(membershipBackup)", outbox_delete)
credential_restore = group_transition.find("secretStore.save(stored)", outbox_delete)
if min(switch_start, switch_backup, credential_commit, membership_delete, outbox_delete, membership_restore, credential_restore) < 0:
    fail("Group switching must snapshot membership, save the replacement credential first, then clear data with rollback paths")
if not switch_backup < credential_commit < membership_delete < outbox_delete:
    fail("Group-switch data deletion must not precede the replacement credential commit")
if membership_restore < outbox_delete or credential_restore < outbox_delete:
    fail("A failed group switch must restore membership and the previous credential")
mesh_start = service.find("private fun startMesh(passphrase: String)")
mesh_try = service.find("try {\n            // The content catalogue, blobs, pending downloads and revocation tombstones are", mesh_start)
mesh_failure = service.find('android.util.Log.e("MeshForegroundService", "Group startup initialization failed"', mesh_try)
if min(mesh_start, mesh_try, mesh_failure) < 0:
    fail("Group startup initialization must have an explicit failure boundary")
mesh_startup = service[mesh_try:mesh_failure]
for required_startup in (
    "offlineLibrary = MeshOfflineLibrary(",
    "membershipStore.append(localJoin)",
    "router = MeshRouter(",
    "transport = MeshBleTransport(",
):
    if required_startup not in mesh_startup:
        fail(f"Group startup recovery boundary does not include {required_startup}")
if "runCatching { stopMesh() }.onFailure" not in service[mesh_failure:mesh_failure + 600]:
    fail("Partial group startup failures must attempt cleanup without allowing cleanup failure to crash the host process")
if "if (storesInitialized) stopMesh()" not in service or "if (storesInitialized) runCatching { outbox.close() }" not in service:
    fail("Service stop/destroy paths must not dereference persistent stores before lazy initialization")
if "initializeLocalStores()" not in start_command[:start_command.find("ServiceLifecyclePolicy.canStartForeground")]:
    fail("Credential removal must initialize local stores before attempting cleanup")
if "MeshE2eeStateStore(applicationContext).clearAll()" not in service:
    fail("Forget credentials must delete the encrypted Olm/Megolm state vault, not only the legacy queue")
if "e2eeStateCleared && e2eePreferencesCleared" not in service:
    fail("Credential removal success must depend on encrypted E2EE state and opt-in preference cleanup")
state_store = (ROOT / "mobile/app/src/main/java/com/meshnet/app/MeshE2eeStateStore.kt").read_text(encoding="utf-8")
for e2ee_guard in ("KEY_FORGOTTEN", "KEY_GENERATION", "lifecycleGeneration", "activateAfterExplicitOptIn"):
    if e2ee_guard not in state_store:
        fail(f"Encrypted E2EE state lifecycle must prevent stale coordinator writes: {e2ee_guard}")
vault = (ROOT / "mobile/app/src/main/java/com/meshnet/app/MeshE2eeVault.kt").read_text(encoding="utf-8")
if "hasPersistedStateArtifacts()" not in vault or 'File(stateFile.path + ".bak")' not in vault:
    fail("E2EE state removal must verify AtomicFile recovery artifacts are gone before reactivation")
library = (ROOT / "mobile/app/src/main/java/com/meshnet/app/MeshOfflineLibrary.kt").read_text(encoding="utf-8")
if 'Recovered library index could not be persisted; keeping verified in-memory entries' not in library:
    fail("An offline-library index repair write failure must not discard verified loaded entries or abort startup")
for settings_copy in ("App settings", "Device access and permissions", "Allow optional online integrations", "Security and experimental features", "Device data and recovery"):
    if settings_copy not in workspace:
        fail(f"Settings screen is missing: {settings_copy}")
if "openAndroidAppSettings" not in workspace:
    fail("The Android app-permissions action must be callable from Settings")
if "passphrase.length < 24" not in workspace or "disabled={!runtime.native || (passphrase.length > 0 && passphrase.length < 24)}" not in workspace:
    fail("The Home/Network setup must block a non-empty group passphrase shorter than the Android minimum")

# Group-scoped preferences require an active local membership. Do not expose
# enabled-looking controls when the service has cleared its active group.
for required_guard in (
    "disabled={!runtime.native || !runtime.running || (!runtime.globalBridgeStatus.optedIn",
    "disabled={!runtime.native || !runtime.running || (!runtime.e2eeStatus.enabled",
    "disabled={!runtime.native || !runtime.running}",
    "disabled={!runtime.native || !runtime.running || !runtime.e2eeStatus.enabled}",
):
    if required_guard not in workspace:
        fail(f"Group preference control is missing its active-mesh guard: {required_guard}")
if "Group encryption and relay preferences can be changed only while this phone is joined to a running local mesh." not in workspace:
    fail("Settings must explain the active-group prerequisite for group-scoped switches")
if "result.acknowledged === true" not in workspace:
    fail("Device revocation acknowledgement must be confirmed by the native/server response")
if "const retried = native?.retryGroupPolicyCommand(row.commandId) === true" not in workspace:
    fail("Group policy rebroadcast must report whether the native retry was accepted")
for guarded_group_action in (
    'className="text-xs text-sky-300 underline" disabled={!runtime.native || !runtime.running}',
    'className={actionClass} disabled={!runtime.native || !runtime.running}',
):
    if guarded_group_action not in workspace:
        fail(f"Group policy / revocation action must require an active local mesh: {guarded_group_action}")

# Devnet transfer UI must report the native acceptance result, not an optimistic success.
transfer_start = activity.find("private fun submitSolanaDevnetTransfer(")
transfer_end = activity.find("private fun fetchDevnetRecentBlockhash()", transfer_start)
if min(transfer_start, transfer_end) < 0:
    fail("Devnet transfer implementation boundaries were not found")
transfer_method = activity[transfer_start:transfer_end]
consent_guard = transfer_method.find("if (!appPreferences.getBoolean(KEY_ONLINE_INTEGRATIONS, false))")
wallet_lookup = transfer_method.find("walletAuthStore.load()")
if consent_guard < 0 or wallet_lookup < 0 or consent_guard > wallet_lookup:
    fail("Devnet transfer must reject missing online consent before wallet authorization")
if "fun sendSolanaDevnetTransfer(recipientAddress: String, amountSol: String): Boolean" not in activity:
    fail("Android Devnet bridge must return the actual transfer-start result")
if "sendSolanaDevnetTransfer: (recipientAddress: string, amountSol: string) => boolean;" not in workspace:
    fail("TypeScript Devnet bridge return type must match Android Boolean result")
router = (ROOT / "mobile/app/src/main/java/com/meshnet/app/MeshRouter.kt").read_text(encoding="utf-8")
receive_commit_start = router.find("val handled = onFramePayload(frame.origin, plaintext) || onPayload(plaintext)")
receive_commit_end = router.find("private fun sendReceipt(", receive_commit_start)
if min(receive_commit_start, receive_commit_end) < 0:
    fail("Fresh message receive/receipt boundaries were not found")
fresh_receive = router[receive_commit_start:receive_commit_end]
replay_commit = fresh_receive.find("markReceived(frame.id, frame.createdAt)")
receipt_dispatch = fresh_receive.find("sendReceipt(frame.id, frame.origin)")
relay_dispatch = fresh_receive.find("relayIfNeeded(frame, plaintext, viaPeer)")
if min(replay_commit, receipt_dispatch, relay_dispatch) < 0 or not replay_commit < receipt_dispatch < relay_dispatch:
    fail("A fresh frame must persist its replay marker before sending a delivery receipt or relaying")
if "no delivery receipt was sent" not in fresh_receive or "return false" not in fresh_receive:
    fail("Replay-marker persistence failure must fail closed without acknowledging the message")
blocking_helper_start = activity.find("private fun <T> runOnMainBlocking(")
blocking_helper_end = activity.find("\n    inner class MeshNetBridge", blocking_helper_start)
if min(blocking_helper_start, blocking_helper_end) < 0:
    fail("The synchronous Android bridge dispatch helper was not found")
blocking_helper = activity[blocking_helper_start:blocking_helper_end]
if ("dispatchState.compareAndSet(0, 3)" not in blocking_helper or
        "dispatchState.compareAndSet(0, 1)" not in blocking_helper or
        "latch.await()" not in blocking_helper):
    fail("A timed-out Android bridge call must cancel queued work or await the actual result once execution starts")
if "Devnet transfer opened · approve or reject in your wallet" in workspace:
    fail("The dashboard must not announce wallet handoff before Android accepts the request")
if ("Devnet transfer request accepted by Android; waiting for wallet authorization" not in workspace or
        "Android did not start the Devnet transfer" not in workspace):
    fail("The dashboard must distinguish accepted and rejected Devnet transfer requests")

# Verify two-way state synchronization and complete disconnected defaults.
settings_write = activity[activity.index("fun setOnlineIntegrationsEnabled"):activity.index("fun copyOfflineWalletAddress")]
append_method = activity[activity.index("private fun append("):activity.index("private fun toast(")]
if "putBoolean(KEY_ONLINE_INTEGRATIONS, enabled)" not in settings_write or "append(message)" not in settings_write:
    fail("The online-integration setting must persist its value and report the resulting state")
if "publishRuntimeStatus(line)" not in append_method:
    fail("Native Activity events must publish the updated runtime snapshot to the controlled UI")
service_group_fallback = service[service.index("if (groupId == null || store == null || runtime == null || router == null)"):service.index("val activeRoster", service.index("if (groupId == null || store == null || runtime == null || router == null)"))]
for field in ("activeMemberCount", "v7ReadyCount", "v6OnlyCount", "expiredCount", "unknownCount"):
    if f'.put("{field}", 0)' not in service_group_fallback:
        fail(f"Service-not-ready group capability status is missing {field}")
if "setRuntime(current => ({ ...current, onlineIntegrationsEnabled: enabled }))" not in workspace:
    fail("The online-integration checkbox must update its controlled UI state immediately")
event_start = workspace.index("onNativeEvent: (event) => {")
event_end = workspace.index("      },\n    };", event_start)
native_event_handler = workspace[event_start:event_end]
if "setRuntime(event.status)" not in native_event_handler or "if (event.status)" not in native_event_handler:
    fail("Native status events must update the workspace from the supplied status snapshot")
if native_event_handler.count("refresh();") != 1 or "} else {\n          refresh();" not in native_event_handler:
    fail("Native status events must not trigger a duplicate bridge read when a snapshot is present")
disconnected_group = activity[activity.index('.put("groupCapabilityStatus", meshService?.groupCapabilityStatusJson()'):activity.index('.put("groupDeliveryProgressStatus"', activity.index('.put("groupCapabilityStatus", meshService?.groupCapabilityStatusJson()'))]
for field in ('optedIn', 'activeMemberCount', 'v7ReadyCount', 'v6OnlyCount', 'expiredCount', 'unknownCount'):
    if f'.put("{field}",' not in disconnected_group:
        fail(f"Disconnected group capability status is missing {field}")
for disclosure in (
    "Advanced: group proposals and voting",
    "Advanced: disputes and arbitration",
    "Manage members and device roles",
    "Advanced: device identity, recovery and revocation",
    "Advanced: restricted Internet gateway",
    "Delivery receipts and technical evidence",
):
    if disclosure not in workspace:
        fail(f"Advanced feature grouping is missing: {disclosure}")
if 'aria-label="Main sections"' not in workspace or "className=\"mn-nav\"" not in workspace or "className=\"mn-more-menu\"" not in workspace:
    fail("Primary navigation and the accessible More menu must both be present")
if len(declared_tabs) != 8 or "settings" not in declared_tabs or "group" not in declared_tabs:
    fail("All eight destinations, including Settings and Group & safety, must remain available")
if "More sections, current section " not in workspace:
    fail("The More toggle must announce the currently selected secondary destination")
if "aria-current={activeTab === tab.id ? 'page' : undefined}" not in workspace:
    fail("More menu entries must expose the current destination to assistive technology")
if 'button[aria-controls="meshnet-more-menu"]' not in android_tests or "#meshnet-more-menu" not in android_tests:
    fail("Android Back instrumentation must open More and select Settings through the redesigned navigation")
if 'button[aria-label^="Settings."]' in android_tests or 'getAttribute(\'aria-pressed\')' in android_tests:
    fail("Android Back instrumentation must not depend on the removed eight-tab aria-pressed navigation")
if "getAttribute('aria-current')" not in android_tests or "includes('Settings')" not in android_tests:
    fail("Android Back instrumentation must verify the accessible current-section announcement")

for secondary in ("Group & safety", "Wallet", "Settings", "Activity"):
    if f"label: '{secondary}'" not in workspace:
        fail(f"The More menu is missing the {secondary} destination")
for primary in ("Home", "Messages", "Network", "Files"):
    if f"label: '{primary}'" not in workspace:
        fail(f"Primary navigation is missing the {primary} destination")
if "onSystemBackPressed?: () => boolean;" not in workspace or "onSystemBackPressed: () => {" not in workspace:
    fail("The React workspace must expose a typed system-Back callback for secondary navigation")
if "moreMenuOpenRef.current" not in workspace or "setMoreMenuOpen(false)" not in workspace:
    fail("Android system Back must dismiss the open More menu before navigating away")
if "activeTabRef.current !== 'home'" not in workspace:
    fail("System Back must return secondary destinations to the Home tab")
if "onClick={() => setActiveTab(" in workspace:
    fail("All in-app destination changes must use navigateToTab to keep Back state and focus restoration synchronized")
if "const moreMenuButtonRef = useRef<HTMLButtonElement | null>(null);" not in workspace:
    fail("The More navigation control must have a focus-return target")
if "const nextOpen = !moreMenuOpenRef.current;" not in workspace or "moreMenuOpenRef.current = nextOpen;" not in workspace:
    fail("The More toggle must synchronously update its ref before Android system-Back can arrive")
if "const returnFocusToMoreRef = useRef(false);" not in workspace or "returnFocusToMoreRef.current = ['group', 'wallet', 'settings', 'activity'].includes(tab);" not in workspace:
    fail("Secondary navigation must request focus restoration to the More toggle")
if "if (!returnFocusToMoreRef.current) return;" not in workspace or "moreMenuButtonRef.current?.focus();" not in workspace:
    fail("Secondary navigation must restore focus after the new section is rendered")
if "if (event.key !== 'Escape') return;" not in workspace or "moreMenuButtonRef.current?.focus();" not in workspace:
    fail("Escape must close the More menu and return keyboard focus to its toggle")
back_handler_start = workspace.index("onSystemBackPressed: () => {")
back_handler_end = workspace.index("\n      },", back_handler_start)
if "moreMenuButtonRef.current?.focus();" not in workspace[back_handler_start:back_handler_end]:
    fail("Android system Back must return keyboard focus when it dismisses the More menu")
if 'document.activeElement===b' not in android_tests or "Android Back must dismiss More and return focus to its toggle" not in android_tests:
    fail("Android instrumentation must verify focus restoration when Back dismisses More")
if "&&document.activeElement===b" not in android_tests:
    fail("Android instrumentation must verify focus remains on More after selecting a secondary destination")
if "override fun onBackPressed()" not in activity or "window.MeshNetUI.onSystemBackPressed()" not in activity:
    fail("The Android Activity must delegate system Back to the bundled dashboard before finishing")
if "SYSTEM_BACK_FALLBACK_DELAY_MS = 750L" not in activity or "handler.removeCallbacks(timeout)" not in activity:
    fail("A stalled WebView must not trap Android system Back indefinitely")
for section_id in ("home", "settings", "network", "messages", "group", "library", "wallet", "activity"):
    if section_id not in nav_ids or section_id not in rendered_panels:
        fail(f"The {section_id} destination must remain discoverable and retain its rendered panel")
if workspace.count("runtime.e2eeInbox.map") != 1 or workspace.find("Received encrypted messages") < workspace.find("Queue encrypted message") or workspace.find("Received encrypted messages") > workspace.find("Destination-aware routing"):
    fail("The decrypted inbox must be displayed in the Messages section, next to the composer")
for optional_panel in (
    "Advanced: configure end-to-end encrypted group messaging",
    "Advanced: local signed governance journal",
    "Advanced: escrow, settlement and delivery verification",
):
    if optional_panel not in workspace:
        fail(f"Optional group security tools must stay discoverable but collapsed by default: {optional_panel}")

print(
    f"PASS: {len(typed_methods)}/{len(android_methods)} Android bridge methods are exposed "
    f"and called by the UI; {len(declared_tabs)} navigation sections have rendered panels."
)
print("PASS: dashboard text floor (12 px), muted-text contrast tokens and 48 px control targets")
