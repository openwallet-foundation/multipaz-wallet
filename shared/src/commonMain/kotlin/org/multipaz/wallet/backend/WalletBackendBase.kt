package org.multipaz.wallet.backend

import kotlinx.io.bytestring.ByteString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.multipaz.asn1.ASN1Integer
import org.multipaz.cbor.annotation.CborSerializable
import org.multipaz.crypto.Algorithm
import org.multipaz.crypto.AsymmetricKey
import org.multipaz.crypto.Crypto
import org.multipaz.crypto.EcPrivateKey
import org.multipaz.crypto.X500Name
import org.multipaz.crypto.X509Cert
import org.multipaz.crypto.X509CertChain
import org.multipaz.mdoc.util.MdocUtil
import org.multipaz.rpc.backend.BackendEnvironment
import org.multipaz.rpc.backend.Configuration
import org.multipaz.rpc.backend.getTable
import org.multipaz.securearea.KeyAttestation
import org.multipaz.storage.NoRecordStorageException
import org.multipaz.storage.StorageTableSpec
import org.multipaz.trustmanagement.TrustEntry
import org.multipaz.trustmanagement.TrustEntryX509Cert
import org.multipaz.trustmanagement.TrustMetadata
import org.multipaz.util.Logger
import org.multipaz.util.fromBase64Url
import org.multipaz.util.toBase64Url
import org.multipaz.util.truncateToWholeSeconds
import org.multipaz.wallet.shared.BuildConfig
import org.multipaz.wallet.shared.ClientType
import org.multipaz.wallet.shared.CreateVerificationLinkResult
import org.multipaz.wallet.shared.CredentialIssuer
import org.multipaz.wallet.shared.CredentialIssuerOpenID4VCI
import org.multipaz.wallet.shared.CredentialIssuerSecureAreaType
import org.multipaz.wallet.shared.CredentialIssuerSettings
import org.multipaz.wallet.shared.CredentialIssuerSettingsAndroidKeySettings
import org.multipaz.wallet.shared.GetSharedDataResult
import org.multipaz.wallet.shared.GoogleTokens
import org.multipaz.wallet.shared.Session
import org.multipaz.wallet.shared.WalletBackend
import org.multipaz.wallet.shared.WalletBackendEncryptionKeyMismatchException
import org.multipaz.wallet.shared.WalletBackendIdTokenException
import org.multipaz.wallet.shared.WalletBackendNonceException
import org.multipaz.wallet.shared.WalletBackendNotSignedInException
import org.multipaz.wallet.shared.WalletBackendSharedDataTooLargeException
import org.multipaz.wallet.shared.WalletBackendVerificationLinkExpiredException
import org.multipaz.wallet.shared.WalletClientPublicData
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val TAG = "WalletBackendBase"

abstract class WalletBackendBase: WalletBackend {
    /**
     * Validates a Google ID token.
     *
     * @param googleIdTokenString the ID token from Google, encoded as a string.
     * @param expectedNonce the nonce to verify against if present in the ID token.
     * @throws WalletBackendIdTokenException if the ID token didn't verify
     * @return the user ID that was verified.
     */
    abstract suspend fun googleIdTokenVerifier(googleIdTokenString: String, expectedNonce: String): String

    /**
     * Exchanges an authorization code for tokens and validates the ID token.
     *
     * @param authorizationCode the authorization code from Google.
     * @param redirectUri the redirect URI used in the authorization request.
     * @param expectedNonce the nonce to verify against if present in the ID token.
     * @throws WalletBackendIdTokenException if the exchange fails or ID token didn't verify.
     * @return the user ID that was verified, and the access token.
     */
    abstract suspend fun googleCodeExchanger(authorizationCode: String, redirectUri: String, expectedNonce: String): Pair<String, String>

    /**
     * Gets the client instance identifier representing the remote caller.
     *
     * @return the client instance identifier.
     */
    abstract override suspend fun getClientId(): String

    open suspend fun getIpAddress(): String? = null

    override suspend fun getNonce(): String {
        val nonceTable = BackendEnvironment.getTable(nonceTableSpec)
        val nonce = Crypto.secureRandom.nextBytes(16).toBase64Url()
        nonceTable.insert(
            key = nonce,
            data = ByteString(),
            expiration = Clock.System.now() + NONCE_EXPIRATION_TIME
        )
        return nonce
    }

