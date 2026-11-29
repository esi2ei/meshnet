#!/usr/bin/env python3
"""Source-level guard for recipient-specific AEAD private-file transfer and Olm key delivery."""
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]

def read(path):
    p = ROOT / path
    if not p.is_file():
        raise SystemExit(f"FAIL: missing {path}")
    return p.read_text(encoding="utf-8")

def need(text, fragment, label):
    if fragment not in text:
        raise SystemExit(f"FAIL: {label}; missing {fragment!r}")
    print(f"PASS: {label}")

source = read("roadmap-scaffold/FEATURES/ISSUE-22-DistributedStorage/PrivateContentEncryption.kt")
tests = read("roadmap-scaffold/FEATURES/ISSUE-22-DistributedStorage/tests/PrivateContentEncryptionTest.kt")
service = read("mobile/app/src/main/java/com/meshnet/app/MeshForegroundService.kt")
transfer = read("mobile/app/src/main/java/com/meshnet/app/MeshFileTransfer.kt")
transfer_tests = read("mobile/app/src/androidTest/java/com/meshnet/app/MeshFileTransferTest.kt")
protector = read("mobile/app/src/main/java/com/meshnet/app/MeshE2eePrivateContentKeyProtector.kt")
coordinator = read("mobile/app/src/main/java/com/meshnet/app/MeshE2eeCoordinator.kt")
need(source, 'Cipher.getInstance("AES/GCM/NoPadding")', "private content uses authenticated AES-GCM")
need(source, "ByteArray(CONTENT_KEY_BYTES)", "each recipient receives an independent random content key")
need(source, "keyProtector.wrapContentKey", "content keys are protected through recipient-specific E2EE adapter")
need(source, "keyProtector.unwrapContentKey", "decryption requires recipient-specific key unwrapping")
need(source, "recipientKeyFingerprint", "envelope is bound to the exact recipient key fingerprint")
need(source, "updateAAD(context)", "group, file, owner and recipient metadata are authenticated as AAD")
need(source, "PrivateContentEnvelopeCodec", "bounded versioned envelope codec is present")
need(source, "require(input.available() == 0)", "envelope decoder rejects trailing data")
need(source, "RoadmapPrimitives.isSha256(file)", "codec accepts only immutable SHA-256 file IDs")
need(source, "contentKey.fill(0)", "content key buffers are cleared after use")
need(tests, "encryptsSeparateRecipientEnvelopesAndRoundTripsOnlyForTheBoundRecipient", "recipient isolation and round-trip regression test exists")
need(tests, "authenticatedMetadataAndCiphertextTamperingAreRejected", "metadata and ciphertext tamper regression test exists")
need(tests, "envelopeCodecRoundTripsAndRejectsTrailingOrMalformedBytes", "codec bounds and malformed input regression test exists")
need(protector, "coordinator.sendToDevice", "recipient content key is delivered through authenticated Olm direct transport")
need(protector, "coordinator.privateContentKey", "recipient content key is recovered from the encrypted E2EE vault")
need(coordinator, 'MESH_E2EE_PRIVATE_CONTENT_KEY_TTL_MS = 90L * 24L', "key validity matches the 90-day maximum file-grant lifetime")
need(coordinator, "state.writeBatch(updates, removals)", "expired E2EE content-key records are pruned atomically with the event cursor")
need(service, "encryptPrivateContentForRecipients", "service exposes recipient-scoped content encryption")
need(service, "decryptPrivateContentEnvelope", "service exposes authorization-gated envelope decryption")
need(service, "sendEncryptedPrivateOfflineContent", "private catalogue requests use encrypted file sending")
need(service, "fileTransfer?.sendPrivateTo(recipientNodeId, item.id", "service dispatches only the recipient-specific encrypted envelope")
need(service, "authorizeIncomingPrivateTransfer", "incoming private transfer is checked against current owner grants")
need(service, "decryptIncomingPrivateEnvelope", "incoming envelope is bound to its owner and local recipient")
need(service, "authorizePrivateIncoming = ::authorizeIncomingPrivateTransfer", "live file-transfer service receives private authorization callback")
need(service, "decryptPrivateEnvelope = ::decryptIncomingPrivateEnvelope", "live file-transfer service receives private decrypt callback")
need(transfer, '"~F2M|$id|$size|$count|$digest|$safeName|E2EE|$privateFileId"', "private transfer manifests identify the immutable content ID")
need(transfer, "fun sendPrivateTo(", "file-transfer sender has a recipient-only private transfer entry point")
need(transfer, "Private file send rejected: envelope owner, recipient or content ID does not match this transfer", "sender rejects a private envelope bound to another owner, recipient or content ID before dispatch")
need(transfer, "PrivateContentEnvelopeCodec.decode(envelopeBytes)", "receiver decodes and validates the private content envelope")
need(transfer, "envelope.ownerId != state.sourceNodeId", "receiver verifies envelope owner against authenticated transport origin")
need(transfer, "envelope.recipientId != localNodeId", "receiver rejects envelopes intended for another device")
need(transfer, "sha256Hex(plaintext) != state.privateFileId", "receiver verifies decrypted plaintext against immutable SHA-256 ID")
need(transfer, "waiting for its Olm content key", "receiver retains ciphertext and withholds terminal ACK until the key is available")
need(transfer, '"transferDigest"', "completion records preserve encrypted-transfer identity for crash recovery")
need(transfer, '"privateFileId"', "completion records preserve authorization identity for revalidation")
need(transfer_tests, "privateSenderRejectsEnvelopeForDifferentRecipientBeforeEmittingManifest", "Android regression test rejects a misbound recipient envelope before any manifest")
need(transfer_tests, "privateEnvelopeTransfersOnlyAfterGrantCheckAndDecryptsBeforeExposure", "Android regression test covers grant-gated decryption and plaintext exposure")
need(transfer_tests, "privateTransferWithholdsTerminalAckUntilRecipientOlmKeyArrives", "Android regression test covers late Olm key delivery and terminal ACK withholding")
print("NOTE: source and JVM shim compilation can verify syntax/contracts; Android instrumentation and device runtime are still user-run release checks.")
print("PASS: private content encryption and encrypted file-transfer source checks completed")
