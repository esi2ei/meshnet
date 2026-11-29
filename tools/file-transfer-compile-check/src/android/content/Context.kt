package android.content
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import android.database.Cursor
open class Context {
    open val filesDir: File = File(System.getProperty("java.io.tmpdir"), "meshnet-shim-files")
    open val cacheDir: File = File(System.getProperty("java.io.tmpdir"), "meshnet-shim-cache")
    open val contentResolver: ContentResolver = ContentResolver()
}
open class ContentResolver {
    open fun openInputStream(uri: Uri): InputStream? = null
    open fun openOutputStream(uri: Uri, mode: String): OutputStream? = null
    open fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? = null
}
