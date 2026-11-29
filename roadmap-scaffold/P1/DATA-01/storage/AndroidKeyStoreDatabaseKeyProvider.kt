package com.meshnet.app.roadmap

import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Runtime AndroidKeyStore adapter using reflection so the policy module remains JVM-compilable. */
class AndroidKeyStoreDatabaseKeyProvider : DatabaseKeyProvider {
    override fun key(alias: String): SecretKey? = runCatching {
        require(alias.matches(Regex("meshnet-[a-z0-9-]{1,48}")))
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey) ?: run {
            val builderType = Class.forName("android.security.keystore.KeyGenParameterSpec\$Builder")
            val builder = builderType.getConstructor(String::class.java, Int::class.javaPrimitiveType).newInstance(alias, PURPOSE_ENCRYPT or PURPOSE_DECRYPT)
            builderType.getMethod("setKeySize", Int::class.javaPrimitiveType).invoke(builder, 256)
            builderType.getMethod("setBlockModes", Array<String>::class.java).invoke(builder, arrayOf("GCM"))
            builderType.getMethod("setEncryptionPaddings", Array<String>::class.java).invoke(builder, arrayOf("NoPadding"))
            builderType.getMethod("setRandomizedEncryptionRequired", Boolean::class.javaPrimitiveType).invoke(builder, true)
            val spec = builderType.getMethod("build").invoke(builder) as java.security.spec.AlgorithmParameterSpec
            KeyGenerator.getInstance("AES", "AndroidKeyStore").apply { init(spec) }.generateKey()
        }
    }.getOrNull()

    companion object { private const val PURPOSE_ENCRYPT = 1; private const val PURPOSE_DECRYPT = 2 }
}
