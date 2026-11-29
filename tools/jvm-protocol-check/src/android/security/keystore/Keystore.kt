package android.security.keystore
import java.security.spec.AlgorithmParameterSpec
class KeyGenParameterSpec : AlgorithmParameterSpec {
  class Builder(alias:String,purposes:Int) {
    fun setAlgorithmParameterSpec(value:AlgorithmParameterSpec)=this
    fun setKeySize(value:Int)=this
    fun setDigests(vararg values:String)=this
    fun build()=KeyGenParameterSpec()
  }
}
object KeyProperties { const val PURPOSE_SIGN=4; const val DIGEST_SHA256="SHA-256" }