    private suspend fun consumeNonce(nonce: String) {
        val nonceTable = BackendEnvironment.getTable(nonceTableSpec)
        if (nonceTable.get(key = nonce) == null) {
            throw WalletBackendNonceException("Unknown or already used nonce")
        }
        nonceTable.delete(key = nonce)
    }

    override suspend fun signIn(
        nonce: String,
        googleIdTokenString: String,
        walletServerEncryptionKeySha256: ByteString,
        resetSharedData: Boolean,
        initialSharedData: ByteString,
        clientType: ClientType
    ) {
        consumeNonce(nonce)

        val googleUserId = googleIdTokenVerifier(googleIdTokenString, nonce)

        performSignInInternal(
            googleUserId = googleUserId,
            walletServerEncryptionKeySha256 = walletServerEncryptionKeySha256,
            resetSharedData = resetSharedData,
            initialSharedData = initialSharedData,
            clientType = clientType
        )
    }

    override suspend fun signInWithGoogleCode(
        nonce: String,
        authorizationCode: String,
        redirectUri: String,
        walletServerEncryptionKeySha256: ByteString,
        resetSharedData: Boolean,
        initialSharedData: ByteString,
        clientType: ClientType
    ): String {
        consumeNonce(nonce)

        val (googleUserId, accessToken) = googleCodeExchanger(authorizationCode, redirectUri, nonce)

        performSignInInternal(
            googleUserId = googleUserId,
            walletServerEncryptionKeySha256 = walletServerEncryptionKeySha256,
            resetSharedData = resetSharedData,
            initialSharedData = initialSharedData,
            clientType = clientType
        )
        return accessToken
    }

    override suspend fun exchangeCodeForTokens(
        nonce: String,
        authorizationCode: String,
        redirectUri: String
    ): GoogleTokens {
        val nonceTable = BackendEnvironment.getTable(nonceTableSpec)
        if (nonceTable.get(key = nonce) == null) {
            throw WalletBackendNonceException("Unknown nonce")
        }

        return exchangeCodeForTokensInternal(authorizationCode, redirectUri)
    }

    /**
     * Overridden in [WalletBackendImpl] to use [BuildConfig.BACKEND_CLIENT_SECRET].
     */
    open suspend fun exchangeCodeForTokensInternal(
        authorizationCode: String,
        redirectUri: String
    ): GoogleTokens {
        throw UnsupportedOperationException("Not implemented in base")
    }

    private suspend fun performSignInInternal(
        googleUserId: String,
        walletServerEncryptionKeySha256: ByteString,
        resetSharedData: Boolean,
        initialSharedData: ByteString,
        clientType: ClientType
    ) {
        val maxSizeBytes = BuildConfig.MAX_SHARED_DATA_BLOB_SIZE_KB * 1024
        if (initialSharedData.size > maxSizeBytes) {
            throw WalletBackendSharedDataTooLargeException(
                "Initial shared data size (${initialSharedData.size} bytes) exceeds maximum allowed size ($maxSizeBytes bytes)"
            )
        }
        val walletClient = loadRemoteWalletClient()
        val signedInUser = GoogleSignedInUser(
            id = googleUserId
        )
        // Could be the user is already signed in, silently ignore that since failing
        // here could cause bugs where the wallet client stays signed out because this
        // method fails.
        //
        if (walletClient.signedInUser != null) {
            Logger.w(
                TAG, "Client is already signed in with ${walletClient.signedInUser}" +
                        " - we're ignoring that and signing them in with $signedInUser"
            )
        }
        val newWalletClient = walletClient.copy(
            signedInUser = signedInUser,
            clientType = clientType
        )

        if (resetSharedData) {
            Logger.i(TAG, "As requested, deleting shared data for $signedInUser")
            deleteSharedData(
                sharedDataKey = signedInUser.sharedDataKey,
            )
        }

        // This here is to check that the client passed in the right walletServerEncryptionKeySha256
        val sharedData = loadOrCreateSharedData(
            sharedDataKey = signedInUser.sharedDataKey,
            walletServerEncryptionKeySha256 = walletServerEncryptionKeySha256,
            initialSharedData = initialSharedData
        )

        saveRemoteWalletClient(newWalletClient)
    }

