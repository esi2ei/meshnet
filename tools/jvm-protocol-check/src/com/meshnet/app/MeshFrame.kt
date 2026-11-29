package com.meshnet.app
data class MeshFrame(
 val kind:String="MESSAGE", val id:String="id", val origin:String="origin", val destination:String?=null,
 val createdAt:Long=0, val ackFor:String?=null, val deviceKey:String?=null, val payloadHash:String?=null, val signature:String?=null
)
