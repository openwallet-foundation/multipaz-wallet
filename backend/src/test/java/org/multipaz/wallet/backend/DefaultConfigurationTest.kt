package org.multipaz.wallet.backend

import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.multipaz.crypto.Algorithm
import org.multipaz.crypto.Crypto
import org.multipaz.crypto.EcCurve
import org.multipaz.crypto.EcPublicKey
import org.multipaz.crypto.HybridPublicKey
import org.multipaz.crypto.MlDsaPublicKey
import org.multipaz.crypto.X509CertChain
import org.multipaz.crypto.X509KeyUsage
import org.multipaz.server.common.ServerConfiguration
import org.multipaz.server.common.ServerEnvironment
import org.multipaz.trustmanagement.ConfigurableTrustManager
import org.multipaz.trustmanagement.TrustEntryX509Cert
import org.multipaz.util.toHex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class DefaultConfigurationTest {

    @Test
    fun testDefaultConfigurationIncludesToolsVerifierReaderRoots() = runTest {
        val configuration = ServerConfiguration(arrayOf("-param", "database_engine=ephemeral"))
        val serverEnvironment = ServerEnvironment.create(configuration).await()
        val backend = WalletBackendImpl()
        val publicData = withContext(serverEnvironment) {
            backend.getPublicData(currentVersion = null)
        }
        assertNotNull(publicData)
        assertTrue(publicData.trustedIssuers.isNotEmpty())
        assertTrue(publicData.trustedReaders.isNotEmpty())

        val readerEntriesByName = publicData.trustedReaders
            .filterIsInstance<TrustEntryX509Cert>()
            .associateBy { it.metadata.displayName }

        val ecEntry = assertNotNull(readerEntriesByName["Multipaz Tools Verifier"])
        val pqEntry = assertNotNull(readerEntriesByName["Multipaz Tools Verifier (PQ)"])
        val pqtEntry = assertNotNull(readerEntriesByName["Multipaz Tools Verifier (PQ/T)"])

        for (entry in listOf(ecEntry, pqEntry, pqtEntry)) {
            assertEquals("https://www.multipaz.org/multipaz-logo-200x200.png", entry.metadata.displayIconUrl)
            assertEquals("https://tools.multipaz.org", entry.metadata.privacyPolicyUrl)
            assertTrue(entry.metadata.testOnly)
        }

        val ecCert = ecEntry.certificate
        val pqCert = pqEntry.certificate
        val pqtCert = pqtEntry.certificate

        assertEquals("79e938cd655b1694331a9886439f347d42ce74b9", ecCert.subjectKeyIdentifier?.toHex())
        assertEquals("eb441c1d4d67122269a3dc6a79b530ae712b94d1", pqCert.subjectKeyIdentifier?.toHex())
        assertEquals("41a0532afbb2f88a377a0481e8e850e624590960", pqtCert.subjectKeyIdentifier?.toHex())

        assertEquals(
            "dad30cec9cf468bfeff97b33362891f759f59154fc9518879bf2d85e14f5b379",
            Crypto.digest(Algorithm.SHA256, ecCert.encoded.toByteArray()).toHex(),
        )
        assertEquals(
            "483ba27789c938bf6f777b138245abcb846abafad8a3e715f4fbfe77883ffc19",
            Crypto.digest(Algorithm.SHA256, pqCert.encoded.toByteArray()).toHex(),
        )
        assertEquals(
            "f8c28ab18350907933cc3ad9aff4a41fa232b8969f4371f0441e1ba3d22f7388",
            Crypto.digest(Algorithm.SHA256, pqtCert.encoded.toByteArray()).toHex(),
        )

        assertEquals(EcCurve.P384, (ecCert.publicKey as EcPublicKey).curve)
        assertEquals(Algorithm.ML_DSA_65, (pqCert.publicKey as MlDsaPublicKey).algorithm)
        assertEquals(Algorithm.ML_DSA_65_ES384, (pqtCert.publicKey as HybridPublicKey).algorithm)

        val checkTime = Instant.parse("2027-01-01T00:00:00Z")
        for (cert in listOf(ecCert, pqCert, pqtCert)) {
            assertEquals(true, cert.basicConstraints?.first)
            assertTrue(X509KeyUsage.KEY_CERT_SIGN in cert.keyUsage)
            assertFalse(X509KeyUsage.DIGITAL_SIGNATURE in cert.keyUsage)
            cert.verify(cert.publicKey)
            X509CertChain(listOf(cert)).validate(validateAt = checkTime)
        }

        val trustManager = ConfigurableTrustManager(
            identifier = "testDefaultReaderTrustManager",
            entries = publicData.trustedReaders,
        )
        assertEquals(publicData.trustedReaders.size, trustManager.getEntries().size)
    }
}
