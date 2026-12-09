package org.multipaz.wallet.shared

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.yield
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.io.bytestring.ByteString
import kotlinx.io.bytestring.isEmpty
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.multipaz.asn1.ASN1Integer
import org.multipaz.cbor.Cbor
import org.multipaz.cbor.annotation.CborSerializable
import org.multipaz.cbor.buildCborMap
import org.multipaz.crypto.Algorithm
import org.multipaz.crypto.AsymmetricKey
import org.multipaz.crypto.Crypto
import org.multipaz.crypto.EcCurve
import org.multipaz.crypto.EcPrivateKey
import org.multipaz.crypto.SecretKey
import org.multipaz.crypto.X500Name
import org.multipaz.crypto.X509Cert
import org.multipaz.crypto.X509CertChain
import org.multipaz.crypto.X509KeyUsage
import org.multipaz.crypto.buildX509Cert
import org.multipaz.document.buildDocumentStore
import org.multipaz.mdoc.util.MdocUtil
import org.multipaz.mpzpass.MpzPass
import org.multipaz.mpzpass.MpzPassSdJwtVc
import org.multipaz.rpc.annotation.RpcState
import org.multipaz.rpc.backend.BackendEnvironment
import org.multipaz.rpc.backend.Configuration
import org.multipaz.rpc.handler.AesGcmCipher
import org.multipaz.rpc.handler.RpcDispatcherLocal
import org.multipaz.rpc.handler.RpcExceptionMap
import org.multipaz.rpc.handler.RpcNotifications
import org.multipaz.rpc.handler.RpcNotificationsLocal
import org.multipaz.rpc.handler.RpcNotifier
import org.multipaz.rpc.handler.RpcPoll
import org.multipaz.sdjwt.SdJwt
import org.multipaz.securearea.KeyAttestation
import org.multipaz.securearea.SecureArea
import org.multipaz.securearea.SecureAreaRepository
import org.multipaz.securearea.software.SoftwareSecureArea
import org.multipaz.storage.Storage
import org.multipaz.storage.StorageTable
import org.multipaz.storage.StorageTableSpec
import org.multipaz.storage.ephemeral.EphemeralStorage
import org.multipaz.trustmanagement.TrustEntryX509Cert
import org.multipaz.util.fromBase64Url
import org.multipaz.util.toBase64Url
import org.multipaz.util.truncateToWholeSeconds
import org.multipaz.wallet.backend.SharedData
import org.multipaz.wallet.backend.WalletBackendBase
import org.multipaz.wallet.backend.toCbor
import org.multipaz.wallet.client.DocumentPreconsentSetting
import org.multipaz.wallet.client.WalletClient
import org.multipaz.wallet.client.WalletClientProvisionedDocumentOpenID4VCI
import org.multipaz.wallet.client.WalletClientSharedData
import org.multipaz.wallet.client.WalletClientSignedInUser
import org.multipaz.wallet.client.clearOnSignOut
import org.multipaz.wallet.client.deleteDocumentFromWalletBackend
import org.multipaz.wallet.client.fromCbor
import org.multipaz.wallet.client.getMpzPass
import org.multipaz.wallet.client.isMpzPassShareable
import org.multipaz.wallet.client.isSyncing
import org.multipaz.wallet.client.mapLocalDocumentOrderToShared
import org.multipaz.wallet.client.mapSharedDocumentOrderToLocal
import org.multipaz.wallet.client.mpzPassData
import org.multipaz.wallet.client.preconsentSetting
import org.multipaz.wallet.client.provisionedDocumentIdentifier
import org.multipaz.wallet.client.provisionedDocumentSetupNeeded
import org.multipaz.wallet.client.setPreconsentSetting
import org.multipaz.wallet.client.setProvisionedDocumentIdentifier
import org.multipaz.wallet.client.syncWithSharedData
import org.multipaz.wallet.client.toCbor
import org.multipaz.wallet.client.unsetupDocument
import kotlin.random.Random
import kotlin.reflect.KClass
import kotlin.reflect.cast
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@RpcState(
    endpoint = "wallet_backend",
    creatable = true
)
@CborSerializable
class TestWalletBackendImpl: WalletBackendBase(), WalletBackend {

    override suspend fun googleIdTokenVerifier(googleIdTokenString: String, expectedNonce: String): String {
        val map = Cbor.decode(googleIdTokenString.fromBase64Url())
        val nonce = map["nonce"].asTstr
        if (nonce != expectedNonce) {
            throw WalletBackendNonceException("Nonce mismatch")
        }
        return map["id"].asTstr
    }

    override suspend fun googleCodeExchanger(
        authorizationCode: String,
        redirectUri: String,
        expectedNonce: String
    ): Pair<String, String> {
        val map = Cbor.decode(authorizationCode.fromBase64Url())
        val nonce = map["nonce"].asTstr
        if (nonce != expectedNonce) {
            throw WalletBackendNonceException("Nonce mismatch")
        }
        return Pair(map["id"].asTstr, "test_access_token")
    }

    override suspend fun exchangeCodeForTokensInternal(
        authorizationCode: String,
        redirectUri: String
    ): GoogleTokens {
        val map = Cbor.decode(authorizationCode.fromBase64Url())
        val id = map["id"].asTstr
        val nonce = map["nonce"].asTstr
        return GoogleTokens(
            idToken = buildTestGoogleIdTokenString(nonce, id),
            accessToken = "test_access_token"
        )
    }

    override suspend fun getClientId(): String {
        val testClientData = BackendEnvironment.getInterface(TestClientData::class)
        return testClientData!!.clientId
    }

    override suspend fun getIpAddress(): String? = null

    override suspend fun certifyReaderKeys(readerKeys: List<KeyAttestation>): List<X509CertChain> {
        val testClientData = BackendEnvironment.getInterface(TestClientData::class)!!
        val readerKeyTestData = BackendEnvironment.getInterface(ReaderKeyTestData::class)!!
        if (readerKeyTestData.disableCertifyKeys) {
            throw IllegalStateException("Server is disabled")
        }
        readerKeyTestData.certifyKeysNumCalled += 1
        return certifyReaderKeys(
            readerKeys = readerKeys,
            readerRootKey = AsymmetricKey.X509CertifiedExplicit(
                certChain = X509CertChain(certificates = listOf(testClientData.readerRootCert)),
                privateKey = testClientData.readerRootKey
            ),
            atTime = readerKeyTestData.currentTime
        )
    }

    companion object {

        fun buildTestGoogleIdTokenString(
            nonce: String,
            id: String
        ): String {
            return Cbor.encode(
                buildCborMap {
                    put("nonce", nonce)
                    put("id", id)
                }
            ).toBase64Url()
        }
    }
}

data class TestClientData(
    val clientId: String,
    val readerRootKey: EcPrivateKey,
    val readerRootCert: X509Cert,
)

data class ReaderKeyTestData(
    var currentTime: Instant = Clock.System.now(),
    var certifyKeysNumCalled: Int = 0,
    var disableCertifyKeys: Boolean = false
)

class TestBackendEnvironment(
    private val notifications: RpcNotifications,
    private val notifier: RpcNotifier,
    private val storage: Storage,
    private val testClientData: TestClientData,
    private val serverConfiguration: Configuration?,
    private val readerKeyTestData: ReaderKeyTestData,
    private var poll: RpcPoll? = null
): BackendEnvironment {
    override fun <T : Any> getInterface(clazz: KClass<T>): T =
        clazz.cast(when (clazz) {
            RpcNotifications::class -> notifications
            RpcNotifier::class -> notifier
            RpcPoll::class -> poll ?: RpcPoll.SILENT
            Storage::class -> storage
            TestClientData::class -> testClientData
            Configuration::class -> serverConfiguration
            ReaderKeyTestData::class -> readerKeyTestData
            else -> throw IllegalArgumentException("No implementation for $clazz")
        })
}

// RpcHandlerLocal handles RPC calls that executed locally.
@OptIn(ExperimentalCoroutinesApi::class)
private fun TestScope.buildLocalDispatcher(
    clientId: String,
    backendStorage: Storage,
    serverConfiguration: Configuration?,
    readerRootKey: EcPrivateKey,
    readerRootCert: X509Cert,
    readerKeyTestData: ReaderKeyTestData,
    exceptionMap: RpcExceptionMap,
): RpcDispatcherLocal {
    val builder = RpcDispatcherLocal.Builder()
    TestWalletBackendImpl.register(builder)
    val cipher = AesGcmCipher(SecretKey(Crypto.secureRandom.nextBytes(16)))
    val local = RpcNotificationsLocal(cipher)
    val environment = TestBackendEnvironment(
        notifications = local,
        notifier = local,
        storage = backendStorage,
        testClientData = TestClientData(
            clientId = clientId,
            readerRootKey = readerRootKey,
            readerRootCert = readerRootCert
        ),
        serverConfiguration = serverConfiguration,
        readerKeyTestData = readerKeyTestData,
    )
    return builder.build(environment, cipher, exceptionMap)
}

private fun buildExceptionMap(): RpcExceptionMap {
    val builder = RpcExceptionMap.Builder()
    WalletBackendException.register(builder)
    return builder.build()
}


class WalletClientTest {
    private val exceptionMap = buildExceptionMap()

    private var clientCounter = 0
    private val backendStorage = EphemeralStorage()

    private suspend fun createPass(
        uniqueId: String,
        version: Long,
        shareable: Boolean = false
    ): MpzPass {
        val now = Clock.System.now()
        val issuerKey = Crypto.createEcPrivateKey(EcCurve.P256)
        val issuerCert = buildX509Cert(
            publicKey = issuerKey.publicKey,
            signingKey = AsymmetricKey.anonymous(issuerKey, Algorithm.ESP256),
            serialNumber = ASN1Integer.fromRandom(128),
            subject = X500Name.fromName("CN=Test SD-JWT Issuer"),
            issuer = X500Name.fromName("CN=Test SD-JWT Issuer"),
            validFrom = (now - 1.days).truncateToWholeSeconds(),
            validUntil = (now + 2.days).truncateToWholeSeconds(),
        ) {
            includeSubjectKeyIdentifier()
            setKeyUsage(setOf(X509KeyUsage.DIGITAL_SIGNATURE))
        }
        val kbKey = Crypto.createEcPrivateKey(EcCurve.P256)
        val sdJwt = SdJwt.create(
            issuerKey = AsymmetricKey.X509CertifiedExplicit(
                certChain = X509CertChain(listOf(issuerCert)),
                privateKey = issuerKey,
                algorithm = Algorithm.ESP256,
            ),
            kbKey = kbKey.publicKey,
            random = Random(0),
            claims = Json.parseToJsonElement(
                """
                    {
                      "given_name": "Erika",
                      "family_name": "Mustermann",
                      "age_birth_year": 1963,
                      "age_equal_or_over": {
                        "12": true,
                        "14": true,
                        "16": true,
                        "18": true,
                        "21": true,
                        "65": false
                      },
                      "nationalities": [
                        "DE",
                        "US",
                        "DK"
                      ]
                    }                    
                """.trimIndent().trim()
            ).jsonObject,
            nonSdClaims = Json.parseToJsonElement(
                """
                   {
                     "vct": "urn:eudi:pid:de:1",
                     "iss": "https://pid-issuer.bund.de.example"
                   }
                """.trimIndent().trim()
            ).jsonObject,
        )
        return MpzPass(
            uniqueId = uniqueId,
            version = version,
            updateUrl = null,
            userAuthenticationRequired = false,
            readerIdentifiers = emptyList(),
            shareable = shareable,
            name = null,
            typeName = null,
            cardArt = null,
            isoMdoc = emptyList(),
            sdJwtVc = listOf(
                MpzPassSdJwtVc(
                    vct = sdJwt.credentialType!!,
                    deviceKeyPrivate = kbKey,
                    compactSerialization = sdJwt.compactSerialization
                )
            )
        )
    }

