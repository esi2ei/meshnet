#!/usr/bin/env python3
"""Source-level guardrails for the opt-in encrypted global mesh bridge."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

def source(path: str) -> str:
    file = ROOT / path
    if not file.is_file():
        raise SystemExit(f"FAIL: missing global bridge source file: {path}")
    return file.read_text(encoding="utf-8")

codec = source("mobile/app/src/main/java/com/meshnet/app/MeshGlobalBridge.kt")
queue = source("mobile/app/src/main/java/com/meshnet/app/MeshQueueStore.kt")
service = source("mobile/app/src/main/java/com/meshnet/app/MeshForegroundService.kt")
coordinator = source("mobile/app/src/main/java/com/meshnet/app/MeshE2eeCoordinator.kt")
router = source("mobile/app/src/main/java/com/meshnet/app/MeshRouter.kt")
activity = source("mobile/app/src/main/java/com/meshnet/app/MainActivity.kt")
inbox_gate = source("mobile/app/src/main/java/com/meshnet/app/MeshGlobalBridgeInboxGate.kt")
ui = source("src/components/PhoneWorkspace.tsx")

checks = {
    "versioned and size-bounded global envelope": all(token in codec for token in (
        "MESH_GLOBAL_BRIDGE_V1", "MAX_PAYLOAD_BYTES = 16 * 1024", "MAX_ENVELOPE_BYTES = 32 * 1024"
    )),
    "only durable radio message/ACK frames cross the bridge": all(token in codec for token in (
        "MeshFrame.KIND_MESSAGE", "MeshFrame.KIND_ACK", "Only durable message and receipt frames"
    )),
    "signed route payload origin bound to the E2EE publisher": all(token in codec for token in (
        "route.origin == publisherDeviceId", "route.origin == publisher", "AuthenticatedRouteAdvertisementCodec.decode"
    )),
    "persistent bounded bridge queue and replay cache": all(token in queue for token in (
        "global_bridge_outbox", "global_bridge_seen", "MAX_GLOBAL_BRIDGE_ROWS = 256",
        "MAX_GLOBAL_BRIDGE_SEEN = 8192", "MAX_GLOBAL_BRIDGE_BYTES = 2L * 1024L * 1024L"
    )),
    "database schema migration for global bridge": "null, 14" in queue and "if (oldVersion < 14) createGlobalBridgeTables(db)" in queue,
    "explicit per-device opt-in and E2EE prerequisite": all(token in service for token in (
        "fun setGlobalBridgeEnabled", "!e2eeEnabled(groupId)", "globalBridgeEnabledKey"
    )),
    "global frames use only Olm direct or Megolm group sends": all(token in service for token in (
        "coordinator.sendToDevice(client, groupId, message.targetDeviceId, message.payload)",
        "coordinator.sendGroupMessage(client, groupId, message.payload)"
    )),
    "incoming bridge frames are bound to sender and group before routing": all(token in service for token in (
        "MeshGlobalBridgeCodec.decode(raw, groupId, sender)", "activeRouter.receive(envelope.payload, \"GLOBAL/$sender\")",
        "acceptAuthenticatedRouteAdvertisement(sender, routePayload, \"GLOBAL/$sender\")"
    )),
    "global virtual next hop is implemented": 'if (transportName == "GLOBAL")' in service and '"GLOBAL/remote_bridge"' in source("mobile/app/src/androidTest/java/com/meshnet/app/MeshRouteRegistryTest.kt"),
    "global relay delivery dispatches before durable replay marker and ACK": all(token in inbox_gate for token in (
        "dispatch()", "markSeen()", "if (!persisted) return Result.RETRY_LATER", "acknowledge()"
    )) and "MeshGlobalBridgeInboxGate.consume(" in service and
        service.index("dispatch = { activeRouter.receive(envelope.payload", service.index("private fun processGlobalBridgeInbox")) <
        service.index("markSeen = {", service.index("private fun processGlobalBridgeInbox")),
    "global inbox retries when durable replay marker write fails": "GlobalBridgeInboxGate.Result.RETRY_LATER" in service and "return Result.RETRY_LATER" in inbox_gate,
    "non-opted-in group members consume bridge envelopes without local relay": all(token in service for token in (
        "val bridgeEnabled = globalBridgeEnabled(groupId)", "if (!bridgeEnabled || router == null)",
        "coordinator.acknowledgeInboxEvent(groupId, sequence)"
    )),
    "expired signed route leases are rejected at decode time": "route.expiresAt > now" in codec,
    "router rejects malformed mesh frames before forwarding": "fun receive(bytes: ByteArray, viaPeer: String? = null): Boolean" in router,
    "native status and opt-in are wired to app UI": all(token in activity for token in ("globalBridgeStatus", "setGlobalBridgeEnabled")) and all(token in ui for token in ("globalBridgeStatus", "setGlobalBridgeEnabled", "Global mesh bridge", "globalBridgeStatus.optedIn")),
    "paused bridge opt-in can be explicitly disabled after E2EE is switched off": "runtime.globalBridgeStatus.optedIn ? false" in ui and "'PAUSED'" in ui,
    "global bridge coordinator still relies on Olm and Megolm": "MEGOLM_TRANSPORT" in coordinator and "OLM_TRANSPORT" in coordinator,
}

failed = [name for name, passed in checks.items() if not passed]
for name, passed in checks.items():
    print(f"{'PASS' if passed else 'FAIL'}: {name}")
if failed:
    raise SystemExit(f"{len(failed)} global bridge integration checks failed")
print(f"PASS: {len(checks)} global bridge source integration checks")
