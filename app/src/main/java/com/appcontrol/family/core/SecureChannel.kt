package com.appcontrol.family.core

import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Protects the traffic between the parent and child devices on the home network. Both sides derive
 * the same key from the pairing code. Every request uses a one-time nonce issued by the child device,
 * so a captured request cannot be sent again.
 */
class SecureChannel(private val key: ByteArray) {
    init { require(key.size == 32) }

    fun seal(plain: ByteArray, context: String): ByteArray {
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(context.toByteArray())
        return iv + cipher.doFinal(plain)
    }

    /** Throws [GeneralSecurityException] when the key or context is wrong or the data was changed. */
    fun open(sealed: ByteArray, context: String): ByteArray {
        if (sealed.size < 28) throw GeneralSecurityException("Too short")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, sealed, 0, 12))
        cipher.updateAAD(context.toByteArray())
        return cipher.doFinal(sealed, 12, sealed.size - 12)
    }

    companion object {
        private val random = SecureRandom()

        // No 0/O or 1/I/L, so a code read off a TV screen is hard to get wrong.
        private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
        const val CODE_LENGTH = 12

        fun newCode(): String = String(CharArray(CODE_LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] })

        fun formatCode(code: String): String = code.chunked(4).joinToString("-")

        fun cleanCode(input: String): String = input.uppercase().filter { it in ALPHABET }

        /**
         * The code carries about 60 random bits, so a modest number of rounds is plenty, and a slow TV
         * still finishes quickly.
         */
        fun deriveKey(code: String, deviceId: String): ByteArray {
            val spec = PBEKeySpec(code.toCharArray(), "appcontrol:$deviceId".toByteArray(), 20_000, 256)
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        }

        fun randomHex(bytes: Int): String =
            ByteArray(bytes).also(random::nextBytes).joinToString("") { "%02x".format(it) }

        fun toBase64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)
        fun fromBase64(s: String): ByteArray = Base64.getDecoder().decode(s)
    }
}

/** One-time numbers handed out by the child device. Each works once, for a minute. */
class NonceBook(private val clock: () -> Long = System::nanoTime) {
    private val issued = LinkedHashMap<String, Long>()

    @Synchronized fun issue(): String {
        val nonce = SecureChannel.randomHex(16)
        issued[nonce] = clock()
        while (issued.size > 256) issued.remove(issued.keys.first())
        return nonce
    }

    @Synchronized fun redeem(nonce: String): Boolean {
        val time = issued.remove(nonce) ?: return false
        return clock() - time < 60_000_000_000L
    }
}