    override suspend fun signOut() {
        val walletClient = loadRemoteWalletClient()
        if (walletClient.signedInUser == null) {
            throw WalletBackendNotSignedInException("User isn't signed in")
        }
        val newWalletClient = walletClient.copy(
            signedInUser = null
        )
        saveRemoteWalletClient(newWalletClient)
    }

    override suspend fun markAlive(clientDevice: String?, clientPlatform: String?) {
        val walletClient = loadRemoteWalletClient()
        val currentIp = getIpAddress()
        Logger.i(TAG, "markAlive ip:$currentIp walletClient.ip=${walletClient.ipAddress}")
        val updatedClient = walletClient.copy(
            clientDevice = clientDevice ?: walletClient.clientDevice,
            clientPlatform = clientPlatform ?: walletClient.clientPlatform,
            ipAddress = currentIp ?: walletClient.ipAddress
        )
        saveRemoteWalletClient(updatedClient)
    }

    /**
     * Looks up a human-readable location string from an IP address.
     *
     * Subclasses can override this method to perform IP-to-location resolution.
     *
     * @param ipAddress the IP address to look up, or `null`.
     * @param lang optional language code for location name localization, or `null`.
     * @return a human-readable location string, or `null` if unavailable.
     */
    open suspend fun lookupLocationFromIpAddress(ipAddress: String?, lang: String? = null): String? {
        return ipAddress
    }

    override suspend fun getSessions(lang: String?): List<Session> {
        val walletClient = loadRemoteWalletClient()
        val signedInUser = walletClient.signedInUser
            ?: throw WalletBackendNotSignedInException("User is not signed in")
        val userSharedDataKey = signedInUser.sharedDataKey

        val walletClientsTable = BackendEnvironment.getTable(walletClientsTableSpec)
        val allClients = walletClientsTable.enumerateWithData().map { (_, data) ->
            RemoteWalletClient.fromCbor(data.toByteArray())
        }

        return allClients
            .filter { it.signedInUser?.sharedDataKey == userSharedDataKey }
            .mapNotNull { client ->
                val clientType = client.clientType ?: return@mapNotNull null
                val lastSeenMillis = client.lastSeenMillis ?: return@mapNotNull null
                Session(
                    clientId = client.clientId,
                    clientType = clientType,
                    lastSeenMillis = lastSeenMillis,
                    location = lookupLocationFromIpAddress(client.ipAddress, lang),
                    clientDevice = client.clientDevice,
                    clientPlatform = client.clientPlatform
                )
            }
    }

    override suspend fun signOutSession(clientId: String) {
        val callingClient = loadRemoteWalletClient()
        val signedInUser = callingClient.signedInUser
            ?: throw WalletBackendNotSignedInException("User is not signed in")
        val callingUserSharedDataKey = signedInUser.sharedDataKey

        val walletClientsTable = BackendEnvironment.getTable(walletClientsTableSpec)
        val targetClientData = walletClientsTable.get(key = clientId) ?: return
        val targetClient = RemoteWalletClient.fromCbor(targetClientData.toByteArray())

        if (targetClient.signedInUser?.sharedDataKey == callingUserSharedDataKey) {
            val updatedTargetClient = targetClient.copy(signedInUser = null)
            walletClientsTable.update(
                key = clientId,
                data = ByteString(updatedTargetClient.toCbor())
            )
        }
    }

    private suspend fun loadRemoteWalletClient(): RemoteWalletClient {
        val clientId = getClientId()
        val currentIp = getIpAddress()
        val walletClientsTable = BackendEnvironment.getTable(walletClientsTableSpec)
        val walletClientEncoded = walletClientsTable.get(
            key = clientId
        )
        val now = Clock.System.now().toEpochMilliseconds()
        val remoteWalletClient = if (walletClientEncoded != null) {
            val existing = RemoteWalletClient.fromCbor(walletClientEncoded.toByteArray())
            existing.copy(
                lastSeenMillis = now,
                ipAddress = currentIp ?: existing.ipAddress
            )
        } else {
            RemoteWalletClient(
                clientId = clientId,
                signedInUser = null,
                lastSeenMillis = now,
                ipAddress = currentIp
            )
        }
        saveRemoteWalletClient(remoteWalletClient)
        return remoteWalletClient
    }

