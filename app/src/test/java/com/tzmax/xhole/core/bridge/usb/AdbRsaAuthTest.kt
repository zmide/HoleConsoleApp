package com.tzmax.xhole.core.bridge.usb

import com.tzmax.xhole.core.bridge.AdbIdentityStore
import org.bouncycastle.util.encoders.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey

class AdbRsaAuthTest {

    @Test
    fun encodeAndroidPublicKey_producesValid524ByteMontgomeryStructure() {
        val identity = AdbIdentityStore.generateIdentity("TestUsb")
        val pubKey = identity.certificate.publicKey as RSAPublicKey

        val payload = AdbRsaAuth.encodeAndroidPublicKeyPayload(pubKey, "hole@HoleConsole")
        val text = payload.toString(StandardCharsets.UTF_8)
        assertTrue(text.endsWith(" hole@HoleConsole\u0000"))

        val base64Part = text.substringBefore(' ')
        val raw = Base64.decode(base64Part)
        assertEquals(524, raw.size)

        val buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val lenWords = buf.int
        val n0inv = buf.int
        val nLe = ByteArray(256).also { buf.get(it) }
        val rrLe = ByteArray(256).also { buf.get(it) }
        val exponent = buf.int

        assertEquals(64, lenWords)
        assertEquals(pubKey.publicExponent.toInt(), exponent)

        // Recover modulus from little-endian bytes and confirm exact equality
        val recoveredModulus = BigInteger(1, nLe.reversedArray())
        assertEquals(pubKey.modulus, recoveredModulus)

        // Verify Montgomery n0inv satisfies (n * n0inv) ≡ -1 (mod 2^32)
        val r32 = BigInteger.ONE.shiftLeft(32)
        val unsignedN0Inv = BigInteger.valueOf(n0inv.toLong() and 0xFFFFFFFFL)
        val productMod = pubKey.modulus.multiply(unsignedN0Inv).mod(r32)
        assertEquals(r32.subtract(BigInteger.ONE), productMod)

        // Verify rr == (2^2048)^2 mod n
        val recoveredRr = BigInteger(1, rrLe.reversedArray())
        val expectedRr = BigInteger.ONE.shiftLeft(2048).modPow(BigInteger.valueOf(2L), pubKey.modulus)
        assertEquals(expectedRr, recoveredRr)
    }

    @Test
    fun signAuthToken_recoversExactPkcs1Sha1PaddingAndTokenWithPublicKey() {
        val identity = AdbIdentityStore.generateIdentity("TestUsb")
        val pubKey = identity.certificate.publicKey as RSAPublicKey
        val token = ByteArray(20).also { SecureRandom().nextBytes(it) }

        val signature = AdbRsaAuth.signAuthToken(identity.privateKey, token)
        assertEquals(256, signature.size)

        // Raw RSA public key verification: em = sig^e mod n
        val emBigInt = BigInteger(1, signature).modPow(pubKey.publicExponent, pubKey.modulus)
        val emBytes = ByteArray(256)
        val rawEm = emBigInt.toByteArray()
        val srcOff = if (rawEm.size > 256) rawEm.size - 256 else 0
        val copyLen = minOf(rawEm.size, 256)
        System.arraycopy(rawEm, srcOff, emBytes, 256 - copyLen, copyLen)

        assertEquals(0x00.toByte(), emBytes[0])
        assertEquals(0x01.toByte(), emBytes[1])
        assertEquals(0xFF.toByte(), emBytes[2])
        assertEquals(0x00.toByte(), emBytes[220])
        // Last 20 bytes must equal the exact 20-byte ADB challenge token
        val recoveredToken = emBytes.copyOfRange(236, 256)
        assertArrayEquals(token, recoveredToken)
    }
}
