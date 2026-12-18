package relay.core

import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Version 1: a fresh 96-bit IV followed by AES-GCM ciphertext and a 128-bit tag. */
object SessionEnvelope {
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    fun seal(key: SecretKey, plaintext: ByteArray, purpose: String): ByteArray {
        require(plaintext.size in 1..256)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        // Let the provider generate a fresh random IV, including Android Keystore.
        cipher.init(Cipher.ENCRYPT_MODE,key)
        check(cipher.iv.size == IV_BYTES)
        cipher.updateAAD(purpose.toByteArray(Charsets.UTF_8))
        return cipher.iv + cipher.doFinal(plaintext)
    }
    fun open(key: SecretKey, envelope: ByteArray, purpose: String): ByteArray {
        require(envelope.size in (IV_BYTES + TAG_BITS/8 + 1)..(IV_BYTES + TAG_BITS/8 + 256))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(TAG_BITS,envelope,0,IV_BYTES))
        cipher.updateAAD(purpose.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(envelope,IV_BYTES,envelope.size-IV_BYTES)
    }
}

/** Never silently replace a missing key for an existing database or encrypted record. */
object SessionKeyPolicy {
    enum class Action { UNWRAP, MIGRATE, GENERATE, RECOVERY_REQUIRED }
    fun databaseAction(wrapped: Boolean, legacy: Boolean, databaseExists: Boolean): Action = when {
        wrapped -> Action.UNWRAP
        legacy -> Action.MIGRATE
        databaseExists -> Action.RECOVERY_REQUIRED
        else -> Action.GENERATE
    }
    fun mayCreateWrappingKey(hasWrappedRecords: Boolean) = !hasWrappedRecords
}
