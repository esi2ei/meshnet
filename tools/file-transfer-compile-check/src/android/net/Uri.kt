package android.net
import java.io.File
class Uri private constructor(private val raw: String, val scheme: String?, val lastPathSegment: String?) {
    override fun toString(): String = raw
    companion object {
        fun fromFile(file: File): Uri = Uri(file.toURI().toString(), "file", file.name)
    }
}
