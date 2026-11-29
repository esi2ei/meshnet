package com.meshnet.app;

public class MeshDeviceIdentity {
    public String getNodeId() { return "stub_node"; }
    public String getPublicKey() { return "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"; }
    public byte[] signDetachedBytes(String domain, byte[] canonicalPayload) { return new byte[70]; }
    public static boolean verifyDetachedBytes(String publicKey, String senderId, String domain, byte[] canonicalPayload, byte[] signature) { return true; }
}
