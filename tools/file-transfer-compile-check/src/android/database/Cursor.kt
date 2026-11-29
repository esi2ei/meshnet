package android.database
interface Cursor : java.io.Closeable {
    fun moveToFirst(): Boolean
    fun getString(index: Int): String?
    override fun close() {}
}
