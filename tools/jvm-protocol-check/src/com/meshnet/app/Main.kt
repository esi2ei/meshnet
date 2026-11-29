package com.meshnet.app
import android.util.Base64
fun main() {
  val identity=MeshDeviceIdentity.generateEphemeral()
  val keys=listOf(1 to ByteArray(32){it.toByte()}, 2 to ByteArray(32){(it+32).toByte()})
  val json=MeshPreKeyProtocol.oneTimePreKeys(identity,keys)
  check(json.length()==2)
  for (i in keys.indices) {
    val item=json.getJSONObject(i)
    val keyId=item.getInt("keyId")
    val raw=Base64.decode(item.getString("publicKey"), Base64.URL_SAFE)
    val payload=MeshPreKeyProtocol.oneTimePreKeyPayload(identity.nodeId,keyId,raw)
    check(MeshDeviceIdentity.verifyDetached(identity.publicKey,identity.nodeId,MeshPreKeyProtocol.ONE_TIME_SIGNATURE_DOMAIN,payload,item.getString("signature")))
    check(raw.contentEquals(keys[i].second))
  }
  val tampered=MeshPreKeyProtocol.oneTimePreKeyPayload(identity.nodeId,99,keys[0].second)
  val firstSignature=json.getJSONObject(0).getString("signature")
  check(!MeshDeviceIdentity.verifyDetached(identity.publicKey,identity.nodeId,MeshPreKeyProtocol.ONE_TIME_SIGNATURE_DOMAIN,tampered,firstSignature))
  val firstPayload=MeshPreKeyProtocol.oneTimePreKeyPayload(identity.nodeId,1,keys[0].second)
  check(!MeshDeviceIdentity.verifyDetached(identity.publicKey,identity.nodeId,"meshnet.other-domain.v1",firstPayload,firstSignature))
  check(!MeshDeviceIdentity.verifyDetached(identity.publicKey,"wrong-device-id-xxxxxxxx",MeshPreKeyProtocol.ONE_TIME_SIGNATURE_DOMAIN,firstPayload,firstSignature))
  check(MeshDeviceIdentity.verifyPublicKeyBinding(identity.publicKey,identity.nodeId))
  check(!MeshDeviceIdentity.verifyPublicKeyBinding(identity.publicKey,"wrong-device-id-xxxxxxxx"))
  check(runCatching { MeshPreKeyProtocol.oneTimePreKeys(identity,listOf(7 to ByteArray(32),7 to ByteArray(32))) }.isFailure)
  check(runCatching { MeshPreKeyProtocol.oneTimePreKeyPayload(identity.nodeId,8,ByteArray(31)) }.isFailure)
  println("PASS: actual MeshDeviceIdentity + MeshPreKeyProtocol sign and verify OTK with JCA P-256")
  println("PASS: domain separation, device fingerprint binding, tamper rejection, duplicate-ID rejection and 32-byte key validation")
}