    private suspend fun getPass1() = createPass("pass1", 1L)
    private suspend fun getPass1v2() = createPass("pass1", 2L)
    private suspend fun getPass2() = createPass("pass2", 1L)
    private suspend fun getPass3() = createPass("pass3", 1L)

    private fun getProvisionedDocument1() = WalletClientProvisionedDocumentOpenID4VCI(
        identifier = "id1",
        cardArt = null,
        displayName = "Document 1",
        typeDisplayName = "Type 1",
        url = "https://example.com/issuer",
        credentialId = "cred1"
    )

    private fun getProvisionedDocument2() = WalletClientProvisionedDocumentOpenID4VCI(
        identifier = "id2",
        cardArt = null,
        displayName = "Document 2",
        typeDisplayName = "Type 2",
        url = "https://example.com/issuer",
        credentialId = "cred2"
    )

    private suspend fun TestScope.createWalletClientBase(
        clientStorage: Storage,
        clientSecureArea: SecureArea,
        serverConfiguration: Configuration? = null,
        readerKeyTestData: ReaderKeyTestData? = null,
        clientType: ClientType = ClientType.ANDROID,
        clientDevice: String? = null,
        clientPlatform: String? = null
    ): WalletClient {
        val now = Clock.System.now()
        val readerRootKey = Crypto.createEcPrivateKey(EcCurve.P256)
        val readerRootCert = MdocUtil.generateReaderRootCertificate(
            readerRootKey = AsymmetricKey.AnonymousExplicit(readerRootKey),
            subject = X500Name.fromName("CN=Test Reader Root CA"),
            serial = ASN1Integer.fromRandom(numBits = 128),
            validFrom = now - 30.days,
            validUntil = now + 120.days,
            crlUrl = "https://www.example.com/crl"
        )
        val localDispatcher = buildLocalDispatcher(
            "client${clientCounter++}",
            backendStorage = backendStorage,
            serverConfiguration = serverConfiguration,
            readerRootKey = readerRootKey,
            readerRootCert = readerRootCert,
            readerKeyTestData = readerKeyTestData ?: ReaderKeyTestData(),
            exceptionMap = exceptionMap
        )
        val client = WalletClient.create(
            clientType = clientType,
            dispatcher = localDispatcher,
            notifier = localDispatcher.environment.getInterface(RpcNotifier::class)!!,
            storage = clientStorage,
            secureArea = clientSecureArea,
            numReaderKeys = 10,
            clientDevice = clientDevice,
            clientPlatform = clientPlatform
        )
        return client
    }

    @Test
    fun notSignedIn() = runTest {
        val clientStorage = EphemeralStorage()
        val clientSecureArea = SoftwareSecureArea.create(clientStorage)
        val client = createWalletClientBase(clientStorage, clientSecureArea)
        assertNull(client.signedInUser.value)

        // Signing out fails if not signed in
        assertFailsWith(WalletBackendNotSignedInException::class) {
            client.signOut()
        }

        // Check operations on the shared data fail, both reading and writing
        assertFailsWith(WalletBackendNotSignedInException::class) {
            assertNull(client.getSharedData())
        }
        assertFailsWith(WalletBackendNotSignedInException::class) {
            client.putSharedData(ByteString(1, 2, 3))
        }
        assertFailsWith(WalletBackendNotSignedInException::class) {
            client.getSessions()
        }
    }

    @Test
    fun putSharedDataTooLargeTest() = runTest {
        val fooUser = WalletClientSignedInUser(
            id = "foo@gmail.com",
            displayName = "Foo Bar",
            profilePicture = ByteString(4, 5, 6)
        )
        val fooEncryptionKey = ByteString(Random.nextBytes(32))

        val clientStorage = EphemeralStorage()
        val clientSecureArea = SoftwareSecureArea.create(clientStorage)
        val client = createWalletClientBase(clientStorage, clientSecureArea)
        val clientNonce = client.getNonce()
        client.signInWithGoogle(
            nonce = clientNonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = clientNonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )

        val maxSizeBytes = BuildConfig.MAX_SHARED_DATA_BLOB_SIZE_KB * 1024

        // 1. If existing data is small, storing data exceeding limit fails.
        val oversizedData = ByteString(Random.nextBytes(maxSizeBytes + 2000))
        assertFailsWith(WalletBackendSharedDataTooLargeException::class) {
            client.putSharedData(oversizedData)
        }

        // 2. Simulate existing shared data on the backend that already exceeds the limit.
        val sharedDataTable = backendStorage.getTable(
            WalletBackendBase.sharedDataTableSpec
        )
        val initialOversizedSharedData = SharedData(
            walletServerEncryptionKeySha256 = ByteString(
                Crypto.digest(Algorithm.SHA256, fooEncryptionKey.toByteArray())
            ),
            version = 1L,
            data = ByteString(Random.nextBytes(maxSizeBytes + 2000))
        )
        sharedDataTable.update("g:${fooUser.id}", ByteString(initialOversizedSharedData.toCbor()))

        // 3. Attempting to update with equal or larger size fails.
        assertFailsWith(WalletBackendSharedDataTooLargeException::class) {
            client.putSharedData(ByteString(Random.nextBytes(maxSizeBytes + 2000)))
        }
        assertFailsWith(WalletBackendSharedDataTooLargeException::class) {
            client.putSharedData(ByteString(Random.nextBytes(maxSizeBytes + 3000)))
        }

        // 4. Replacing with smaller shared data (even if still exceeding maxSizeBytes) succeeds.
        val smallerOversizedData = ByteString(Random.nextBytes(maxSizeBytes + 1000))
        client.putSharedData(smallerOversizedData)
        assertEquals(smallerOversizedData, client.getSharedData())

        // 5. Replacing with data within limits succeeds.
        val withinLimitData = ByteString(Random.nextBytes(maxSizeBytes / 2))
        client.putSharedData(withinLimitData)
        assertEquals(withinLimitData, client.getSharedData())
    }


    @Test
    fun getVerificationLinkOrigin() = runTest {
        val clientStorage = EphemeralStorage()
        val clientSecureArea = SoftwareSecureArea.create(clientStorage)
        val client = createWalletClientBase(clientStorage, clientSecureArea)
        assertEquals(BuildConfig.BACKEND_URL, client.getVerificationLinkOrigin())
    }

    @Test
    fun verificationResponseIsolation() = runTest {
        val clientStorageA = EphemeralStorage()
        val clientSecureAreaA = SoftwareSecureArea.create(clientStorageA)
        val clientA = createWalletClientBase(clientStorageA, clientSecureAreaA)

        val clientStorageB = EphemeralStorage()
        val clientSecureAreaB = SoftwareSecureArea.create(clientStorageB)
        val clientB = createWalletClientBase(clientStorageB, clientSecureAreaB)

        val webClientStorage = EphemeralStorage()
        val webClientSecureArea = SoftwareSecureArea.create(webClientStorage)
        val webClient = createWalletClientBase(webClientStorage, webClientSecureArea)

        val payloadA = ByteString(1, 2, 3)
        val result = clientA.createVerificationLink(payloadA)
        val requestId = result.requestId

        val fetchedPayload = webClient.getVerificationPayload(requestId)
        assertEquals(payloadA, fetchedPayload)

        val responsePayload = ByteString(9, 9, 9)
        webClient.submitVerificationResponse(requestId, responsePayload)

        assertFailsWith(IllegalStateException::class) {
            clientB.getVerificationResponse(requestId)
        }

        val fetchedResponse = clientA.getVerificationResponse(requestId)
        assertEquals(responsePayload, fetchedResponse)
    }

    @Test
    fun signedInDataPersists() = runTest {
        val fooUser = WalletClientSignedInUser(
            id = "foo@gmail.com",
            displayName = "Foo Bar",
            profilePicture = ByteString(4, 5, 6)
        )
        val fooEncryptionKey = ByteString(Random.nextBytes(32))

        val clientStorage = EphemeralStorage()
        val clientSecureArea = SoftwareSecureArea.create(clientStorage)
        val client = createWalletClientBase(clientStorage, clientSecureArea)
        val clientNonce = client.getNonce()
        client.signInWithGoogle(
            nonce = clientNonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = clientNonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )
        assertEquals(fooUser, client.signedInUser.value)
        assertNotNull(client.getSharedData())
        assertTrue(client.getSharedData().isEmpty())
        val sharedData = ByteString(WalletClientSharedData(emptyList()).toCbor())
        client.putSharedData(sharedData)
        assertEquals(sharedData, client.getSharedData())

        // Simulate restarting the wallet app (that is, using same storage) and check
        // that the data at the end of the other run is the same.
        val clientNextRun = createWalletClientBase(clientStorage, clientSecureArea)
        assertEquals(fooUser, clientNextRun.signedInUser.value)
        assertEquals(sharedData, clientNextRun.getSharedData())
    }

    @Test
    fun signedInDifferentDevicesSameAccount() = runTest {
        val fooUser = WalletClientSignedInUser(
            id = "foo@gmail.com",
            displayName = "Foo Bar",
            profilePicture = ByteString(4, 5, 6)
        )
        val fooEncryptionKey = ByteString(Random.nextBytes(32))

        val client1Storage = EphemeralStorage()
        val client1SecureArea = SoftwareSecureArea.create(client1Storage)
        val client1 = createWalletClientBase(client1Storage, client1SecureArea)
        val client1Nonce = client1.getNonce()
        client1.signInWithGoogle(
            nonce = client1Nonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = client1Nonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )
        val sharedData = ByteString(WalletClientSharedData(emptyList()).toCbor())
        client1.putSharedData(sharedData)
        assertFalse(client1.refreshSharedData())

        // Now simulate signing in from another device and check we get the same data
        val client2Storage = EphemeralStorage()
        val client2SecureArea = SoftwareSecureArea.create(client2Storage)
        val client2 = createWalletClientBase(client2Storage, client2SecureArea)
        val client2Nonce = client2.getNonce()
        client2.signInWithGoogle(
            nonce = client2Nonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = client2Nonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )
        assertEquals(fooUser, client2.signedInUser.value)
        assertEquals(sharedData, client2.getSharedData())
        assertFalse(client2.refreshSharedData())

        // Have client2 write new shared data and check that it's only updated on
        // client1 after refresh().
        val sharedData2 = ByteString(
            WalletClientSharedData().addMpzPass(getPass1()).toCbor()
        )
        client2.putSharedData(sharedData2)
        assertEquals(sharedData, client1.getSharedData())
        assertTrue(client1.refreshSharedData())
        assertEquals(sharedData2, client1.getSharedData())
        assertFalse(client1.refreshSharedData())
        assertFalse(client2.refreshSharedData())
    }

