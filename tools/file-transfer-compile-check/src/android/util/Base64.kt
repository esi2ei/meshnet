package android.util
object Base64 {
    const val DEFAULT = 0
    const val NO_PADDING = 1
    const val NO_WRAP = 2
    const val URL_SAFE = 8
    fun encodeToString(data: ByteArray, flags: Int): String =
        if ((flags and URL_SAFE) != 0) java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(data)
        else java.util.Base64.getEncoder().encodeToString(data)
    fun decode(value: String, flags: Int): ByteArray =
        if ((flags and URL_SAFE) != 0) java.util.Base64.getUrlDecoder().decode(value)
        else java.util.Base64.getDecoder().decode(value)
}
