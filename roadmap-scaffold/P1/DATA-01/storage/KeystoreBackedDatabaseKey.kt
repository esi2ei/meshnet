package com.meshnet.app.roadmap


import javax.crypto.SecretKey

/** Android integration must supply a non-exportable AndroidKeyStore key; null provider means deny writes. */
fun interface DatabaseKeyProvider { fun key(alias: String): SecretKey? }
class KeystoreBackedDatabaseKey(private val provider: DatabaseKeyProvider?) {
    fun requireKey(alias: String): SecretKey? = if (provider == null || !alias.matches(Regex("meshnet-[a-z0-9-]{1,48}"))) null else provider.key(alias)
}