    @Test
    fun getSessionsTest() = runTest {
        val fooUser = WalletClientSignedInUser(
            id = "foo@gmail.com",
            displayName = "Foo Bar",
            profilePicture = ByteString(4, 5, 6)
        )
        val fooEncryptionKey = ByteString(Random.nextBytes(32))

        val client1Storage = EphemeralStorage()
        val client1SecureArea = SoftwareSecureArea.create(client1Storage)
        val client1 = createWalletClientBase(
            client1Storage,
            client1SecureArea,
            clientType = ClientType.WEB,
            clientDevice = null,
            clientPlatform = "Google Chrome 151"
        )
        val client1Nonce = client1.getNonce()
        client1.signInWithGoogle(
            nonce = client1Nonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = client1Nonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )
        assertNotNull(client1.signedInUser.value)

        val client2Storage = EphemeralStorage()
        val client2SecureArea = SoftwareSecureArea.create(client2Storage)
        val client2 = createWalletClientBase(
            client2Storage,
            client2SecureArea,
            clientType = ClientType.ANDROID,
            clientDevice = "Google Pixel 8 Pro",
            clientPlatform = "Android 15"
        )
        val client2Nonce = client2.getNonce()
        client2.signInWithGoogle(
            nonce = client2Nonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = client2Nonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )
        assertNotNull(client2.signedInUser.value)

        val sessions = client1.getSessions()
        assertEquals(2, sessions.size)

        val client1Id = client1.getClientId()
        val client2Id = client2.getClientId()
        assertNotNull(client1Id)
        assertNotNull(client2Id)
        assertNotEquals(client1Id, client2Id)

        val webSession = sessions.find { it.clientType == ClientType.WEB }
        assertNotNull(webSession)
        assertEquals(client1Id, webSession.clientId)
        assertTrue(webSession.lastSeenMillis > 0L)
        assertNull(webSession.clientDevice)
        assertEquals("Google Chrome 151", webSession.clientPlatform)
        assertNull(webSession.location)

        val androidSession = sessions.find { it.clientType == ClientType.ANDROID }
        assertNotNull(androidSession)
        assertEquals(client2Id, androidSession.clientId)
        assertTrue(androidSession.lastSeenMillis > 0L)
        assertEquals("Google Pixel 8 Pro", androidSession.clientDevice)
        assertEquals("Android 15", androidSession.clientPlatform)
        assertNull(androidSession.location)

        // Test markAlive explicitly
        client1.markAlive()
        val updatedSessions = client1.getSessions()
        val updatedWebSession = updatedSessions.find { it.clientType == ClientType.WEB }
        assertNotNull(updatedWebSession)
        assertNull(updatedWebSession.clientDevice)
        assertEquals("Google Chrome 151", updatedWebSession.clientPlatform)

        // Sign out client2 via client1
        client1.signOutSession(client2Id)

        // Verify sessions list from client1 now only contains client1
        val sessionsAfterSignOut = client1.getSessions()
        assertEquals(1, sessionsAfterSignOut.size)
        assertEquals(client1Id, sessionsAfterSignOut[0].clientId)

        // Verify client2 is signed out when performing backend operation
        assertFailsWith(WalletBackendNotSignedInException::class) {
            client2.getSessions()
        }

        assertNull(client2.signedInUser.value)
    }

    @Test
    fun documentStoreClearOnSignOutTest() = runTest {
        val fooUser = WalletClientSignedInUser(
            id = "foo@gmail.com",
            displayName = "Foo Bar",
            profilePicture = ByteString(4, 5, 6)
        )
        val fooEncryptionKey = ByteString(Random.nextBytes(32))

        val client1Storage = EphemeralStorage()
        val client1SecureArea = SoftwareSecureArea.create(client1Storage)
        val client1 = createWalletClientBase(client1Storage, client1SecureArea, clientType = ClientType.WEB)
        val client1Nonce = client1.getNonce()
        client1.signInWithGoogle(
            nonce = client1Nonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = client1Nonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )

        val documentStore = buildDocumentStore(
            storage = client1Storage,
            secureAreaRepository = SecureAreaRepository.Builder().add(client1SecureArea).build()
        ) {}

        val job = documentStore.clearOnSignOut(client1, this)
        yield()

        documentStore.createDocument(
            displayName = "Test Document",
            typeDisplayName = "Test Type",
            cardArt = null
        )
        assertEquals(1, documentStore.listDocuments().size)

        // Sign out client1
        client1.signOut()

        // Wait for flow collection to react and clear documents
        testScheduler.advanceUntilIdle()
        assertEquals(0, documentStore.listDocuments().size)
        job.cancel()
    }