    private suspend fun saveRemoteWalletClient(remoteWalletClient: RemoteWalletClient) {
        val walletClientsTable = BackendEnvironment.getTable(walletClientsTableSpec)
        try {
            walletClientsTable.update(
                key = remoteWalletClient.clientId,
                data = ByteString(remoteWalletClient.toCbor())
            )
        } catch (_: NoRecordStorageException) {
            walletClientsTable.insert(
                key = remoteWalletClient.clientId,
                data = ByteString(remoteWalletClient.toCbor())
            )
        }
    }

    private suspend fun deleteSharedData(
        sharedDataKey: String,
    ): Boolean {
        val sharedDataTable = BackendEnvironment.getTable(sharedDataTableSpec)
        return sharedDataTable.delete(
            key = sharedDataKey
        )
    }

    private suspend fun loadOrCreateSharedData(
        sharedDataKey: String,
        walletServerEncryptionKeySha256: ByteString? = null,
        initialSharedData: ByteString? = null
    ): SharedData {
        val sharedDataTable = BackendEnvironment.getTable(sharedDataTableSpec)
        val sharedDataEncoded = sharedDataTable.get(
            key = sharedDataKey
        )
        if (sharedDataEncoded != null) {
            val sharedData = SharedData.fromCbor(sharedDataEncoded.toByteArray())
            if (walletServerEncryptionKeySha256 != null) {
                if (sharedData.walletServerEncryptionKeySha256 != walletServerEncryptionKeySha256) {
                    throw WalletBackendEncryptionKeyMismatchException("Wallet server encryption key isn't what was expected")
                }
            }
            return sharedData
        }
        if (walletServerEncryptionKeySha256 == null) {
            throw WalletBackendEncryptionKeyMismatchException("Need walletServerEncryptionKeySha256 to create a new record")
        }
        if (initialSharedData == null) {
            throw IllegalStateException("Need initialSharedData to create a new record")
        }
        val sharedData = SharedData(
            walletServerEncryptionKeySha256 = walletServerEncryptionKeySha256,
            version = 0L,
            data = initialSharedData,
        )
        saveSharedData(sharedDataKey, sharedData)
        return sharedData
    }

    private suspend fun saveSharedData(sharedDataKey: String, sharedData: SharedData) {
        val sharedDataTable = BackendEnvironment.getTable(sharedDataTableSpec)
        try {
            sharedDataTable.update(
                key = sharedDataKey,
                data = ByteString(sharedData.toCbor())
            )
        } catch (_: NoRecordStorageException) {
            sharedDataTable.insert(
                key = sharedDataKey,
                data = ByteString(sharedData.toCbor())
            )
        }
    }

    override suspend fun getSharedData(currentVersion: Long): GetSharedDataResult? {
        val walletClient = loadRemoteWalletClient()
        if (walletClient.signedInUser == null) {
            throw WalletBackendNotSignedInException("User is not signed in")
        }
        val sharedData = loadOrCreateSharedData(walletClient.signedInUser.sharedDataKey)
        if (currentVersion == sharedData.version) {
            return null
        }
        if (currentVersion > sharedData.version) {
            Logger.w(
                TAG,
                "Client claimed it has version $currentVersion but our latest version is ${sharedData.version}"
            )
        }
        Logger.i(
            TAG,
            "${walletClient.signedInUser.sharedDataKey}: " +
                    "Returning ${sharedData.data.size.asByteSize} bytes " +
                    "of data with version ${sharedData.version}"
        )
        return GetSharedDataResult(
            version = sharedData.version,
            data = sharedData.data
        )
    }

    override suspend fun putSharedData(data: ByteString): Long {
        val walletClient = loadRemoteWalletClient()
        if (walletClient.signedInUser == null) {
            throw WalletBackendNotSignedInException("User is not signed in")
        }
        val sharedData = loadOrCreateSharedData(walletClient.signedInUser.sharedDataKey)
        val maxSizeBytes = BuildConfig.MAX_SHARED_DATA_BLOB_SIZE_KB * 1024
        if (data.size > maxSizeBytes) {
            if (data.size < sharedData.data.size) {
                Logger.w(
                    TAG,
                    "${walletClient.signedInUser.sharedDataKey}: " +
                            "Shared data size (${data.size} bytes) exceeds maximum allowed size " +
                            "($maxSizeBytes bytes) but is smaller than existing size " +
                            "(${sharedData.data.size} bytes); allowing update"
                )
            } else {
                throw WalletBackendSharedDataTooLargeException(
                    "Shared data size (${data.size} bytes) exceeds maximum allowed size ($maxSizeBytes bytes)"
                )
            }
        }
        val newVersion = sharedData.version + 1L
        val newSharedData = sharedData.copy(
            version = newVersion,
            data = data
        )
        saveSharedData(walletClient.signedInUser.sharedDataKey, newSharedData)
        Logger.i(
            TAG,
            "${walletClient.signedInUser.sharedDataKey}: " +
                    "Storing ${newSharedData.data.size.asByteSize} bytes " +
                    "of data with version $newVersion"
        )
        return newVersion
    }

