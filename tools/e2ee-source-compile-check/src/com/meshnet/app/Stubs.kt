package com.meshnet.app
import android.content.Context
import org.json.JSONObject
internal class MeshDeviceIdentity(val nodeId: String="0123456789abcdefghij", val publicKey: String="") {
    fun signDetached(domain:String,payload:ByteArray):String=""
    fun signDetachedBytes(domain:String,payload:ByteArray):ByteArray=byteArrayOf(1)
    companion object {
        fun verifyPublicKeyBinding(publicKey:String, expectedNodeId:String):Boolean=true
        fun verifyDetached(publicKey:String, expectedNodeId:String, domain:String, payload:ByteArray, signature:String):Boolean=true
        fun verifyDetachedBytes(publicKey:String, expectedNodeId:String, domain:String, payload:ByteArray, signature:ByteArray):Boolean=true
    }
}
internal class MeshE2eeStateStore(context: Context) {
    fun read(recordId:String):String?=null
    fun write(recordId:String,value:String){}
    fun delete(recordId:String){}
    fun writeBatch(values:Map<String,String>, removals:Set<String> = emptySet()){}
    fun clearAll(){}
    fun assertActive(){}
    fun activateAfterExplicitOptIn(){}
}
internal object MeshE2eeNative { fun call(op:String, request:JSONObject = JSONObject()):JSONObject = JSONObject() }
