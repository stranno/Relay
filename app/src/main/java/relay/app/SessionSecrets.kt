package relay.app

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import relay.core.SessionEnvelope
import relay.core.SessionKeyPolicy
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Wrap TDLib's existing random database key, not the database itself. No plaintext fallback. */
internal object SessionSecrets {
    private const val ALIAS = "relay.session.wrap.v1"
    private const val DB = "dbKeyProtectedV1"
    private const val API = "apiHashProtectedV1"
    private const val DB_PURPOSE = "relay/tdlib-database/v1"
    private const val API_PURPOSE = "relay/application-api-hash/v1"
    private fun prefs(c: Context) = c.getSharedPreferences("session",Context.MODE_PRIVATE)
    data class Credentials(val id: Int,val hash: String)
    class Unavailable : Exception("Session protection unavailable. No data has been erased.")

    private var persistenceFailed = false
    private inline fun <T> guarded(work: () -> T): T = try {
        check(!persistenceFailed)
        work()
    } catch (_: Exception) { throw Unavailable() }
    private fun persist(edit: SharedPreferences.Editor) {
        // A failed commit may already have changed the in-memory preferences. Do not
        // open a database using that state until the next process reads durable data.
        try { check(edit.commit()) } catch (e: Exception) { persistenceFailed = true; throw e }
    }
    private fun wrappingKey(p: SharedPreferences): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (store.containsAlias(ALIAS)) return store.getKey(ALIAS,null) as? SecretKey ?: error("Invalid key")
        check(SessionKeyPolicy.mayCreateWrappingKey(p.contains(DB) || p.contains(API)))
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).setUserAuthenticationRequired(false).build())
        }.generateKey()
    }
    private fun open(p: SharedPreferences, field: String, purpose: String): ByteArray {
        val envelope = Base64.decode(checkNotNull(p.getString(field,null)),Base64.NO_WRAP)
        return SessionEnvelope.open(wrappingKey(p),envelope,purpose)
    }
    private fun seal(p: SharedPreferences, value: ByteArray, purpose: String): String {
        val key = wrappingKey(p)
        val envelope = SessionEnvelope.seal(key,value,purpose)
        val roundTrip = SessionEnvelope.open(key,envelope,purpose)
        try { check(roundTrip.contentEquals(value)) } finally { roundTrip.fill(0) }
        return Base64.encodeToString(envelope,Base64.NO_WRAP)
    }
    private fun validHash(hash: String) = hash.matches(Regex("[0-9a-fA-F]{32}"))

    @Synchronized fun databaseKey(c: Context): ByteArray = guarded {
        val p = prefs(c)
        val dir = File(c.filesDir,"tdlib")
        val hasDatabase = dir.exists() && dir.list()?.isNotEmpty() != false
        when (SessionKeyPolicy.databaseAction(p.contains(DB),p.contains("dbKey"),hasDatabase)) {
            SessionKeyPolicy.Action.UNWRAP -> {
                val key = open(p,DB,DB_PURPOSE)
                try {
                    check(key.size == 32)
                    // A legacy field should not coexist after a successful atomic migration.
                    // If present, verify it matches before removing it.
                    if (p.contains("dbKey")) {
                        val old = Base64.decode(checkNotNull(p.getString("dbKey",null)),Base64.NO_WRAP)
                        try { check(old.contentEquals(key)) } finally { old.fill(0) }
                        persist(p.edit().remove("dbKey"))
                    }
                    key
                } catch (e: Exception) { key.fill(0); throw e }
            }
            SessionKeyPolicy.Action.MIGRATE, SessionKeyPolicy.Action.GENERATE -> {
                val key = if(p.contains("dbKey")) Base64.decode(checkNotNull(p.getString("dbKey",null)),Base64.NO_WRAP)
                    else ByteArray(32).also { SecureRandom().nextBytes(it) }
                try {
                    check(key.size == 32)
                    val wrapped = seal(p,key,DB_PURPOSE)
                    // SharedPreferences commit atomically replaces the old field only after round-trip verification.
                    persist(p.edit().putString(DB,wrapped).remove("dbKey"))
                    key
                } catch (e: Exception) { key.fill(0); throw e }
            }
            SessionKeyPolicy.Action.RECOVERY_REQUIRED -> error("Missing database key")
        }
    }
    @Synchronized fun credentials(c: Context): Credentials? = guarded {
        val p = prefs(c)
        val id = p.getInt("apiId",0)
        if (p.contains(API)) {
            val bytes = open(p,API,API_PURPOSE)
            val hash = try { bytes.toString(Charsets.UTF_8) } finally { bytes.fill(0) }
            check(id > 0 && validHash(hash))
            if (p.contains("apiHash")) {
                check(p.getString("apiHash",null) == hash)
                persist(p.edit().remove("apiHash"))
            }
            Credentials(id,hash)
        } else if (p.contains("apiHash")) {
            val hash = checkNotNull(p.getString("apiHash",null))
            check(id > 0 && validHash(hash))
            saveCredentials(c,id,hash)
            Credentials(id,hash)
        } else {
            check(id == 0)
            null
        }
    }
    @Synchronized fun saveCredentials(c: Context,id: Int,hash: String) = guarded {
        require(id > 0 && validHash(hash))
        val p = prefs(c)
        val bytes = hash.toByteArray(Charsets.UTF_8)
        val wrapped = try { seal(p,bytes,API_PURPOSE) } finally { bytes.fill(0) }
        persist(p.edit().putInt("apiId",id).putString(API,wrapped).remove("apiHash"))
    }

    @Synchronized fun saveRemote(c: Context, pin: String, token: String) {
        val p = prefs(c)
        val field = "remote/$pin"
        val bytes = token.toByteArray(Charsets.US_ASCII)
        try { check(p.edit().putString(field,seal(p,bytes,field)).commit()) }
        finally { bytes.fill(0) }
    }
    @Synchronized fun remoteToken(c: Context, pin: String): String {
        val field = "remote/$pin"
        val bytes = open(prefs(c),field,field)
        return try { bytes.toString(Charsets.US_ASCII) } finally { bytes.fill(0) }
    }
    @Synchronized fun forgetRemote(c: Context, pin: String) {
        prefs(c).edit().remove("remote/$pin").apply()
    }
}
