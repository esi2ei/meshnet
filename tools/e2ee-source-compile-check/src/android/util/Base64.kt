package android.util
object Base64 {
    const val URL_SAFE=8; const val NO_WRAP=2; const val NO_PADDING=1
    fun encodeToString(data: ByteArray, flags: Int): String = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(data)
    fun decode(value: String, flags: Int): ByteArray = java.util.Base64.getUrlDecoder().decode(value)
}
