package com.appcontrol.family.router

import java.math.BigInteger
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** An RSA public key as the router sends it: modulus and exponent in hex. */
class RouterKey(modulusHex: String, exponentHex: String) {
    private val key = KeyFactory.getInstance("RSA").generatePublic(
        RSAPublicKeySpec(BigInteger(modulusHex, 16), BigInteger(exponentHex, 16)),
    ) as RSAPublicKey
    val bytes: Int = (key.modulus.bitLength() + 7) / 8

    fun encryptPkcs1(data: String): String = encrypt("RSA/ECB/PKCS1Padding", data)

    fun encryptOaep(data: String): String = encrypt("RSA/ECB/OAEPWithSHA-1AndMGF1Padding", data)

    private fun encrypt(transformation: String, data: String): String {
        val cipher = Cipher.getInstance(transformation)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return cipher.doFinal(data.toByteArray()).toHex().padStart(bytes * 2, '0')
    }
}

/** How a firmware family wraps its requests. */
enum class Envelope {
    /** Most Archer A/C/AX models: MD5 login hash, RSA PKCS#1 signature. */
    CLASSIC,

    /** Newer Wi-Fi 7 and certified firmware: SHA-256 hash, OAEP login signature, HMAC afterwards. */
    SHA256,

    /** Firmware 1.11 and later on some models: only the password is encrypted. */
    PLAIN,
}

/** Encrypts and signs requests for one login session. */
class RouterSession(
    private val envelope: Envelope,
    username: String,
    password: String,
    private val signKey: RouterKey?,
    private val seq: Long,
) {
    private val random = SecureRandom()
    private val aesKey = digits()
    private val aesIv = digits()
    private val loginHash =
        hash(if (envelope == Envelope.SHA256) "SHA-256" else "MD5", username + password)

    /** Returns the HTTP form body for [plain]. */
    fun wrap(plain: String, isLogin: Boolean): String {
        if (envelope == Envelope.PLAIN) return plain
        val data = Base64.getEncoder().encodeToString(aes(Cipher.ENCRYPT_MODE).doFinal(plain.toByteArray()))
        val s = seq + data.length
        val keys = "k=$aesKey&i=$aesIv"
        val sign = when {
            envelope == Envelope.CLASSIC -> {
                val text = if (isLogin) "$keys&h=$loginHash&s=$s" else "h=$loginHash&s=$s"
                text.chunked(53).joinToString("") { signKey!!.encryptPkcs1(it) }
            }
            isLogin -> {
                val step = minOf(53, signKey!!.bytes - 42)
                "$keys&h=$loginHash&s=$s".chunked(step).joinToString("") { signKey.encryptOaep(it) }
            }
            else -> {
                val mac = Mac.getInstance("HmacSHA256")
                mac.init(SecretKeySpec(keys.toByteArray(), "HmacSHA256"))
                "h=${hash("SHA-256", data)}&s=$s".chunked(53)
                    .joinToString("") { mac.doFinal(it.toByteArray()).toHex() }
            }
        }
        return "sign=$sign&data=${URLEncoder.encode(data, "UTF-8")}"
    }

    fun unwrap(data: String): String =
        String(aes(Cipher.DECRYPT_MODE).doFinal(Base64.getDecoder().decode(data)), Charsets.UTF_8)

    private fun aes(mode: Int) = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
        init(mode, SecretKeySpec(aesKey.toByteArray(), "AES"), IvParameterSpec(aesIv.toByteArray()))
    }

    private fun digits() = String(CharArray(16) { '0' + random.nextInt(10) })

    private fun hash(algorithm: String, text: String) =
        MessageDigest.getInstance(algorithm).digest(text.toByteArray()).toHex()
}

private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
