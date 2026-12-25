package org.der.android.core.auth

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * PBKDF2-SHA256 PIN hasher. The PIN is never stored in plaintext --
 * only the derived hash + per-device salt. Hashes are compared in
 * constant time to defeat timing probes.
 *
 * Wire format of a stored hash: `"$iter$saltB64$hashB64"` where
 * `iter` is the PBKDF2 iteration count. Keeping the count in the
 * payload lets us bump it in a later release without invalidating
 * existing PINs -- the next successful verify re-hashes with the
 * current default.
 *
 * Iteration count follows OWASP's 2023 PBKDF2-SHA256 guidance.
 */
internal object PinHasher {

    private const val DEFAULT_ITERATIONS = 310_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_LENGTH_BYTES = 16
    private const val ALGORITHM = "PBKDF2WithHmacSHA256"

    /** Produce a storable hash of [pin]. Result is safe to persist. */
    fun hash(pin: String, iterations: Int = DEFAULT_ITERATIONS): String {
        val salt = ByteArray(SALT_LENGTH_BYTES).also { SecureRandom().nextBytes(it) }
        val digest = derive(pin, salt, iterations)
        return format(iterations, salt, digest)
    }

    /** Constant-time comparison of a user-supplied [pin] against a
     *  previously stored hash. Returns false on malformed input
     *  rather than throwing so UI code can treat every failure
     *  mode as "wrong PIN". */
    fun verify(pin: String, stored: String): Boolean {
        val parts = stored.split('$')
        if (parts.size != 3) return false
        val iter = parts[0].toIntOrNull() ?: return false
        val salt = runCatching { Base64.decode(parts[1], Base64.NO_WRAP) }
            .getOrElse { return false }
        val expected = runCatching { Base64.decode(parts[2], Base64.NO_WRAP) }
            .getOrElse { return false }
        val actual = derive(pin, salt, iter)
        return constantTimeEquals(expected, actual)
    }

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_LENGTH_BITS)
        return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
    }

    private fun format(iterations: Int, salt: ByteArray, digest: ByteArray): String {
        val saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP)
        val digestB64 = Base64.encodeToString(digest, Base64.NO_WRAP)
        return "$iterations\$$saltB64\$$digestB64"
    }

    private fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].toInt() xor b[i].toInt())
        }
        return diff == 0
    }
}
