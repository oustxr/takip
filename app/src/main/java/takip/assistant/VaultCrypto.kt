// SPDX-License-Identifier: AGPL-3.0-or-later
package takip.assistant

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal object VaultCrypto {
    const val ROUNDS = 600_000
    const val LEGACY_ROUNDS = 10_000
    private val random = SecureRandom()

    fun randomBytes(size: Int) = ByteArray(size).also { random.nextBytes(it) }
    fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    fun decode(text: String): ByteArray = Base64.getDecoder().decode(text)
    fun aes(bytes: ByteArray): SecretKeySpec {
        require(bytes.size == 32)
        return SecretKeySpec(bytes, "AES")
    }

    fun derive(password: String, salt: ByteArray, rounds: Int = ROUNDS): SecretKeySpec {
        require(salt.size == 16 && (rounds == ROUNDS || rounds == LEGACY_ROUNDS))
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, rounds, 256)
        chars.fill('\u0000')
        return try {
            val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try { aes(raw) } finally { raw.fill(0) }
        } finally {
            spec.clearPassword()
        }
    }

    // Android Keystore generates the IV itself. Never reuse an IV or supply one on encryption.
    fun seal(key: SecretKey, data: ByteArray, purpose: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(purpose.toByteArray())
        check(cipher.iv.size == 12)
        return encode(cipher.iv) + "." + encode(cipher.doFinal(data))
    }

    fun open(key: SecretKey, sealed: String, purpose: String): ByteArray {
        val parts = sealed.split('.', limit = 2)
        require(parts.size == 2)
        val iv = decode(parts[0])
        require(iv.size == 12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        if (purpose.isNotEmpty()) cipher.updateAAD(purpose.toByteArray())
        return cipher.doFinal(decode(parts[1]))
    }
}
