package org.json
class JSONObject {
    constructor()
    constructor(value: String)
    fun put(key: String, value: Any?): JSONObject = this
    fun optString(key: String): String = ""
    fun optString(key: String, fallback: String): String = fallback
    fun optInt(key: String, fallback: Int = 0): Int = fallback
    fun optLong(key: String, fallback: Long = 0L): Long = fallback
    override fun toString(): String = "{}"
}
