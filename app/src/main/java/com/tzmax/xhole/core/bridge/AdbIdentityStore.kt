package com.tzmax.xhole.core.bridge

import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERBitString
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x509.Time
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator
import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date

data class AdbIdentity(
    val privateKey: PrivateKey,
    val certificate: X509Certificate
)

/**
 * Generates and persists an RSA-2048 private key + self-signed X.509v3 certificate
 * using bcprov ASN.1 builders so Android 11+ Wireless Debugging pairing persists across app restarts.
 */
object AdbIdentityStore {

    private const val PRIVATE_KEY_FILE = "adb_private.pk8"
    private const val CERT_FILE = "adb_cert.der"
    private const val KEY_BITS = 2048
    private const val VALIDITY_MS = 10L * 365L * 24L * 60L * 60L * 1000L // 10 years

    @Synchronized
    fun getOrCreate(storageDir: File, commonName: String = "HoleConsole"): AdbIdentity {
        if (!storageDir.exists()) {
            storageDir.mkdirs()
        }
        val keyFile = File(storageDir, PRIVATE_KEY_FILE)
        val certFile = File(storageDir, CERT_FILE)

        if (keyFile.exists() && certFile.exists()) {
            val loaded = runCatching {
                val keySpec = PKCS8EncodedKeySpec(keyFile.readBytes())
                val privateKey = KeyFactory.getInstance("RSA").generatePrivate(keySpec)
                val cf = CertificateFactory.getInstance("X.509")
                val cert = cf.generateCertificate(ByteArrayInputStream(certFile.readBytes())) as X509Certificate
                cert.checkValidity()
                AdbIdentity(privateKey = privateKey, certificate = cert)
            }.getOrNull()
            if (loaded != null) {
                return loaded
            }
        }

        val generated = generateIdentity(commonName)
        keyFile.writeBytes(generated.privateKey.encoded)
        certFile.writeBytes(generated.certificate.encoded)
        return generated
    }

    fun generateIdentity(commonName: String = "HoleConsole"): AdbIdentity {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(KEY_BITS, SecureRandom())
        val pair = kpg.generateKeyPair()
        val cert = generateSelfSignedCertificate(pair, commonName)
        return AdbIdentity(privateKey = pair.private, certificate = cert)
    }

    fun generateSelfSignedCertificate(
        keyPair: KeyPair,
        commonName: String = "HoleConsole"
    ): X509Certificate {
        val now = System.currentTimeMillis()
        val notBefore = Date(now - 24L * 60L * 60L * 1000L)
        val notAfter = Date(now + VALIDITY_MS)
        val subject = X500Name("CN=$commonName, O=HoleConsole")
        val sigAlgId = AlgorithmIdentifier(
            PKCSObjectIdentifiers.sha256WithRSAEncryption,
            DERNull.INSTANCE
        )
        val serial = BigInteger(128, SecureRandom()).abs().max(BigInteger.ONE)

        val tbsGen = V3TBSCertificateGenerator().apply {
            setSerialNumber(ASN1Integer(serial))
            setSignature(sigAlgId)
            setIssuer(subject)
            setStartDate(Time(notBefore))
            setEndDate(Time(notAfter))
            setSubject(subject)
            setSubjectPublicKeyInfo(SubjectPublicKeyInfo.getInstance(keyPair.public.encoded))
        }

        val tbsCert = tbsGen.generateTBSCertificate()
        val tbsBytes = tbsCert.getEncoded(ASN1Encoding.DER)

        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(keyPair.private)
        signer.update(tbsBytes)
        val signatureBytes = signer.sign()

        val certSeq = ASN1EncodableVector().apply {
            add(tbsCert)
            add(sigAlgId)
            add(DERBitString(signatureBytes))
        }
        val derCert = DERSequence(certSeq).getEncoded(ASN1Encoding.DER)
        val cf = CertificateFactory.getInstance("X.509")
        return cf.generateCertificate(ByteArrayInputStream(derCert)) as X509Certificate
    }
}