    private fun getBackendDnsName(): String {
        // Remove the http:// or https:// from the baseUrl.
        val origin = BuildConfig.BACKEND_URL
        val startIndex = origin.findAnyOf(listOf("://"))?.first
        val ret = if (startIndex == null) origin else origin.removeRange(0, startIndex+3)
        return ret
    }

    // Helper for certifyReaderKeys used in both WalletBackendImpl and TestWalletBackendImpl
    suspend fun certifyReaderKeys(
        readerKeys: List<KeyAttestation>,
        readerRootKey: AsymmetricKey.X509Certified,
        random: Random = Crypto.secureRandom,
        atTime: Instant = Clock.System.now(),
        validFor: Duration = 30.days,
        jitterSize: Duration = 12.hours
    ): List<X509CertChain> {
        return readerKeys.map { readerKey ->
            // Introduce a bit of jitter so it's not possible for someone to correlate two keys
            val jitterFrom = jitterSize*random.nextDouble()
            val jitterUntil = jitterSize*random.nextDouble()
            val validFrom = atTime - jitterFrom
            val validUntil = atTime + jitterUntil + validFor
            val readerCert = MdocUtil.generateReaderCertificate(
                readerRootKey = readerRootKey,
                readerKey = readerKey.publicKey,
                subject = X500Name.fromName("CN=${BuildConfig.APP_NAME} Reader Key"),
                dnsName = getBackendDnsName(),  // Needed for OpenID4VP
                serial = ASN1Integer.fromRandom(numBits = 128, random = random),
                validFrom = validFrom.truncateToWholeSeconds(),
                validUntil = validUntil.truncateToWholeSeconds(),
                extensions = listOf()
            )
            X509CertChain(certificates = listOf(readerCert))
        }
    }


    private var latestPublicData: WalletClientPublicData? = null

    private suspend fun getPublicData(): WalletClientPublicData {
        latestPublicData?.let { return it }

        val configuration = BackendEnvironment.getInterface(Configuration::class)!!
        val publicData = configuration.getValue("public_data")?.let {
            Json.parseToJsonElement(it) as JsonObject
        } ?: throw IllegalStateException("Public data is not configured")

        val versionString = publicData.string("version")
            ?: throw IllegalStateException("No version for public_data")
        val version = versionString.replace("_", "").toLong(10)

        latestPublicData = WalletClientPublicData(
            version = version,
            trustedIssuers = publicData.trustEntries("trusted_issuers"),
            trustedReaders = publicData.trustEntries("trusted_readers"),
        )

        return latestPublicData!!
    }

    override suspend fun getPublicData(currentVersion: Long?): WalletClientPublicData? {
        val publicData = getPublicData()
        if (currentVersion == publicData.version) {
            return null
        }
        return publicData
    }

    override suspend fun getCredentialIssuers(): List<CredentialIssuer> {
        val configuration = BackendEnvironment.getInterface(Configuration::class)!!
        val provisioning = configuration.getValue("provisioning")?.let {
            Json.parseToJsonElement(it) as JsonObject
        } ?: throw IllegalStateException("Trust list not configured")
        return provisioning.credentialIssuers("credential_issuers")
    }

    override suspend fun getEula(locale: String): String {
        val configuration = BackendEnvironment.getInterface(Configuration::class)!!
        val eula = configuration.getValue("eula")?.let {
            Json.parseToJsonElement(it) as JsonObject
        } ?: throw IllegalStateException("EULA not configured")
        // TODO: support multiple locales
        val rawEula = eula.string("en")
            ?: throw IllegalStateException("EULA not configured")
        return rawEula
            .replace("\${BuildConfig.APP_NAME}", BuildConfig.APP_NAME)
            .replace("\${APP_NAME}", BuildConfig.APP_NAME)
    }

