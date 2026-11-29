package org.json
class JSONObject {
    constructor()
    constructor(value: String)
    fun put(key: String, value: Any?): JSONObject = this
    fun getString(key: String): String = ""
    fun getInt(key: String): Int = 0
    fun getLong(key: String): Long = 0L
    fun optString(key: String): String = ""
    fun optString(key: String, fallback: String?): String = fallback ?: ""
    fun optInt(key: String, fallback: Int = 0): Int = fallback
    fun optLong(key: String, fallback: Long = 0L): Long = fallback
    fun optBoolean(key: String, fallback: Boolean = false): Boolean = fallback
    fun getJSONArray(key: String): JSONArray = JSONArray()
    fun getJSONObject(key: String): JSONObject = JSONObject()
    fun optJSONObject(key: String): JSONObject? = null
    fun isNull(key: String): Boolean = true
    fun remove(key: String): Any? = null
    override fun toString(): String = "{}"
    companion object { val NULL: Any = Any() }
}
class JSONArray {
    constructor()
    constructor(collection: Collection<*>)
    constructor(value: String)
    fun length(): Int = 0
    fun getJSONObject(index: Int): JSONObject = JSONObject()
    fun optJSONObject(index: Int): JSONObject? = null
    fun optString(index: Int): String = ""
    fun getString(index: Int): String = ""
    fun put(value: Any?): JSONArray = this
}
