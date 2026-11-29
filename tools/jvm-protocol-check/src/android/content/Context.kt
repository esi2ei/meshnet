package android.content
import java.io.File
open class Context {
  val applicationContext: Context get() = this
  fun getSharedPreferences(name:String, mode:Int): SharedPreferences = throw UnsupportedOperationException()
  fun getDatabasePath(name:String): File = File(name)
  companion object { const val MODE_PRIVATE=0 }
}
interface SharedPreferences {
  fun getBoolean(key:String, defaultValue:Boolean):Boolean
  fun getString(key:String, defaultValue:String?):String?
  fun edit():Editor
  interface Editor { fun putBoolean(key:String,value:Boolean):Editor; fun putString(key:String,value:String?):Editor; fun commit():Boolean }
}
