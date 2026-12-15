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
        assertTrue(publicData.version > 202612091750L)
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

        assertEquals("fa9c31f3414ab7a3129de667e924f116d897f3fc", ecCert.subjectKeyIdentifier?.toHex())
        assertEquals("409002f84ada7d53e1242b0a0540757d82517b47", pqCert.subjectKeyIdentifier?.toHex())
        assertEquals("14a60b2a692f9290004ae4ebaf27820a86412100", pqtCert.subjectKeyIdentifier?.toHex())

        assertEquals(
            "29753d5fff48dbcb1f4ad8d4fb88dbe40e9f063146c47b84563c58b77ade6df5",
            Crypto.digest(Algorithm.SHA256, ecCert.encoded.toByteArray()).toHex(),
        )
        assertEquals(
            "76ab3883b6cda8f1e4cbb71d715d5065de943003a49a8a97f0332ca89d4f8407",
            Crypto.digest(Algorithm.SHA256, pqCert.encoded.toByteArray()).toHex(),
        )
        assertEquals(
            "58af61a309e4e10cd1c608d829adbab9bbcb3f72aa26073ea26e68b30c8880ce",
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

        // Raw CA roots lack DIGITAL_SIGNATURE keyUsage and must not verify directly as reader leaf certs.
        for (cert in listOf(ecCert, pqCert, pqtCert)) {
            assertFalse(trustManager.verify(listOf(cert), atTime = checkTime, validateCaValidity = true).isTrusted)
        }
    }
}
