package org.json
class JSONObject {
  private val map=linkedMapOf<String,Any?>()
  fun put(k:String,v:Any?): JSONObject { map[k]=v; return this }
  operator fun get(k:String): Any? = map[k]
  fun getInt(k:String)=map[k] as Int
  fun getString(k:String)=map[k] as String
  override fun toString()=map.toString()
}
class JSONArray {
  private val list=mutableListOf<Any?>()
  fun put(v:Any?): JSONArray { list.add(v); return this }
  fun length()=list.size
  fun getJSONObject(i:Int)=list[i] as JSONObject
}