    @Test
    fun signedInDifferentAccounts() = runTest {
        val fooUser = WalletClientSignedInUser(
            id = "foo@gmail.com",
            displayName = "Foo Bar",
            profilePicture = ByteString(4, 5, 6)
        )
        val fooEncryptionKey = ByteString(Random.nextBytes(32))

        val barUser = WalletClientSignedInUser(
            id = "bar@gmail.com",
            displayName = "Bar Foo",
            profilePicture = ByteString(7, 8, 9)
        )
        val barEncryptionKey = ByteString(Random.nextBytes(32))

        val client1Storage = EphemeralStorage()
        val client1SecureArea = SoftwareSecureArea.create(client1Storage)
        val client1 = createWalletClientBase(client1Storage, client1SecureArea)
        val client1Nonce = client1.getNonce()
        client1.signInWithGoogle(
            nonce = client1Nonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = client1Nonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )
        assertEquals(ByteString(), client1.getSharedData())
        client1.putSharedData(ByteString(1, 2, 3))

        // Now simulate signing in with another account (bar) and check that we don't
        // get the data from the first account (foo)
        val client2Storage = EphemeralStorage()
        val client2SecureArea = SoftwareSecureArea.create(client2Storage)
        val client2 = createWalletClientBase(client2Storage, client2SecureArea)
        val client2Nonce = client2.getNonce()
        client2.signInWithGoogle(
            nonce = client2Nonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = client2Nonce,
                id = barUser.id
            ),
            signedInUser = barUser,
            walletBackendEncryptionKey = barEncryptionKey,
            resetSharedData = false
        )
        assertEquals(barUser, client2.signedInUser.value)
        assertEquals(ByteString(), client2.getSharedData())
    }

    @Test
    fun signedInTwoDevicesEncryptionKeyDoesNotMatch() = runTest {
        val fooUser = WalletClientSignedInUser(
            id = "foo@gmail.com",
            displayName = "Foo Bar",
            profilePicture = ByteString(4, 5, 6)
        )
        val fooEncryptionKey = ByteString(Random.nextBytes(32))

        val client1Storage = EphemeralStorage()
        val client1SecureArea = SoftwareSecureArea.create(client1Storage)
        val client1 = createWalletClientBase(client1Storage, client1SecureArea)
        val client1Nonce = client1.getNonce()
        client1.signInWithGoogle(
            nonce = client1Nonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = client1Nonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )
        client1.putSharedData(ByteString(1, 2, 3))
        assertFalse(client1.refreshSharedData())

        // Now simulate signing in from another device but present a different encryption
        // key and check that it fails with WalletBackendEncryptionKeyMismatchException
        val client2Storage = EphemeralStorage()
        val client2SecureArea = SoftwareSecureArea.create(client2Storage)
        val client2 = createWalletClientBase(client2Storage, client2SecureArea)
        val client2Nonce = client2.getNonce()
        val fooEncryptionKeyDifferent = ByteString(Random.nextBytes(32))
        assertFailsWith(WalletBackendEncryptionKeyMismatchException::class) {
            client2.signInWithGoogle(
                nonce = client2Nonce,
                googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                    nonce = client2Nonce,
                    id = fooUser.id
                ),
                signedInUser = fooUser,
                walletBackendEncryptionKey = fooEncryptionKeyDifferent,
                resetSharedData = false
            )
        }

        // This is an unusual case but can happen if the shared encryption key stored in Google
        // Drive (for signing in with Google) gets corrupted. There is no good way to recover
        // here except to tell the user "Encryption key isn't working. Would you like to clear the
        // data and start over fresh? All passes synced to other devices will be deleted" and
        // if the user does this, other clients will fail to decrypt the new data and thus
        // end up signing themselves out...
        //
        // Test this.
        //
        // Also see the "Corrupt encryption key in Google Drive" button in Developer Settings which
        // does the same for testing the UI side of this in the Wallet App.
        //
        val client2Nonce2 = client2.getNonce()
        client2.signInWithGoogle(
            nonce = client2Nonce2,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = client2Nonce2,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKeyDifferent,
            resetSharedData = true
        )

        assertFailsWith(
            exceptionClass = WalletBackendNotSignedInException::class,
            message = "User has been signed out because decryption failed"
        ) {
            client1.refreshSharedData()
        }
        assertFailsWith(WalletBackendNotSignedInException::class) {
            assertNull(client1.getSharedData())
        }
        assertNull(client1.signedInUser.value)
    }

    private suspend fun generateTestCert(): X509Cert {
        val now = Clock.System.now()

        val testCertKey = AsymmetricKey.ephemeral()
        val testCertValidFrom = (now - 1.days).truncateToWholeSeconds()
        val testCertValidUntil = (now + 2.days).truncateToWholeSeconds()
        val testCert = buildX509Cert(
            publicKey = testCertKey.publicKey,
            signingKey = testCertKey,
            serialNumber = ASN1Integer.fromRandom(128),
            subject = X500Name.fromName("CN=Root"),
            issuer = X500Name.fromName("CN=Root"),
            validFrom = testCertValidFrom,
            validUntil = testCertValidUntil,
        ) {
            setKeyUsage(setOf(X509KeyUsage.KEY_CERT_SIGN))
            setBasicConstraints(ca = true, pathLenConstraint = 1)
            includeSubjectKeyIdentifier()
            includeAuthorityKeyIdentifierAsSubjectKeyIdentifier()
        }
        return testCert
    }

    @Test
    fun testPublicData() = runTest {
        val testCert1 = generateTestCert()
        val testCert2 = generateTestCert()
        val testCert3 = generateTestCert()

        val serverConfiguration = TestConfiguration(buildJsonObject {
            putJsonObject("public_data") {
                put("version", "2026_0402_1229")
                putJsonArray("trusted_issuers") {
                    addJsonObject {
                        put("display_name", "Test Issuer")
                        put("test_only", false)
                        put("certificate", testCert1.toPem())
                    }
                }
                putJsonArray("trusted_readers") {
                    addJsonObject {
                        put("display_name", "Test Reader")
                        put("test_only", true)
                        put("certificate", testCert2.toPem())
                    }
                }
            }
        })

        val clientStorage = EphemeralStorage()
        val clientSecureArea = SoftwareSecureArea.create(clientStorage)
        val client = createWalletClientBase(
            clientStorage = clientStorage,
            clientSecureArea = clientSecureArea,
            serverConfiguration = serverConfiguration
        )

        val (publicData, newDataRetrieved) = client.getPublicData(
            checkWithWalletBackend = false
        )
        assertFalse(newDataRetrieved)

        // Check the data
        assertEquals(1, publicData.trustedIssuers.size)
        assertEquals("Test Issuer", publicData.trustedIssuers[0].metadata.displayName)
        assertEquals(false, publicData.trustedIssuers[0].metadata.testOnly)
        assertTrue(publicData.trustedIssuers[0] is TrustEntryX509Cert)
        assertEquals(testCert1, (publicData.trustedIssuers[0] as TrustEntryX509Cert).certificate)
        assertEquals(1, publicData.trustedReaders.size)
        assertEquals("Test Reader", publicData.trustedReaders[0].metadata.displayName)
        assertEquals(true, publicData.trustedReaders[0].metadata.testOnly)
        assertTrue(publicData.trustedReaders[0] is TrustEntryX509Cert)
        assertEquals(testCert2, (publicData.trustedReaders[0] as TrustEntryX509Cert).certificate)

        // Getting new data without pinging the server
        val (publicData2, newDataRetrieved2) = client.getPublicData(
            checkWithWalletBackend = false
        )
        assertFalse(newDataRetrieved2)
        assertEquals(publicData2, publicData)

        // Getting new data with _explicitly_ pinging the server .. since we didn't change the server
        // on the backend nothing changed
        val (publicData3, newDataRetrieved3) = client.getPublicData(
            checkWithWalletBackend = true
        )
        assertFalse(newDataRetrieved3)
        assertEquals(publicData3, publicData)

        // Change the data on the server...
        serverConfiguration.update(buildJsonObject {
            putJsonObject("public_data") {
                put("version", "2026_0402_1230")
                putJsonArray("trusted_issuers") {
                    addJsonObject {
                        put("display_name", "Test Issuer")
                        put("test_only", false)
                        put("certificate", testCert1.toPem())
                    }
                }
                putJsonArray("trusted_readers") {
                    addJsonObject {
                        put("display_name", "Test Reader")
                        put("test_only", true)
                        put("certificate", testCert2.toPem())
                    }
                    addJsonObject {
                        put("display_name", "Test Reader 2")
                        put("test_only", true)
                        put("display_icon_url", "https://www.multipaz.org/multipaz-logo-200x200.png")
                        put("privacy_policy_url", "https://tools.multipaz.org")
                        put("certificate", testCert3.toPem())
                    }
                }
            }
        })

        // Getting new data without _explicitly_ pinging the server .. we should see not see the new
        // version even if it's already on the server (b/c we didn't ping it)
        val (publicData4, newDataRetrieved4) = client.getPublicData(
            checkWithWalletBackend = false
        )
        assertFalse(newDataRetrieved4)
        assertEquals(publicData4, publicData)

        // Getting new data with _explicitly_ pinging the server .. we should see the new version
        val (publicData5, newDataRetrieved5) = client.getPublicData(
            checkWithWalletBackend = true
        )
        assertTrue(newDataRetrieved5)
        assertNotEquals(publicData5, publicData)

        // Check the new data
        assertEquals(2, publicData5.trustedReaders.size)
        assertEquals("Test Reader 2", publicData5.trustedReaders[1].metadata.displayName)
        assertEquals(true, publicData5.trustedReaders[1].metadata.testOnly)
        assertEquals("https://www.multipaz.org/multipaz-logo-200x200.png", publicData5.trustedReaders[1].metadata.displayIconUrl)
        assertEquals("https://tools.multipaz.org", publicData5.trustedReaders[1].metadata.privacyPolicyUrl)
        assertTrue(publicData5.trustedReaders[1] is TrustEntryX509Cert)
        assertEquals(testCert3, (publicData5.trustedReaders[1] as TrustEntryX509Cert).certificate)
    }

    @Test
    fun sharedDataMpzPass() = runTest {
        val pass1 = getPass1()
        val pass2 = getPass2()
        val pass3 = getPass3()

        val data0 = WalletClientSharedData()
        assertNull(data0.encodedMpzPasses)
        assertTrue(data0.getMpzPasses().isEmpty())

        val data1 = data0.addMpzPass(pass1)
        assertNotNull(data1.encodedMpzPasses)
        assertEquals(listOf(pass1), data1.getMpzPasses())

        val data2 = data1.addMpzPass(pass2)
        assertEquals(listOf(pass1, pass2), data2.getMpzPasses())

        val data3 = data2.addMpzPass(pass3)
        assertEquals(listOf(pass1, pass2, pass3), data3.getMpzPasses())

        val data4 = data3.addMpzPass(pass3)
        assertEquals(listOf(pass1, pass2, pass3, pass3), data4.getMpzPasses())

        val data5 = data4.removeMpzPass(pass2)
        assertEquals(listOf(pass1, pass3, pass3), data5.getMpzPasses())

        val data6 = data5.removeMpzPass(pass3)
        assertEquals(listOf(pass1), data6.getMpzPasses())

        val data7 = data6.removeMpzPass(pass2)
        assertEquals(listOf(pass1), data7.getMpzPasses())

        val data8 = data6.removeMpzPass(pass2)
        assertEquals(listOf(pass1), data8.getMpzPasses())

        val data9 = data8.removeMpzPass(pass1)
        assertNull(data9.encodedMpzPasses)
        assertEquals(listOf(), data9.getMpzPasses())
    }

    @Test
    fun sharedDataProvisionedDocument() = runTest {
        val doc1 = getProvisionedDocument1()
        val doc2 = getProvisionedDocument2()

        val data0 = WalletClientSharedData()
        assertNull(data0.provisionedDocuments)
        assertTrue(data0.provisionedDocuments.orEmpty().isEmpty())

        val data1 = data0.addProvisionedDocument(doc1)
        assertNotNull(data1.provisionedDocuments)
        assertEquals(listOf(doc1), data1.provisionedDocuments)

        val data2 = data1.addProvisionedDocument(doc2)
        assertEquals(listOf(doc1, doc2), data2.provisionedDocuments)

        val data3 = data2.removeProvisionedDocument(doc1)
        assertEquals(listOf(doc2), data3.provisionedDocuments)

        val data4 = data3.removeProvisionedDocument(doc2)
        assertNull(data4.provisionedDocuments)
        assertTrue(data4.provisionedDocuments.orEmpty().isEmpty())
    }

    @Test
    fun testProvisionedDocumentWithCardArt() {
        val doc = WalletClientProvisionedDocumentOpenID4VCI(
            identifier = "id1",
            cardArt = null,
            displayName = "Document 1",
            typeDisplayName = "Type 1",
            url = "https://example.com/issuer",
            credentialId = "cred1"
        )
        assertNull(doc.cardArt)
        val newCardArt = ByteString(1, 2, 3, 4)
        val updatedDoc = doc.withCardArt(newCardArt)
        assertEquals(newCardArt, updatedDoc.cardArt)
        assertEquals(doc.identifier, updatedDoc.identifier)
        assertEquals(doc.displayName, updatedDoc.displayName)
        assertEquals(doc.typeDisplayName, updatedDoc.typeDisplayName)
        assertEquals(doc.url, updatedDoc.url)
        assertEquals(doc.credentialId, updatedDoc.credentialId)

        val docCleared = updatedDoc.withCardArt(null)
        assertNull(docCleared.cardArt)
    }

    @Test
    fun testDocumentStoreSyncProvisionedDocuments() = runTest {
        val doc1 = getProvisionedDocument1()
        val doc2 = getProvisionedDocument2()

        val storage = EphemeralStorage()
        val softwareSecureArea = SoftwareSecureArea.create(storage)
        val secureAreaRepository = SecureAreaRepository.Builder()
            .add(softwareSecureArea)
            .build()

        val fooUser = WalletClientSignedInUser(
            id = "foo@gmail.com",
            displayName = "Foo Bar",
            profilePicture = ByteString(4, 5, 6)
        )
        val fooEncryptionKey = ByteString(Random.nextBytes(32))

        // Sign in on the first device ...
        val client1Storage = EphemeralStorage()
        val client1SecureArea = SoftwareSecureArea.create(client1Storage)
        val client1 = createWalletClientBase(client1Storage, client1SecureArea)
        val client1Nonce = client1.getNonce()
        client1.signInWithGoogle(
            nonce = client1Nonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = client1Nonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )
        val client1DocumentStore = buildDocumentStore(
            storage = client1Storage,
            secureAreaRepository = secureAreaRepository,
        ) {}
        assertEquals(fooUser, client1.signedInUser.value)
        assertEquals(0, client1DocumentStore.listDocuments().size)

        // Add a provisioned document and add that to SharedData (source of truth)
        client1.setSharedData(client1.sharedData.value!!.addProvisionedDocument(doc1))
        client1DocumentStore.syncWithSharedData(
            sharedData = client1.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless"
        )
        assertNotNull(client1DocumentStore.listDocuments().find { it.provisionedDocumentIdentifier == doc1.identifier })

        // Now simulate signing in from another device and check we get the same data
        val client2Storage = EphemeralStorage()
        val client2SecureArea = SoftwareSecureArea.create(client2Storage)
        val client2 = createWalletClientBase(client2Storage, client2SecureArea)
        val client2Nonce = client2.getNonce()
        client2.signInWithGoogle(
            nonce = client2Nonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = client2Nonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )
        val client2DocumentStore = buildDocumentStore(
            storage = client2Storage,
            secureAreaRepository = secureAreaRepository,
        ) {}
        assertEquals(fooUser, client2.signedInUser.value)
        assertEquals(0, client2DocumentStore.listDocuments().size)
        client2DocumentStore.syncWithSharedData(
            sharedData = client2.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless"
        )
        assertNotNull(client2DocumentStore.listDocuments().find { it.provisionedDocumentIdentifier == doc1.identifier })

        // Add doc2 to client2 ...
        client2.setSharedData(client2.sharedData.value!!.addProvisionedDocument(doc2))
        client2DocumentStore.syncWithSharedData(
            sharedData = client2.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless"
        )
        // ... check it's updated on client1
        assertEquals(1, client1DocumentStore.listDocuments().size)
        assertTrue(client1.refreshSharedData())
        client1DocumentStore.syncWithSharedData(
            sharedData = client1.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless"
        )
        assertEquals(2, client1DocumentStore.listDocuments().size)
        assertNotNull(client1DocumentStore.listDocuments().find { it.provisionedDocumentIdentifier == doc1.identifier })
        assertNotNull(client1DocumentStore.listDocuments().find { it.provisionedDocumentIdentifier == doc2.identifier })

        // Delete doc2 on client2 ...
        client2.setSharedData(client2.sharedData.value!!.removeProvisionedDocument(doc2))
        assertNotNull(client2DocumentStore.listDocuments().find { it.provisionedDocumentIdentifier == doc2.identifier })
        client2DocumentStore.syncWithSharedData(
            sharedData = client2.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless"
        )
        assertNull(client2DocumentStore.listDocuments().find { it.provisionedDocumentIdentifier == doc2.identifier })
        // ... check that it's deleted on client1
        assertTrue(client1.refreshSharedData())
        assertNotNull(client1DocumentStore.listDocuments().find { it.provisionedDocumentIdentifier == doc2.identifier })
        client1DocumentStore.syncWithSharedData(
            sharedData = client1.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless"
        )
        assertNull(client1DocumentStore.listDocuments().find { it.provisionedDocumentIdentifier == doc2.identifier })
    }

    @Test
    fun testDocumentStoreSyncMpzPass() = runTest {
        val pass1 = getPass1()
        val pass2 = getPass2()
        val pass1v2 = getPass1v2()

        val storage = EphemeralStorage()
        val softwareSecureArea = SoftwareSecureArea.create(storage)
        val secureAreaRepository = SecureAreaRepository.Builder()
            .add(softwareSecureArea)
            .build()

        val fooUser = WalletClientSignedInUser(
            id = "foo@gmail.com",
            displayName = "Foo Bar",
            profilePicture = ByteString(4, 5, 6)
        )
        val fooEncryptionKey = ByteString(Random.nextBytes(32))

        // Sign in on the first device ...
        val client1Storage = EphemeralStorage()
        val client1SecureArea = SoftwareSecureArea.create(client1Storage)
        val client1 = createWalletClientBase(client1Storage, client1SecureArea)
        val client1Nonce = client1.getNonce()
        client1.signInWithGoogle(
            nonce = client1Nonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = client1Nonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )
        val client1DocumentStore = buildDocumentStore(
            storage = client1Storage,
            secureAreaRepository = secureAreaRepository,
        ) {}
        assertEquals(fooUser, client1.signedInUser.value)
        assertEquals(0, client1DocumentStore.listDocuments().size)
        // ... and import a pass and add that pass to SharedData (source of truth)
        client1.setSharedData(client1.sharedData.value!!.addMpzPass(pass1))
        client1DocumentStore.syncWithSharedData(
            sharedData = client1.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless"
        )
        assertNotNull(client1DocumentStore.listDocuments().find { it.mpzPassId == pass1.uniqueId }?.mpzPassData)

        // Now simulate signing in from another device and check we get the same data
        val client2Storage = EphemeralStorage()
        val client2SecureArea = SoftwareSecureArea.create(client2Storage)
        val client2 = createWalletClientBase(client2Storage, client2SecureArea)
        val client2Nonce = client2.getNonce()
        client2.signInWithGoogle(
            nonce = client2Nonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = client2Nonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )
        val client2DocumentStore = buildDocumentStore(
            storage = client2Storage,
            secureAreaRepository = secureAreaRepository,
        ) {}
        assertEquals(fooUser, client2.signedInUser.value)
        assertEquals(0, client2DocumentStore.listDocuments().size)
        client2DocumentStore.syncWithSharedData(
            sharedData = client2.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless"
        )
        assertNotNull(client2DocumentStore.listDocuments().find { it.mpzPassId == pass1.uniqueId }?.mpzPassData)

        // Add pass2 to client2 ...
        client2.setSharedData(client2.sharedData.value!!.addMpzPass(pass2))
        client2DocumentStore.syncWithSharedData(
            sharedData = client2.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless"
        )
        // ... check it's updated on client1
        assertEquals(1, client1DocumentStore.listDocuments().size)
        assertTrue(client1.refreshSharedData())
        client1DocumentStore.syncWithSharedData(
            sharedData = client1.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless"
        )
        assertEquals(2, client1DocumentStore.listDocuments().size)
        assertNotNull(client1DocumentStore.listDocuments().find { it.mpzPassId == pass1.uniqueId }?.mpzPassData)
        assertNotNull(client1DocumentStore.listDocuments().find { it.mpzPassId == pass2.uniqueId }?.mpzPassData)

        // Update pass1 on client1 to v2 ...
        client1.setSharedData(client1.sharedData.value!!.removeMpzPass(pass1).addMpzPass(pass1v2))
        client1DocumentStore.syncWithSharedData(
            sharedData = client1.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless"
        )
        assertNotNull(client1DocumentStore.listDocuments().find {
            it.mpzPassId == pass1v2.uniqueId && it.mpzPassVersion == pass1v2.version && it.mpzPassData != null
        })
        // ... check it's updated on client2
        assertNotNull(client2DocumentStore.listDocuments().find {
            it.mpzPassId == pass1.uniqueId && it.mpzPassVersion == pass1.version
        })
        assertTrue(client2.refreshSharedData())
        client2DocumentStore.syncWithSharedData(
            sharedData = client2.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless"
        )
        assertNotNull(client2DocumentStore.listDocuments().find {
            it.mpzPassId == pass1v2.uniqueId && it.mpzPassVersion == pass1v2.version && it.mpzPassData != null
        })

        // Delete pass2 on client2 ...
        client2.setSharedData(client2.sharedData.value!!.removeMpzPass(pass2))
        assertNotNull(client2DocumentStore.listDocuments().find { it.mpzPassId == pass2.uniqueId })
        client2DocumentStore.syncWithSharedData(
            sharedData = client2.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless"
        )
        assertNull(client2DocumentStore.listDocuments().find { it.mpzPassId == pass2.uniqueId })
        // ... check that it's deleted on client1
        assertTrue(client1.refreshSharedData())
        assertNotNull(client1DocumentStore.listDocuments().find { it.mpzPassId == pass2.uniqueId })
        client1DocumentStore.syncWithSharedData(
            sharedData = client1.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless"
        )
        assertNull(client1DocumentStore.listDocuments().find { it.mpzPassId == pass2.uniqueId })
    }

    @Test
    fun testSyncWithSharedDataCorruptPassAutoRemoval() = runTest {
        val pass1 = getPass1()
        val corruptPass = MpzPass(
            uniqueId = "corrupt_pass",
            version = 1,
            updateUrl = null,
            name = null,
            typeName = null,
            cardArt = null,
            isoMdoc = emptyList(),
            sdJwtVc = listOf(
                MpzPassSdJwtVc(
                    vct = "urn:eudi:pid:de:1",
                    deviceKeyPrivate = Crypto.createEcPrivateKey(EcCurve.P256),
                    compactSerialization = "invalid_jwt_payload"
                )
            )
        )

        val storage = EphemeralStorage()
        val softwareSecureArea = SoftwareSecureArea.create(storage)
        val secureAreaRepository = SecureAreaRepository.Builder()
            .add(softwareSecureArea)
            .build()

        val fooUser = WalletClientSignedInUser(
            id = "foo@gmail.com",
            displayName = "Foo Bar",
            profilePicture = ByteString(4, 5, 6)
        )
        val fooEncryptionKey = ByteString(Random.nextBytes(32))

        val clientStorage = EphemeralStorage()
        val clientSecureArea = SoftwareSecureArea.create(clientStorage)
        val client = createWalletClientBase(clientStorage, clientSecureArea)
        val clientNonce = client.getNonce()
        client.signInWithGoogle(
            nonce = clientNonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = clientNonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )
        val documentStore = buildDocumentStore(
            storage = clientStorage,
            secureAreaRepository = secureAreaRepository,
        ) {}

        // Add both a valid pass and a corrupt pass to backend shared data
        client.setSharedData(
            client.sharedData.value!!
                .addMpzPass(pass1)
                .addMpzPass(corruptPass)
        )

        assertEquals(2, client.sharedData.value!!.getMpzPasses().size)

        // Sync with shared data passing walletClient for auto-removal of bad passes
        documentStore.syncWithSharedData(
            sharedData = client.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless",
            walletClient = client,
        )

        // Valid pass imported successfully
        assertNotNull(documentStore.listDocuments().find { it.mpzPassId == pass1.uniqueId })
        // Corrupt pass failed import and was auto-removed from shared data on backend
        assertNull(documentStore.listDocuments().find { it.mpzPassId == corruptPass.uniqueId })
        val updatedPasses = client.sharedData.value!!.getMpzPasses()
        assertEquals(1, updatedPasses.size)
        assertEquals(pass1.uniqueId, updatedPasses.first().uniqueId)
    }

    @Test
    fun testSyncWithSharedDataCorruptProvisionedDocumentAutoRemoval() = runTest {
        val validDoc = getProvisionedDocument1()
        val corruptDoc = getProvisionedDocument2()

        val storage = EphemeralStorage()
        val softwareSecureArea = SoftwareSecureArea.create(storage)
        val secureAreaRepository = SecureAreaRepository.Builder()
            .add(softwareSecureArea)
            .build()

        val fooUser = WalletClientSignedInUser(
            id = "foo@gmail.com",
            displayName = "Foo Bar",
            profilePicture = ByteString(4, 5, 6)
        )
        val fooEncryptionKey = ByteString(Random.nextBytes(32))

        val clientStorage = EphemeralStorage()
        val clientSecureArea = SoftwareSecureArea.create(clientStorage)
        val client = createWalletClientBase(clientStorage, clientSecureArea)
        val clientNonce = client.getNonce()
        client.signInWithGoogle(
            nonce = clientNonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = clientNonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )

        val failingStorage = object : Storage by clientStorage {
            override suspend fun getTable(spec: StorageTableSpec): StorageTable {
                val table = clientStorage.getTable(spec)
                return object : StorageTable by table {
                    override suspend fun insert(
                        key: String?,
                        data: ByteString,
                        partitionId: String?,
                        expiration: kotlin.time.Instant
                    ): String {
                        if (spec.name == "Documents" && key == null) {
                            if (table.enumerate(partitionId).size >= 1) {
                                throw IllegalStateException("Simulated document creation failure for corrupt provisioned document")
                            }
                        }
                        return table.insert(key, data, partitionId, expiration)
                    }
                }
            }
        }

        val documentStore = buildDocumentStore(
            storage = failingStorage,
            secureAreaRepository = secureAreaRepository,
        ) {}

        // Add validDoc and corruptDoc to backend shared data
        client.setSharedData(
            client.sharedData.value!!
                .addProvisionedDocument(validDoc)
                .addProvisionedDocument(corruptDoc)
        )

        assertEquals(2, client.sharedData.value!!.provisionedDocuments?.size)

        // Sync with shared data passing walletClient for auto-removal of bad provisioned documents
        documentStore.syncWithSharedData(
            sharedData = client.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless",
            walletClient = client,
        )

        // validDoc was created successfully in DocumentStore
        assertNotNull(documentStore.listDocuments().find { it.provisionedDocumentIdentifier == validDoc.identifier })
        // corruptDoc failed creation and was auto-removed from backend shared data
        val updatedDocs = client.sharedData.value!!.provisionedDocuments
        assertEquals(1, updatedDocs?.size)
        assertEquals(validDoc.identifier, updatedDocs?.first()?.identifier)
    }

    @Test
    fun testReaderKeysHappyPath() = runTest {
        val readerKeyTestData = ReaderKeyTestData()
        val clientStorage = EphemeralStorage()
        val clientSecureArea = SoftwareSecureArea.create(clientStorage)
        val client = createWalletClientBase(clientStorage, clientSecureArea, readerKeyTestData = readerKeyTestData)

        val (_, certChain) = client.getReaderKey(atTime = readerKeyTestData.currentTime)
        certChain.validate(validateAt = readerKeyTestData.currentTime)
        assertEquals(1, certChain.certificates.size)

        assertEquals(1, readerKeyTestData.certifyKeysNumCalled)

        // Check validity dates, taking into account the jitter the server injects.
        val readerCert = certChain.certificates[0]
        assertTrue(readerCert.validityNotBefore <= readerKeyTestData.currentTime)
        assertTrue(readerCert.validityNotBefore >= readerKeyTestData.currentTime - 12.hours)
        assertTrue(readerCert.validityNotAfter >= readerKeyTestData.currentTime + 30.days)
        assertTrue(readerCert.validityNotAfter <= readerKeyTestData.currentTime + 30.days + 12.hours)

        // Use up just enough keys to cause an RPC for replenishing on the call following the next call
        repeat(5) {
            val (keyInfo, _) = client.getReaderKey(atTime = readerKeyTestData.currentTime)
            client.markReaderKeyAsUsed(keyInfo)
        }

        assertEquals(1, readerKeyTestData.certifyKeysNumCalled)
        val (keyInfo, _) = client.getReaderKey(atTime = readerKeyTestData.currentTime)
        assertEquals(2, readerKeyTestData.certifyKeysNumCalled)
    }

    @Test
    fun testReaderKeysReplenish() = runTest {
        val readerKeyTestData = ReaderKeyTestData()
        val clientStorage = EphemeralStorage()
        val clientSecureArea = SoftwareSecureArea.create(clientStorage)
        val client = createWalletClientBase(clientStorage, clientSecureArea, readerKeyTestData = readerKeyTestData)

        // First call should cause 1 RPCs
        val (_, _) = client.getReaderKey(atTime = readerKeyTestData.currentTime)
        assertEquals(1, readerKeyTestData.certifyKeysNumCalled)

        // Unless we use the key, it won't get replenished, so check getKey() can be called 100 times
        // without causing any additional RPCs.
        repeat(100) { client.getReaderKey(atTime = readerKeyTestData.currentTime) }
        assertEquals(1, readerKeyTestData.certifyKeysNumCalled)

        // Now use up 5 keys, and make sure we saw different keys everytime. Because we only
        // replenish when we fall below 50% this means no additional RPC is done. Check this.
        val seenAliases = mutableSetOf<String>()
        repeat(5) {
            val (keyInfo, _) = client.getReaderKey(atTime = readerKeyTestData.currentTime)
            client.markReaderKeyAsUsed(keyInfo)
            seenAliases.add(keyInfo.alias)
        }
        assertEquals(5, seenAliases.size)
        assertEquals(1, readerKeyTestData.certifyKeysNumCalled)

        // Next time we'll use a key it'll cause RPC to replenish. Check this.
        val (keyInfo, _) = client.getReaderKey(atTime = readerKeyTestData.currentTime)
        client.markReaderKeyAsUsed(keyInfo)
        assertEquals(2, readerKeyTestData.certifyKeysNumCalled)

        // Check replenishing works ad infinitum (example: 100 uses) and we only do RPCs once half empty.
        seenAliases.clear()
        repeat(100) {
            val (keyInfo, _) = client.getReaderKey(atTime = readerKeyTestData.currentTime)
            client.markReaderKeyAsUsed(keyInfo)
            seenAliases.add(keyInfo.alias)
        }
        assertEquals(100, seenAliases.size)
        assertEquals(22, readerKeyTestData.certifyKeysNumCalled)
    }

    @Test
    fun testReaderKeysExpiration() = runTest {
        val readerKeyTestData = ReaderKeyTestData()
        val clientStorage = EphemeralStorage()
        val clientSecureArea = SoftwareSecureArea.create(clientStorage)
        val client = createWalletClientBase(clientStorage, clientSecureArea, readerKeyTestData = readerKeyTestData)

        // First call should cause 1 RPC
        val (_, _) = client.getReaderKey(atTime = readerKeyTestData.currentTime)
        assertEquals(1, readerKeyTestData.certifyKeysNumCalled)

        // Advance the time to 15 days past, should not cause RPC.
        readerKeyTestData.currentTime += 15.days
        val (_, _) = client.getReaderKey(atTime = readerKeyTestData.currentTime)
        assertEquals(1, readerKeyTestData.certifyKeysNumCalled)

        // Another 6 days to bring us to 21 days. This will cause 1 RPCs since all keys will be
        // replaced after two thirds of 30 days which is 20 days.
        readerKeyTestData.currentTime += 6.days
        val (_, certChain) = client.getReaderKey(atTime = readerKeyTestData.currentTime)
        assertEquals(2, readerKeyTestData.certifyKeysNumCalled)
        certChain.validate(validateAt = readerKeyTestData.currentTime)
        assertEquals(1, certChain.certificates.size)

        // Check validity dates, taking into account the jitter the server injects.
        val readerCert = certChain.certificates[0]
        assertTrue(readerCert.validityNotBefore <= readerKeyTestData.currentTime)
        assertTrue(readerCert.validityNotBefore >= readerKeyTestData.currentTime - 12.hours)
        assertTrue(readerCert.validityNotAfter >= readerKeyTestData.currentTime + 30.days)
        assertTrue(readerCert.validityNotAfter <= readerKeyTestData.currentTime + 30.days + 12.hours)
    }

    @Test
    fun testReaderKeysNoInternetConnectivity() = runTest {
        val readerKeyTestData = ReaderKeyTestData()
        val clientStorage = EphemeralStorage()
        val clientSecureArea = SoftwareSecureArea.create(clientStorage)
        val client = createWalletClientBase(clientStorage, clientSecureArea, readerKeyTestData = readerKeyTestData)

        // First call should cause the usual 4 RPCs
        val (_, _) = client.getReaderKey(atTime = readerKeyTestData.currentTime)
        assertEquals(1, readerKeyTestData.certifyKeysNumCalled)

        // Now simulate not having Internet connectivity and use up all keys. This should work.
        readerKeyTestData.disableCertifyKeys = true
        val seenAliases = mutableSetOf<String>()
        repeat(10) {
            val (keyInfo, _) = client.getReaderKey(atTime = readerKeyTestData.currentTime)
            client.markReaderKeyAsUsed(keyInfo)
            seenAliases.add(keyInfo.alias)
        }
        assertEquals(10, seenAliases.size)
        assertEquals(1, readerKeyTestData.certifyKeysNumCalled)

        // Because we want verifications to keep working even if there is no connectivity
        // to the reader backend, we leave a single key around for reuse.
        //
        // This means that if we get another key it'll be the one we just used. Consequently,
        // `seenAliases` set will not grow. Check this.
        repeat(10) {
            val (keyInfo, _) = client.getReaderKey(atTime = readerKeyTestData.currentTime)
            client.markReaderKeyAsUsed(keyInfo)
            seenAliases.add(keyInfo.alias)
        }
        assertEquals(10, seenAliases.size)

        // If we advance the clock so even this single key isn't valid anymore, getKey()
        // will stop working, though.
        readerKeyTestData.currentTime += 31.days
        try {
            client.getReaderKey(atTime = readerKeyTestData.currentTime)
            fail("Expected getKey() to fail")
        } catch (_: IllegalStateException) {
            // expected path
        }

        // If we turn Internet connectivity back on, we'll get fresh never-used keys.
        readerKeyTestData.disableCertifyKeys = false
        repeat(10) {
            val (keyInfo, _) = client.getReaderKey(atTime = readerKeyTestData.currentTime)
            client.markReaderKeyAsUsed(keyInfo)
            seenAliases.add(keyInfo.alias)
        }
        assertEquals(20, seenAliases.size)
    }

    @Test
    fun testReaderKeysStaleKeyInSecureArea() = runTest {
        val readerKeyTestData = ReaderKeyTestData()
        val clientStorage = EphemeralStorage()
        val clientSecureArea = SoftwareSecureArea.create(clientStorage)
        val client = createWalletClientBase(clientStorage, clientSecureArea, readerKeyTestData = readerKeyTestData)

        // Get a key to ensure keys are created
        val (keyInfo, _) = client.getReaderKey(atTime = readerKeyTestData.currentTime)

        // Delete the key directly in SecureArea to simulate a missing key alias in SecureArea
        clientSecureArea.deleteKey(keyInfo.alias)

        // Calling getReaderKey() should clean up the stale key entry and return a valid key
        val (newKeyInfo, _) = client.getReaderKey(atTime = readerKeyTestData.currentTime)
        assertNotEquals(keyInfo.alias, newKeyInfo.alias)
    }

    @Test
    fun testSyncWithSharedData_appliesInitialPreconsentSetting_neverRequireConsent() = runTest {
        val storage = EphemeralStorage()
        val secureArea = SoftwareSecureArea.create(storage)
        val secureAreaRepository = SecureAreaRepository.Builder().add(secureArea).build()
        val client = createWalletClientBase(storage, secureArea)
        val documentStore = buildDocumentStore(
            storage = storage,
            secureAreaRepository = secureAreaRepository,
        ) {}

        val doc1 = getProvisionedDocument1()
        val sharedData = WalletClientSharedData(
            provisionedDocuments = listOf(doc1)
        )

        documentStore.syncWithSharedData(
            sharedData = sharedData,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless",
            walletClient = client,
            initialPreconsentSetting = DocumentPreconsentSetting.NeverRequireConsent
        )

        val doc = documentStore.listDocuments().find { it.provisionedDocumentIdentifier == doc1.identifier }
        assertNotNull(doc)
        assertEquals(DocumentPreconsentSetting.NeverRequireConsent, doc.preconsentSetting)
    }

    @Test
    fun testSyncWithSharedData_appliesInitialPreconsentSetting_alwaysRequireConsent() = runTest {
        val storage = EphemeralStorage()
        val secureArea = SoftwareSecureArea.create(storage)
        val secureAreaRepository = SecureAreaRepository.Builder().add(secureArea).build()
        val client = createWalletClientBase(storage, secureArea)
        val documentStore = buildDocumentStore(
            storage = storage,
            secureAreaRepository = secureAreaRepository,
        ) {}

        val doc1 = getProvisionedDocument1()
        val sharedData = WalletClientSharedData(
            provisionedDocuments = listOf(doc1)
        )

        documentStore.syncWithSharedData(
            sharedData = sharedData,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless",
            walletClient = client,
            initialPreconsentSetting = DocumentPreconsentSetting.AlwaysRequireConsent
        )

        val doc = documentStore.listDocuments().find { it.provisionedDocumentIdentifier == doc1.identifier }
        assertNotNull(doc)
        assertEquals(DocumentPreconsentSetting.AlwaysRequireConsent, doc.preconsentSetting)
    }

    @Test
    fun testSyncWithSharedData_preservesExistingPreconsentSetting() = runTest {
        val storage = EphemeralStorage()
        val secureArea = SoftwareSecureArea.create(storage)
        val secureAreaRepository = SecureAreaRepository.Builder().add(secureArea).build()
        val client = createWalletClientBase(storage, secureArea)
        val documentStore = buildDocumentStore(
            storage = storage,
            secureAreaRepository = secureAreaRepository,
        ) {}

        val doc1 = getProvisionedDocument1()
        val sharedData = WalletClientSharedData(
            provisionedDocuments = listOf(doc1)
        )

        // Initial sync with NeverRequireConsent
        documentStore.syncWithSharedData(
            sharedData = sharedData,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless",
            walletClient = client,
            initialPreconsentSetting = DocumentPreconsentSetting.NeverRequireConsent
        )

        val doc = documentStore.listDocuments().find { it.provisionedDocumentIdentifier == doc1.identifier }!!
        assertEquals(DocumentPreconsentSetting.NeverRequireConsent, doc.preconsentSetting)

        // User explicitly changes setting to AlwaysRequireConsent
        doc.setPreconsentSetting(DocumentPreconsentSetting.AlwaysRequireConsent)
        assertEquals(DocumentPreconsentSetting.AlwaysRequireConsent, doc.preconsentSetting)

        // Subsequent sync with NeverRequireConsent default should NOT overwrite existing setting
        documentStore.syncWithSharedData(
            sharedData = sharedData,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless",
            walletClient = client,
            initialPreconsentSetting = DocumentPreconsentSetting.NeverRequireConsent
        )

        val docAfterSync = documentStore.listDocuments().find { it.provisionedDocumentIdentifier == doc1.identifier }!!
        assertEquals(DocumentPreconsentSetting.AlwaysRequireConsent, docAfterSync.preconsentSetting)
    }

    @Test
    fun testSyncWithSharedData_appliesInitialPreconsentSettingToMpzPass() = runTest {
        val storage = EphemeralStorage()
        val secureArea = SoftwareSecureArea.create(storage)
        val secureAreaRepository = SecureAreaRepository.Builder().add(secureArea).build()
        val client = createWalletClientBase(storage, secureArea)
        val documentStore = buildDocumentStore(
            storage = storage,
            secureAreaRepository = secureAreaRepository,
        ) {}

        val pass1 = createPass("pass1", 1)
        val sharedData = WalletClientSharedData().addMpzPass(pass1)

        documentStore.syncWithSharedData(
            sharedData = sharedData,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless",
            walletClient = client,
            initialPreconsentSetting = DocumentPreconsentSetting.NeverRequireConsent
        )

        val doc = documentStore.listDocuments().find { it.mpzPassId == pass1.uniqueId }
        assertNotNull(doc)
        assertEquals(DocumentPreconsentSetting.NeverRequireConsent, doc.preconsentSetting)
    }

    @Test
    fun testIsMpzPassShareable() = runTest {
        val storage = EphemeralStorage()
        val secureArea = SoftwareSecureArea.create(storage)
        val secureAreaRepository = SecureAreaRepository.Builder().add(secureArea).build()
        val client = createWalletClientBase(storage, secureArea)
        val documentStore = buildDocumentStore(
            storage = storage,
            secureAreaRepository = secureAreaRepository,
        ) {}

        val shareablePass = createPass("shareable_pass", 1, shareable = true)
        val nonShareablePass = createPass("non_shareable_pass", 1, shareable = false)
        val sharedData = WalletClientSharedData()
            .addMpzPass(shareablePass)
            .addMpzPass(nonShareablePass)

        documentStore.syncWithSharedData(
            sharedData = sharedData,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless",
            walletClient = client
        )

        val shareableDoc = documentStore.listDocuments().find { it.mpzPassId == shareablePass.uniqueId }
        assertNotNull(shareableDoc)
        assertTrue(shareableDoc.isMpzPassShareable)
        val decodedShareablePass = shareableDoc.getMpzPass()
        assertNotNull(decodedShareablePass)
        assertTrue(decodedShareablePass.shareable)

        val nonShareableDoc = documentStore.listDocuments().find { it.mpzPassId == nonShareablePass.uniqueId }
        assertNotNull(nonShareableDoc)
        assertFalse(nonShareableDoc.isMpzPassShareable)
        val decodedNonShareablePass = nonShareableDoc.getMpzPass()
        assertNotNull(decodedNonShareablePass)
        assertFalse(decodedNonShareablePass.shareable)

        // Non-MpzPass document
        val regularDoc = documentStore.createDocument(
            displayName = "Regular Document",
            typeDisplayName = "Doc"
        )
        assertFalse(regularDoc.isMpzPassShareable)
        assertNull(regularDoc.getMpzPass())
    }

    @Test
    fun testDocumentOrderMapping() = runTest {
        val storage = EphemeralStorage()
        val softwareSecureArea = SoftwareSecureArea.create(storage)
        val secureAreaRepository = SecureAreaRepository.Builder()
            .add(softwareSecureArea)
            .build()
        val documentStore = buildDocumentStore(
            storage = storage,
            secureAreaRepository = secureAreaRepository,
        ) {}

        val pass1 = getPass1()
        val passDoc = documentStore.importMpzPass(
            mpzPass = pass1,
            isoMdocDomain = "mdoc_software",
            sdJwtVcDomain = "sdjwt_software",
            keylessSdJwtVcDomain = "sdjwt_keyless"
        )

        val provDoc1 = getProvisionedDocument1()
        val provDoc = documentStore.createDocument(
            displayName = provDoc1.displayName,
            typeDisplayName = provDoc1.typeDisplayName
        )
        provDoc.setProvisionedDocumentIdentifier(provDoc1.identifier)

        val regularDoc = documentStore.createDocument(
            displayName = "Regular Document",
            typeDisplayName = "Regular"
        )

        // Test mapSharedDocumentOrderToLocal
        val sharedOrder = listOf(provDoc1.identifier, pass1.uniqueId, regularDoc.identifier, "unknown_doc")
        val mappedToLocal = documentStore.mapSharedDocumentOrderToLocal(sharedOrder)
        assertEquals(
            listOf(provDoc.identifier, passDoc.identifier, regularDoc.identifier, "unknown_doc"),
            mappedToLocal
        )

        // Test mapLocalDocumentOrderToShared
        val localOrder = listOf(regularDoc.identifier, provDoc.identifier, passDoc.identifier, "unmatched_id")
        val mappedToShared = documentStore.mapLocalDocumentOrderToShared(localOrder)
        assertEquals(
            listOf(regularDoc.identifier, provDoc1.identifier, pass1.uniqueId, "unmatched_id"),
            mappedToShared
        )
    }

    @Test
    fun testWalletClientSharedDataDocumentOrderHelpers() = runTest {
        val pass1 = getPass1()
        val pass2 = getPass2()
        val provDoc1 = getProvisionedDocument1()

        var sharedData = WalletClientSharedData()
        assertNull(sharedData.documentOrder)

        // Adding pass when documentOrder is null leaves documentOrder null
        sharedData = sharedData.addMpzPass(pass1)
        assertNull(sharedData.documentOrder)

        // Explicitly set documentOrder
        sharedData = sharedData.copy(documentOrder = listOf(pass1.uniqueId))
        assertEquals(listOf(pass1.uniqueId), sharedData.documentOrder)

        // Adding another pass appends to documentOrder
        sharedData = sharedData.addMpzPass(pass2)
        assertEquals(listOf(pass1.uniqueId, pass2.uniqueId), sharedData.documentOrder)

        // Adding duplicate pass does not duplicate in documentOrder
        sharedData = sharedData.addMpzPass(pass2)
        assertEquals(listOf(pass1.uniqueId, pass2.uniqueId), sharedData.documentOrder)

        // Adding provisioned document appends to documentOrder
        sharedData = sharedData.addProvisionedDocument(provDoc1)
        assertEquals(listOf(pass1.uniqueId, pass2.uniqueId, provDoc1.identifier), sharedData.documentOrder)

        // Removing pass1 removes it from documentOrder
        sharedData = sharedData.removeMpzPass(pass1)
        assertEquals(listOf(pass2.uniqueId, provDoc1.identifier), sharedData.documentOrder)

        // Removing provDoc1 removes it from documentOrder
        sharedData = sharedData.removeProvisionedDocument(provDoc1)
        assertEquals(listOf(pass2.uniqueId), sharedData.documentOrder)

        // Removing pass2 removes the last item and resets documentOrder to null
        sharedData = sharedData.removeMpzPass(pass2)
        assertNull(sharedData.documentOrder)

        // CBOR serialization / deserialization test
        val dataWithOrder = WalletClientSharedData(
            documentOrder = listOf("doc_b", "doc_a", "doc_c")
        )
        val encodedBytes = dataWithOrder.toCbor()
        val decoded = WalletClientSharedData.fromCbor(encodedBytes)
        assertEquals(listOf("doc_b", "doc_a", "doc_c"), decoded.documentOrder)
    }

    @Test
    fun testDocumentStoreSyncDocumentOrder() = runTest {
        val pass1 = getPass1()
        val pass2 = getPass2()
        val provDoc1 = getProvisionedDocument1()

        val storage = EphemeralStorage()
        val softwareSecureArea = SoftwareSecureArea.create(storage)
        val secureAreaRepository = SecureAreaRepository.Builder()
            .add(softwareSecureArea)
            .build()

        val fooUser = WalletClientSignedInUser(
            id = "foo@gmail.com",
            displayName = "Foo Bar",
            profilePicture = ByteString(4, 5, 6)
        )
        val fooEncryptionKey = ByteString(Random.nextBytes(32))

        // Device 1
        val client1Storage = EphemeralStorage()
        val client1SecureArea = SoftwareSecureArea.create(client1Storage)
        val client1 = createWalletClientBase(client1Storage, client1SecureArea)
        val client1Nonce = client1.getNonce()
        client1.signInWithGoogle(
            nonce = client1Nonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = client1Nonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )
        val client1DocumentStore = buildDocumentStore(
            storage = client1Storage,
            secureAreaRepository = secureAreaRepository,
        ) {}

        // Populate shared data on client1 with 3 documents and a specific order: [provDoc1, pass2, pass1]
        val initialOrder = listOf(provDoc1.identifier, pass2.uniqueId, pass1.uniqueId)
        client1.setSharedData(
            client1.sharedData.value!!
                .addMpzPass(pass1)
                .addMpzPass(pass2)
                .addProvisionedDocument(provDoc1)
                .copy(documentOrder = initialOrder)
        )

        var client1OrderReceived: List<String>? = null
        client1DocumentStore.syncWithSharedData(
            sharedData = client1.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless",
            onDocumentOrderChanged = { client1OrderReceived = it }
        )

        val client1ProvDoc = client1DocumentStore.listDocuments().find { it.provisionedDocumentIdentifier == provDoc1.identifier }!!
        val client1Pass1Doc = client1DocumentStore.listDocuments().find { it.mpzPassId == pass1.uniqueId }!!
        val client1Pass2Doc = client1DocumentStore.listDocuments().find { it.mpzPassId == pass2.uniqueId }!!

        assertEquals(
            listOf(client1ProvDoc.identifier, client1Pass2Doc.identifier, client1Pass1Doc.identifier),
            client1OrderReceived
        )

        // Device 2 signs in
        val client2Storage = EphemeralStorage()
        val client2SecureArea = SoftwareSecureArea.create(client2Storage)
        val client2 = createWalletClientBase(client2Storage, client2SecureArea)
        val client2Nonce = client2.getNonce()
        client2.signInWithGoogle(
            nonce = client2Nonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = client2Nonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )
        val client2DocumentStore = buildDocumentStore(
            storage = client2Storage,
            secureAreaRepository = secureAreaRepository,
        ) {}

        var client2OrderReceived: List<String>? = null
        client2DocumentStore.syncWithSharedData(
            sharedData = client2.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless",
            onDocumentOrderChanged = { client2OrderReceived = it }
        )

        val client2ProvDoc = client2DocumentStore.listDocuments().find { it.provisionedDocumentIdentifier == provDoc1.identifier }!!
        val client2Pass1Doc = client2DocumentStore.listDocuments().find { it.mpzPassId == pass1.uniqueId }!!
        val client2Pass2Doc = client2DocumentStore.listDocuments().find { it.mpzPassId == pass2.uniqueId }!!

        // Verify client2 received its own local document IDs in the expected shared order
        assertEquals(
            listOf(client2ProvDoc.identifier, client2Pass2Doc.identifier, client2Pass1Doc.identifier),
            client2OrderReceived
        )

        // Client 2 changes document order to: [pass1, provDoc1, pass2]
        val newLocalOrderClient2 = listOf(client2Pass1Doc.identifier, client2ProvDoc.identifier, client2Pass2Doc.identifier)
        val newSharedOrder = client2DocumentStore.mapLocalDocumentOrderToShared(newLocalOrderClient2)
        assertEquals(listOf(pass1.uniqueId, provDoc1.identifier, pass2.uniqueId), newSharedOrder)

        client2.setSharedData(client2.sharedData.value!!.copy(documentOrder = newSharedOrder))

        // Client 1 refreshes and syncs
        assertTrue(client1.refreshSharedData())
        var client1NewOrderReceived: List<String>? = null
        client1DocumentStore.syncWithSharedData(
            sharedData = client1.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless",
            onDocumentOrderChanged = { client1NewOrderReceived = it }
        )

        // Verify client1 received the updated order mapped to client1's local IDs
        assertEquals(
            listOf(client1Pass1Doc.identifier, client1ProvDoc.identifier, client1Pass2Doc.identifier),
            client1NewOrderReceived
        )
    }

    @Test
    fun testDeleteDocumentRemovesFromDocumentOrder() = runTest {
        val pass1 = getPass1()
        val provDoc1 = getProvisionedDocument1()

        val storage = EphemeralStorage()
        val softwareSecureArea = SoftwareSecureArea.create(storage)
        val secureAreaRepository = SecureAreaRepository.Builder()
            .add(softwareSecureArea)
            .build()

        val fooUser = WalletClientSignedInUser(
            id = "foo@gmail.com",
            displayName = "Foo Bar",
            profilePicture = ByteString(4, 5, 6)
        )
        val fooEncryptionKey = ByteString(Random.nextBytes(32))

        val clientStorage = EphemeralStorage()
        val clientSecureArea = SoftwareSecureArea.create(clientStorage)
        val client = createWalletClientBase(clientStorage, clientSecureArea)
        val clientNonce = client.getNonce()
        client.signInWithGoogle(
            nonce = clientNonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = clientNonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )
        val documentStore = buildDocumentStore(
            storage = clientStorage,
            secureAreaRepository = secureAreaRepository,
        ) {}

        // Add pass1 and provDoc1 with documentOrder = [pass1, provDoc1]
        client.setSharedData(
            client.sharedData.value!!
                .addMpzPass(pass1)
                .addProvisionedDocument(provDoc1)
                .copy(documentOrder = listOf(pass1.uniqueId, provDoc1.identifier))
        )

        documentStore.syncWithSharedData(
            sharedData = client.sharedData.value!!,
            mpzPassIsoMdocDomain = "mdoc_software",
            mpzPassSdJwtVcDomain = "sdjwt_software",
            mpzPassKeylessSdJwtVcDomain = "sdjwt_keyless",
        )

        val pass1Doc = documentStore.listDocuments().find { it.mpzPassId == pass1.uniqueId }!!
        val provDoc = documentStore.listDocuments().find { it.provisionedDocumentIdentifier == provDoc1.identifier }!!

        // Delete pass1 via deleteDocumentFromWalletBackend
        documentStore.deleteDocumentFromWalletBackend(pass1Doc, client)

        // Verify shared data documentOrder on backend only contains provDoc1
        assertEquals(listOf(provDoc1.identifier), client.sharedData.value!!.documentOrder)

        // Delete provDoc via deleteDocumentFromWalletBackend
        documentStore.deleteDocumentFromWalletBackend(provDoc, client)

        // Verify shared data documentOrder is now null (empty list becomes null)
        assertNull(client.sharedData.value!!.documentOrder)
    }

    @Test
    fun unsetupDocument() = runTest {
        val provDoc1 = getProvisionedDocument1()

        val storage = EphemeralStorage()
        val softwareSecureArea = SoftwareSecureArea.create(storage)
        val secureAreaRepository = SecureAreaRepository.Builder()
            .add(softwareSecureArea)
            .build()

        val fooUser = WalletClientSignedInUser(
            id = "foo@gmail.com",
            displayName = "Foo Bar",
            profilePicture = ByteString(4, 5, 6)
        )
        val fooEncryptionKey = ByteString(Random.nextBytes(32))

        val clientStorage = EphemeralStorage()
        val clientSecureArea = SoftwareSecureArea.create(clientStorage)
        val client = createWalletClientBase(clientStorage, clientSecureArea)
        val clientNonce = client.getNonce()
        client.signInWithGoogle(
            nonce = clientNonce,
            googleIdTokenString = TestWalletBackendImpl.buildTestGoogleIdTokenString(
                nonce = clientNonce,
                id = fooUser.id
            ),
            signedInUser = fooUser,
            walletBackendEncryptionKey = fooEncryptionKey,
            resetSharedData = false
        )
        val documentStore = buildDocumentStore(
            storage = clientStorage,
            secureAreaRepository = secureAreaRepository,
        ) {}

        // Add provDoc1 to shared data
        client.setSharedData(
            client.sharedData.value!!
                .addProvisionedDocument(provDoc1)
                .copy(documentOrder = listOf(provDoc1.identifier))
        )

        // Create a provisioned document locally (not a placeholder, setupNeeded = false)
        val provisionedDoc = documentStore.createDocument(
            displayName = provDoc1.displayName,
            typeDisplayName = provDoc1.typeDisplayName,
            cardArt = provDoc1.cardArt,
        )
        provisionedDoc.setProvisionedDocumentIdentifier(provDoc1.identifier)
        assertFalse(provisionedDoc.provisionedDocumentSetupNeeded)

        val oldDocId = provisionedDoc.identifier

        // Unsetup the document
        val placeholder = documentStore.unsetupDocument(provisionedDoc, client)

        // Verify the old document was deleted
        assertNull(documentStore.lookupDocument(oldDocId))

        // Verify the placeholder has setupNeeded = true and same identifier
        assertNotNull(documentStore.lookupDocument(placeholder.identifier))
        assertEquals(provDoc1.identifier, placeholder.provisionedDocumentIdentifier)
        assertTrue(placeholder.provisionedDocumentSetupNeeded)
        assertEquals(provDoc1.displayName, placeholder.displayName)
        assertEquals(provDoc1.typeDisplayName, placeholder.typeDisplayName)
        assertEquals(provDoc1.cardArt, placeholder.cardArt)

        // Verify shared data on backend remains intact
        assertNotNull(client.sharedData.value!!.provisionedDocuments?.find { it.identifier == provDoc1.identifier })
        assertEquals(listOf(provDoc1.identifier), client.sharedData.value!!.documentOrder)
    }

    @Test
    fun testIsSyncing() = runTest {
        val storage = EphemeralStorage()
        val softwareSecureArea = SoftwareSecureArea.create(storage)
        val secureAreaRepository = SecureAreaRepository.Builder()
            .add(softwareSecureArea)
            .build()
        val documentStore = buildDocumentStore(
            storage = storage,
            secureAreaRepository = secureAreaRepository,
        ) {}

        val pass1 = getPass1()
        val passDoc = documentStore.importMpzPass(
            mpzPass = pass1,
            isoMdocDomain = "mdoc_software",
            sdJwtVcDomain = "sdjwt_software",
            keylessSdJwtVcDomain = "sdjwt_keyless"
        )
        assertTrue(passDoc.isSyncing)

        val provDoc1 = getProvisionedDocument1()
        val provDoc = documentStore.createDocument(
            displayName = provDoc1.displayName,
            typeDisplayName = provDoc1.typeDisplayName
        )
        assertFalse(provDoc.isSyncing)
        provDoc.setProvisionedDocumentIdentifier(provDoc1.identifier)
        assertTrue(provDoc.isSyncing)

        val regularDoc = documentStore.createDocument(
            displayName = "Regular Document",
            typeDisplayName = "Regular"
        )
        assertFalse(regularDoc.isSyncing)
    }
}

private class TestConfiguration(
    initialJson: JsonObject
): Configuration {
    private var values = mutableMapOf<String, String>()

    init {
        applyJson(initialJson)
    }

    fun update(newJson: JsonObject) {
        applyJson(newJson)
    }

    private fun applyJson(json: JsonObject) {
        values.clear()
        for (entry in json) {
            val value = entry.value
            values[entry.key] = if (value is JsonPrimitive) {
                value.content
            } else {
                value.toString()
            }
        }
    }

    override fun getValue(key: String): String? = values[key]
}