    override suspend fun createVerificationLink(
        encryptedVerificationPayload: ByteString,
        expirationDurationAfterCreatedSeconds: Long?
    ): CreateVerificationLinkResult {
        // TODO: add rate limiting
        if (encryptedVerificationPayload.size > 100*1024) {
            throw IllegalStateException("Encrypted verification payload is too large")
        }
        val clientId = getClientId()
        val entry = VerificationPayloadEntry(clientId, encryptedVerificationPayload)

        // TODO: maybe make it configurable how long we retain this for
        val duration = expirationDurationAfterCreatedSeconds?.seconds ?: 1.hours
        val table = BackendEnvironment.getTable(verificationPayloadsTableSpec)
        val key = table.insert(
            key = null,
            data = ByteString(entry.toCbor()),
            expiration = Clock.System.now() + duration
        )
        // key is guaranteed to be base64url-safe (TODO: assert this)
        return CreateVerificationLinkResult(
            requestId = key,
            link = BuildConfig.BACKEND_URL + "/web/verify?request=$key"
        )
    }

    override suspend fun getVerificationLinkOrigin(): String {
        return BuildConfig.BACKEND_URL
    }

    override suspend fun getVerificationPayload(requestId: String): ByteString {
        val table = BackendEnvironment.getTable(verificationPayloadsTableSpec)
        val data = table.get(requestId)
            ?: throw WalletBackendVerificationLinkExpiredException("This link has expired")
        val entry = VerificationPayloadEntry.fromCbor(data.toByteArray())
        return entry.encryptedVerificationPayload
    }

    override suspend fun submitVerificationResponse(requestId: String, encryptedResponse: ByteString) {
        val payloadTable = BackendEnvironment.getTable(verificationPayloadsTableSpec)
        val payloadData = payloadTable.get(requestId)
            ?: throw WalletBackendVerificationLinkExpiredException("This link has expired")
        val payloadEntry = VerificationPayloadEntry.fromCbor(payloadData.toByteArray())

        val entry = VerificationResponseEntry(payloadEntry.clientId, encryptedResponse)
        val table = BackendEnvironment.getTable(verificationResponsesTableSpec)
        table.insert(
            key = requestId,
            data = ByteString(entry.toCbor()),
            expiration = Clock.System.now() + 5.days
        )
        payloadTable.delete(requestId)
    }

    override suspend fun getVerificationResponse(requestId: String): ByteString? {
        val table = BackendEnvironment.getTable(verificationResponsesTableSpec)
        val data = table.get(requestId) ?: return null
        val entry = VerificationResponseEntry.fromCbor(data.toByteArray())
        val callerClientId = getClientId()
        if (entry.clientId != callerClientId) {
            throw IllegalStateException("Not authorized to access this verification response")
        }
        return entry.encryptedResponse
    }

    override suspend fun deleteVerificationRequest(requestId: String) {
        val callerClientId = getClientId()
        val payloadTable = BackendEnvironment.getTable(verificationPayloadsTableSpec)

        val payloadData = payloadTable.get(requestId)
        if (payloadData != null) {
            val payloadEntry = VerificationPayloadEntry.fromCbor(payloadData.toByteArray())
            if (payloadEntry.clientId != callerClientId) {
                throw IllegalStateException("Not authorized to delete this verification request")
            }
            payloadTable.delete(requestId)
        }
    }

    override suspend fun deleteVerificationResponse(requestId: String) {
        val callerClientId = getClientId()
        val responseTable = BackendEnvironment.getTable(verificationResponsesTableSpec)

        val responseData = responseTable.get(requestId)
        if (responseData != null) {
            val responseEntry = VerificationResponseEntry.fromCbor(responseData.toByteArray())
            if (responseEntry.clientId != callerClientId) {
                throw IllegalStateException("Not authorized to delete this verification response")
            }
            responseTable.delete(requestId)
        }
    }

