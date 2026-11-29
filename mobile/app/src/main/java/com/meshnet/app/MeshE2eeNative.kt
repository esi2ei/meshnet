package com.meshnet.app

import androidx.annotation.Keep
import org.json.JSONObject

/** JNI adapter for the audited vodozemac implementation. Never log pickles or session keys. */
@Keep
internal object MeshE2eeNative {
    init {
        System.loadLibrary("meshnet_e2ee")
    }

    @Keep
    external fun dispatch(requestJson: String): String

    fun call(operation: String, payload: JSONObject = JSONObject()): JSONObject {
        require(operation.matches(Regex("[a-z_]{3,40}")))
        val request = JSONObject(payload.toString()).put("op", operation)
        val response = JSONObject(dispatch(request.toString()))
        if (response.optBoolean("ok") != true) {
            throw IllegalStateException(response.optString("error", "Native E2EE operation failed"))
        }
        return response.getJSONObject("result")
    }
}
