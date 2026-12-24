package com.tzmax.xhole.core.bridge.usb

import org.bouncycastle.util.encoders.Base64
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import java.security.PrivateKey
import java.security.interfaces.RSAPublicKey
import javax.crypto.Cipher

/**
 * Pure-Kotlin classic Android ADB RSA-2048 authentication helpers:
 * - Signs 20-byte ADB_AUTH_TOKEN with standard PKCS#1 v1.5 SHA-1 DigestInfo padding.
 * - Encodes RSAPublicKey into Android `adbd`'s 524-byte Montgomery binary representation + Base64 + identity.
 */
object AdbRsaAuth {

    private const val MODULUS_BYTES = 256
    private const val MODULUS_WORDS = 64
    private const val ENCODED_STRUCT_BYTES = 524

    // Standard PKCS#1 v1.5 SHA-1 DigestInfo prefix for 2048-bit RSA signing a 20-byte ADB token (236 bytes)
    private val RSA_SHA1_PKCS1_PADDING: ByteArray = ByteArray(236).apply {
        this[0] = 0x00
        this[1] = 0x01
        for (i in 2 until 220) {
            this[i] = 0xFF.toByte()
        }
        this[220] = 0x00
        val asn1Prefix = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2B, 0x0E,
            0x03, 0x02, 0x1A, 0x05, 0x00, 0x04, 0x14
        )
        System.arraycopy(asn1Prefix, 0, this, 221, asn1Prefix.size)
    }

    @Throws(GeneralSecurityException::class)
    fun signAuthToken(privateKey: PrivateKey, token: ByteArray): ByteArray {
        require(token.size == 20) { "ADB auth token must be 20 bytes, got ${token.size}" }
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, privateKey)
        cipher.update(RSA_SHA1_PKCS1_PADDING)
        return cipher.doFinal(token)
    }

    @Throws(InvalidKeyException::class)
    fun encodeAndroidPublicKeyRaw(publicKey: RSAPublicKey): ByteArray {
        val modulus = publicKey.modulus
        if (modulus.bitLength() != 2048) {
            throw InvalidKeyException("ADB RSA public key must be 2048-bit, got ${modulus.bitLength()}")
        }

        val r32 = BigInteger.ZERO.setBit(32)
        val n0inv = r32.subtract(modulus.mod(r32).modInverse(r32)).toInt()
        val rr = BigInteger.ZERO.setBit(2048).modPow(BigInteger.valueOf(2L), modulus)

        val buf = ByteBuffer.allocate(ENCODED_STRUCT_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(MODULUS_WORDS)
        buf.putInt(n0inv)
        buf.put(toLittleEndianFixed(modulus, MODULUS_BYTES))
        buf.put(toLittleEndianFixed(rr, MODULUS_BYTES))
        buf.putInt(publicKey.publicExponent.toInt())
        return buf.array()
    }

    @Throws(InvalidKeyException::class)
    fun encodeAndroidPublicKeyPayload(
        publicKey: RSAPublicKey,
        identity: String = "hole@HoleConsole"
    ): ByteArray {
        val rawStruct = encodeAndroidPublicKeyRaw(publicKey)
        val base64 = Base64.encode(rawStruct)
        val suffix = " $identity\u0000".toByteArray(StandardCharsets.UTF_8)
        return ByteArray(base64.size + suffix.size).apply {
            System.arraycopy(base64, 0, this, 0, base64.size)
            System.arraycopy(suffix, 0, this, base64.size, suffix.size)
        }
    }

    private fun toLittleEndianFixed(value: BigInteger, targetBytes: Int): ByteArray {
        val bigEndian = value.toByteArray()
        val out = ByteArray(targetBytes)
        // Copy from least-significant byte upward, ignoring BigInteger's leading 0x00 sign byte
        var dst = 0
        for (src in bigEndian.size - 1 downTo 0) {
            if (dst < targetBytes) {
                out[dst++] = bigEndian[src]
            } else if (bigEndian[src].toInt() != 0) {
                throw InvalidKeyException("BigInteger overflows $targetBytes bytes")
            }
        }
        return out
    }
}