    companion object {
        private val NONCE_EXPIRATION_TIME = 5.minutes

        private val nonceTableSpec = StorageTableSpec(
            name = "Nonces",
            supportPartitions = false,
            supportExpiration = true
        )

        private val walletClientsTableSpec = StorageTableSpec(
            name = "WalletClients",
            supportExpiration = false,
            supportPartitions = false
        )

        internal val sharedDataTableSpec = StorageTableSpec(
            name = "SharedData",
            supportExpiration = false,
            supportPartitions = false
        )

        private val verificationPayloadsTableSpec = StorageTableSpec(
            name = "VerificationPayloads",
            supportExpiration = true,
            supportPartitions = false
        )

        private val verificationResponsesTableSpec = StorageTableSpec(
            name = "VerificationResponses",
            supportExpiration = true,
            supportPartitions = false
        )
    }

    private val Int.asByteSize: String
        get() = this.toString()
            .reversed()
            .chunked(3)
            .joinToString(",")
            .reversed()

    private suspend fun JsonObject?.bool(name: String, default: Boolean = false): Boolean {
        val value = this?.get(name) ?: return default
        if (value !is JsonPrimitive || value.isString) {
            throw IllegalStateException("$name is not a boolean")
        }
        return when (value.content) {
            "true" -> true
            "false" -> false
            else -> throw IllegalStateException("$name is not a boolean")
        }
    }

    private suspend fun JsonObject?.long(name: String, default: Long = 0L): Long {
        val value = this?.get(name) ?: return default
        if (value !is JsonPrimitive) {
            throw IllegalStateException("$name is not a number")
        }
        return value.content.toLongOrNull()
            ?: throw IllegalStateException("$name is not a valid number")
    }

    private suspend fun JsonObject?.string(name: String, default: String? = ""): String? {
        val value = this?.get(name) ?: return default
        if (value !is JsonPrimitive || !value.isString) {
            throw IllegalStateException("$name is not a string")
        }
        return value.content
    }

    private suspend fun JsonObject?.jsonObject(name: String): JsonObject? {
        val value = this?.get(name) ?: return null
        if (value !is JsonObject) {
            throw IllegalStateException("$name is not a JSON object")
        }
        return value
    }

    private suspend fun JsonObject?.androidKeySettings(name: String = "android_key_settings"): CredentialIssuerSettingsAndroidKeySettings? {
        val obj = this?.jsonObject(name) ?: return null
        val useStrongBox = obj.bool("use_strongbox", false) || obj.bool("use_strong_box", false) || obj.bool("strongBox", false)
        val algorithmName = obj.string("algorithm", null)
        val algorithm = if (algorithmName != null) {
            try {
                Algorithm.valueOf(algorithmName.uppercase())
            } catch (e: IllegalArgumentException) {
                throw IllegalStateException("Unknown algorithm '$algorithmName' in $name")
            }
        } else {
            Algorithm.ESP256
        }
        val userAuthTimeout = obj.long("user_authentication_timeout_millis", 0L)
        val userAuthLskf = obj.bool("user_authentication_lskf", true)
        val userAuthBiometric = obj.bool("user_authentication_biometric", true)
        return CredentialIssuerSettingsAndroidKeySettings(
            algorithm = algorithm,
            useStrongBox = useStrongBox,
            userAuthenticationTimeoutMillis = userAuthTimeout,
            userAuthenticationLskf = userAuthLskf,
            userAuthenticationBiometric = userAuthBiometric
        )
    }

    private suspend fun JsonObject?.credentialIssuerSettings(name: String = "settings"): CredentialIssuerSettings? {
        val settingsObj = this?.jsonObject(name)
        if (settingsObj != null) {
            val secureAreaString = settingsObj.string("secure_area", null)
            val secureArea = when (secureAreaString?.lowercase()) {
                null, "platform", "platform_secure_area" -> CredentialIssuerSecureAreaType.PLATFORM_SECURE_AREA
                "cloud", "cloud_secure_area" -> CredentialIssuerSecureAreaType.CLOUD_SECURE_AREA
                else -> throw IllegalStateException("Unknown secure area type '$secureAreaString' in $name")
            }
            val androidKeySettings = settingsObj.androidKeySettings("android_key_settings")
            return CredentialIssuerSettings(
                secureAreaToUse = secureArea,
                androidKeySettings = androidKeySettings
            )
        }
        val strongBox = this.bool("strongBox", false) || this.bool("use_strongbox", false)
        if (strongBox) {
            return CredentialIssuerSettings(
                secureAreaToUse = CredentialIssuerSecureAreaType.PLATFORM_SECURE_AREA,
                androidKeySettings = CredentialIssuerSettingsAndroidKeySettings(
                    useStrongBox = true
                )
            )
        }
        return null
    }

    private suspend fun JsonObject?.trustEntries(name: String): List<TrustEntry> {
        val value = this?.get(name) ?: return listOf()
        if (value !is JsonArray) {
            throw IllegalStateException("$name is not an array")
        }
        return buildList {
            value.forEachIndexed { index, item ->
                if (item !is JsonObject) {
                    throw IllegalStateException("$name must contain list of objects")
                }
                val displayName = item.string("display_name")
                    ?: throw IllegalStateException("$name must have display_name set")
                val testOnly = item.bool("test_only")
                val displayIconUrl = item.string(
                    name = "display_icon_url",
                    default = null
                )
                val privacyPolicyUrl = item.string(
                    name = "privacy_policy_url",
                    default = null
                )
                val certificate = item.string("certificate")
                    ?: throw IllegalStateException("$name must have certificate set")
                // TODO: also support RICALs and VICALs in the future

                add(
                    TrustEntryX509Cert(
                        identifier = "${name}_${index}",
                        metadata = TrustMetadata(
                            // TODO: support reading more fields
                            displayName = displayName,
                            displayIconUrl = displayIconUrl,
                            privacyPolicyUrl = privacyPolicyUrl,
                            testOnly = testOnly
                        ),
                        certificate = X509Cert.fromPem(certificate)
                    )
                )
            }
        }
    }

    private suspend fun JsonObject?.credentialIssuers(name: String): List<CredentialIssuer> {
        val value = this?.get(name) ?: return listOf()
        if (value !is JsonArray) {
            throw IllegalStateException("$name is not an array")
        }
        // TODO: support localization
        return buildList {
            value.forEachIndexed { index, item ->
                if (item !is JsonObject) {
                    throw IllegalStateException("$name must contain list of objects")
                }
                val type = item.string("type")
                val name = item.string("name")
                    ?: throw IllegalStateException("$name must have name set")
                val iconUrl = item.string("icon_url")
                    ?: throw IllegalStateException("$name must have icon_url set")
                val credentialIssuerSettings = item.credentialIssuerSettings("settings")
                val issuer = when (type) {
                    "openid4vci" -> {
                        CredentialIssuerOpenID4VCI(
                            name = name,
                            iconUrl = iconUrl,
                            url = item.string("url")
                                ?: throw IllegalStateException("OpenID4VCI issuer must have url set"),
                            id = item.string("id", null),
                            credentialIssuerSettings = credentialIssuerSettings
                        )
                    }

                    else -> {
                        throw IllegalStateException("Unexpected credential issuer with type $type")
                    }
                }
                add(issuer)
            }
        }
    }

    private suspend fun JsonObject?.byteStringSet(name: String): Set<ByteString> {
        val value = this?.get(name) ?: return setOf()
        if (value !is JsonArray) {
            throw IllegalStateException("$name is not an array")
        }
        return buildSet {
            for (item in value) {
                if (item !is JsonPrimitive || !item.isString) {
                    throw IllegalStateException("$name must contain list of strings")
                }
                // allow both base64url and hex encoding (common for certificate hashes)
                val bytes = if (item.content.contains(':')) {
                    item.jsonPrimitive.content.split(':').map { byteCode ->
                        byteCode.toInt(16).toByte()
                    }.toByteArray()
                } else {
                    item.content.fromBase64Url()
                }
                add(ByteString(bytes))
            }
        }
    }

    private suspend fun JsonObject?.stringSet(name: String): Set<String> {
        val value = this?.get(name) ?: return setOf()
        if (value !is JsonArray) {
            throw IllegalStateException("$name is not an array")
        }
        return buildSet {
            for (item in value) {
                if (item !is JsonPrimitive || !item.isString) {
                    throw IllegalStateException("$name must contain list of strings")
                }
                add(item.content)
            }
        }
    }
}

@CborSerializable
data class VerificationPayloadEntry(
    val clientId: String,
    val encryptedVerificationPayload: ByteString
) {
    companion object
}

@CborSerializable
data class VerificationResponseEntry(
    val clientId: String,
    val encryptedResponse: ByteString
) {
    companion object
}
