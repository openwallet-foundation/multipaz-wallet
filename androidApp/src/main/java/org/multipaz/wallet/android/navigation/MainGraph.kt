package org.multipaz.wallet.android.navigation

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.DialogSceneStrategy
import androidx.navigation3.ui.NavDisplay
import coil3.ImageLoader
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import io.ktor.client.engine.HttpClientEngineFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.io.bytestring.ByteString
import org.multipaz.cbor.Cbor
import org.multipaz.nfc.ExternalNfcReaderState
import org.multipaz.cbor.CborArray
import org.multipaz.compose.cards.VerticalCardListState
import org.multipaz.compose.document.DocumentModel
import org.multipaz.compose.trustmanagement.TrustManagerModel
import org.multipaz.crypto.AsymmetricKey
import org.multipaz.crypto.EcPrivateKey
import org.multipaz.crypto.HybridKemPrivateKey
import org.multipaz.crypto.HybridPrivateKey
import org.multipaz.crypto.MlDsaPrivateKey
import org.multipaz.crypto.MlKemPrivateKey
import org.multipaz.crypto.PrivateKey
import org.multipaz.crypto.RsaPrivateKey
import org.multipaz.crypto.X509Cert
import org.multipaz.crypto.X509CertChain
import org.multipaz.document.DocumentStore
import org.multipaz.documenttype.DocumentTypeRepository
import org.multipaz.eventlogger.SimpleEventLogger
import org.multipaz.eventlogger.EventVerification
import org.multipaz.eventlogger.EventVerificationIso18013Proximity
import org.multipaz.mdoc.engagement.EngagementType
import org.multipaz.mdoc.engagement.toEngagementType
import org.multipaz.mdoc.transport.MdocTransportOptions
import org.multipaz.mdoc.zkp.ZkSystemRepository
import org.multipaz.prompt.PromptModel
import org.multipaz.provisioning.ProvisioningModel
import org.multipaz.document.Document
import org.multipaz.securearea.SecureArea
import org.multipaz.storage.Storage
import org.multipaz.trustmanagement.CompositeTrustManager
import org.multipaz.trustmanagement.TrustManager
import org.multipaz.util.Logger
import org.multipaz.util.fromBase64Url
import org.multipaz.wallet.android.App
import org.multipaz.wallet.android.R
import org.multipaz.wallet.android.RefreshReason
import org.multipaz.wallet.android.shareMpzPass
import org.multipaz.wallet.android.deleteVerification
import org.multipaz.wallet.android.encodeCardArt
import org.multipaz.wallet.android.generateVerificationLink
import org.multipaz.wallet.client.verification.Query
import org.multipaz.wallet.client.verification.toCbor
import org.multipaz.wallet.client.verification.fromCbor
import org.multipaz.wallet.android.shareVerificationLink
import org.multipaz.wallet.android.isForDocumentId
import org.multipaz.wallet.android.settings.SettingsModel
import org.multipaz.wallet.android.signin.SignInWithGoogle
import org.multipaz.wallet.android.ui.viewers.CborViewerScreen
import org.multipaz.wallet.android.ui.viewers.CertificateViewerScreen
import org.multipaz.wallet.android.ui.viewers.JsonViewerScreen
import org.multipaz.wallet.android.ui.viewers.JwtViewerScreen
import org.multipaz.wallet.android.ui.ConfirmationDialog
import org.multipaz.wallet.android.ui.DocumentQrPresentmentDialog
import org.multipaz.wallet.android.ui.ErrorDialog
import org.multipaz.wallet.android.ui.InfoDialog
import org.multipaz.wallet.android.ui.SignInClearEncryptionKeyDialog
import org.multipaz.wallet.android.ui.SignOutConfirmationDialog
import org.multipaz.wallet.android.ui.WalletScreen
import org.multipaz.wallet.android.ui.document.AddReaderIdentifierDialog
import org.multipaz.wallet.android.ui.document.CredentialInfoScreen
import org.multipaz.wallet.android.ui.document.DocumentEventListScreen
import org.multipaz.wallet.android.ui.document.DocumentInfoExtrasScreen
import org.multipaz.wallet.android.ui.document.DocumentInfoReaderIdentifiersScreen
import org.multipaz.wallet.android.ui.document.DocumentInfoScreen
import org.multipaz.wallet.android.ui.document.ManageTrustedReadersAddReaderDialog
import org.multipaz.wallet.android.ui.document.ManageTrustedReadersScreen
import org.multipaz.wallet.android.ui.document.DocumentPreconsentSettingsScreen
import org.multipaz.wallet.android.ui.provisioning.AddToWalletScreen
import org.multipaz.wallet.android.ui.provisioning.EnterIssuerUrlScreen
import org.multipaz.wallet.android.ui.provisioning.ProvisioningRoute
import org.multipaz.wallet.android.ui.provisioning.ScanCredentialOfferScreen
import org.multipaz.wallet.android.ui.settings.AboutScreen
import org.multipaz.wallet.android.ui.settings.ActivityLoggingSettingsScreen
import org.multipaz.wallet.android.ui.settings.DeveloperSettingsConfigureWalletBackendDialog
import org.multipaz.wallet.android.ui.settings.DeveloperSettingsConnectToWalletServerDialog
import org.multipaz.wallet.android.ui.settings.DeveloperSettingsSelectFaceMatcherDialog
import org.multipaz.wallet.android.ui.settings.DeveloperAddSelfSignedDocumentScreen
import org.multipaz.wallet.android.ui.settings.DeveloperSettingsScreen
import org.multipaz.wallet.android.ui.settings.DeveloperModeDocumentationScreen
import org.multipaz.wallet.android.ui.settings.PreconsentSettingsScreen
import org.multipaz.wallet.client.DocumentPreconsentSetting
import org.multipaz.wallet.client.setPreconsentSetting
import org.multipaz.wallet.android.ui.settings.EventListScreen
import org.multipaz.wallet.android.ui.settings.EventViewerScreen
import org.multipaz.nfc.ExternalNfcReaderStore
import org.multipaz.wallet.android.ui.settings.EditExternalNfcReaderNameDialog
import org.multipaz.wallet.android.ui.settings.ExternalNfcReaderScreen
import org.multipaz.wallet.android.ui.settings.ExternalNfcReadersScreen
import org.multipaz.wallet.android.ui.ConfirmationDialog
import org.multipaz.wallet.android.ui.settings.SettingsScreen
import org.multipaz.wallet.android.ui.settings.DeviceSessionsScreen
import org.multipaz.wallet.android.ui.settings.TrustEntryEditScreen
import org.multipaz.wallet.android.ui.settings.TrustEntryRicalEntryScreen
import org.multipaz.wallet.android.ui.settings.TrustEntryScreen
import org.multipaz.wallet.android.ui.settings.TrustEntryVicalEntryScreen
import org.multipaz.wallet.android.ui.settings.TrustManagerScreen
import org.multipaz.wallet.android.ui.verification.AddIssuerIdentifierDialog
import org.multipaz.wallet.android.ui.verification.Pkcs12PassphraseDialog
import org.multipaz.wallet.android.ui.verification.RequestVerificationAdvancedOptionsScreen
import org.multipaz.wallet.android.ui.verification.RequestVerificationCustomReaderAuthenticationScreen
import org.multipaz.wallet.android.ui.verification.RequestVerificationFromMdocUrlScreen
import org.multipaz.wallet.android.ui.verification.RequestVerificationIssuerIdentifiersScreen
import org.multipaz.wallet.android.ui.verification.RequestVerificationScreen
import org.multipaz.wallet.android.ui.verification.SelectCustomAgeDialog
import org.multipaz.crypto.Pkcs12
import org.multipaz.crypto.Pkcs12WrongPassphraseException
import org.multipaz.wallet.android.ui.verification.SelectExternalNfcReaderScreen
import org.multipaz.wallet.android.ui.verification.SelectVerificationTypeScreen
import org.multipaz.wallet.android.ui.verification.VerificationProximityTransferErrorScreen
import org.multipaz.wallet.android.ui.verification.VerificationProximityTransferScreen
import org.multipaz.wallet.android.ui.verification.handleNfcHandover
import org.multipaz.wallet.android.ui.verification.handleQrCodeScanned
import org.multipaz.wallet.android.ui.verification.VerificationShowResponseDeveloperExtrasScreen
import org.multipaz.wallet.android.ui.verification.VerificationShowResponseScreen
import org.multipaz.wallet.android.ui.verification.VerificationEventListScreen
import org.multipaz.wallet.android.checkVerificationResults
import org.multipaz.wallet.android.postNotification
import org.multipaz.wallet.client.WalletClient
import org.multipaz.wallet.client.WalletClientBackendUnreachableException
import org.multipaz.wallet.client.WalletClientProvisionedDocumentOpenID4VCI
import org.multipaz.wallet.client.deleteDocumentFromWalletBackend
import org.multipaz.wallet.client.isSyncing
import org.multipaz.wallet.client.provisionedDocumentIdentifier
import org.multipaz.wallet.client.setProvisionedDocumentIdentifier
import org.multipaz.wallet.client.syncWithSharedData
import org.multipaz.wallet.client.unsetupDocument
import org.multipaz.wallet.client.verification.AgeOverQuery
import org.multipaz.wallet.client.verification.IdentificationQuery
import org.multipaz.wallet.client.verification.ProximityReaderModel
import org.multipaz.wallet.client.verification.toTelemetry
import org.multipaz.wallet.shared.BuildConfig
import org.multipaz.wallet.shared.CredentialIssuerOpenID4VCI
import org.multipaz.wallet.shared.Domains
import org.multipaz.wallet.shared.Location
import org.multipaz.wallet.shared.fromDataItem
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

import org.multipaz.revocation.RevocationChecker

private const val TAG = "MainGraph"

@SuppressLint("LocalContextGetResourceValueCall")
fun mainGraph(
    app: App,
    backStack: MutableList<NavKey>,
    verticalCardListState: VerticalCardListState,
    walletClient: WalletClient,
    httpClientEngineFactory: HttpClientEngineFactory<*>,
    storage: Storage,
    secureArea: SecureArea,
    documentStore: DocumentStore,
    documentModel: DocumentModel,
    settingsModel: SettingsModel,
    externalNfcReaderStore: ExternalNfcReaderStore,
    eventLogger: SimpleEventLogger,
    documentTypeRepository: DocumentTypeRepository,
    zkSystemRepository: ZkSystemRepository,
    provisioningModel: ProvisioningModel,
    proximityReaderModel: ProximityReaderModel,
    imageLoader: ImageLoader,
    promptModel: PromptModel,
    signInWithGoogle: SignInWithGoogle,
    mpzPassesToImportChannel: Channel<ByteString>,
    coroutineScope: CoroutineScope,
    context: Context,
    showToast: (message: String) -> Unit,
    backendIssuerTrustManagerModel: TrustManagerModel,
    userIssuerTrustManagerModel: TrustManagerModel,
    backendReaderTrustManagerModel: TrustManagerModel,
    userReaderTrustManagerModel: TrustManagerModel,
    readerTrustManager: CompositeTrustManager,
    issuerTrustManager: CompositeTrustManager,
    revocationChecker: RevocationChecker,
    isSigningIn: MutableState<Boolean>,
    isSigningOut: MutableState<Boolean>,
    onSignIn: suspend (Context, WalletClient, SignInWithGoogle, MutableList<NavKey>, Boolean, Boolean) -> Unit,
    onSignOut: suspend (WalletClient, SettingsModel, SignInWithGoogle) -> Unit
): (NavKey) -> NavEntry<NavKey>? {
    fun getTrustManagerModelFromId(identifier: String): TrustManagerModel {
        return when (identifier) {
            "backendIssuerTrustManager" -> backendIssuerTrustManagerModel
            "userIssuerTrustManager" -> userIssuerTrustManagerModel
            "backendReaderTrustManager" -> backendReaderTrustManagerModel
            "userReaderTrustManager" -> userReaderTrustManagerModel
            else -> throw IllegalStateException("Unexpected TrustManager id $identifier")
        }
    }

    return { key ->
        when (key) {
            is ProvisioningDestination -> NavEntry(key) {
                Logger.i(TAG, "Provisioning destination: $key")
                ProvisioningRoute(
                    provisioningModel = provisioningModel,
                    walletClient = walletClient,
                    imageLoader = imageLoader,
                    credentialIssuer = key.credentialIssuer,
                    openID4VCICredentialOffer = key.openID4VCICredentialOfferUri,
                    openID4VCIIssuerUrl = key.openID4VCIIssuerUrl,
                    openID4VCICredentialId = key.openID4VCICredentialId,
                    onCloseClicked = {
                        backStack.removeAt(backStack.size - 1)
                    },
                    onComplete = { document, provisionedDocument ->
                        coroutineScope.launch {
                            var errorDialogToAdd: ErrorDialogDestination? = null
                            if (walletClient.signedInUser.value != null) {
                                try {
                                    if (key.provisionedDocumentIdentifier != null) {
                                        // OK, we're done provisioning a document for that identifier. Delete
                                        // the placeholder and set our newly provisioned document as holding
                                        // the provisioned document
                                        Logger.i(TAG, "Provisioned a document from provisioned document in shared data")
                                        val placeholderDocument = documentStore.listDocuments().find {
                                            it.provisionedDocumentIdentifier == key.provisionedDocumentIdentifier
                                        }
                                        if (placeholderDocument != null) {
                                            val oldIndex = documentModel.documentInfos.value.indexOfFirst {
                                                it.document.identifier == placeholderDocument.identifier
                                            }
                                            if (oldIndex != -1) {
                                                val newDocInfo = documentModel.documentInfos.first { list ->
                                                    list.any { it.document.identifier == document.identifier }
                                                }.find { it.document.identifier == document.identifier }
                                                if (newDocInfo != null) {
                                                    documentModel.setDocumentPosition(newDocInfo, oldIndex)
                                                }
                                            }
                                            val order = verticalCardListState.model.displayOrderIdentifiers.toMutableList()
                                            val idx = order.indexOf(placeholderDocument.identifier)
                                            if (idx != -1) {
                                                order[idx] = document.identifier
                                                verticalCardListState.model.displayOrderIdentifiers = order
                                            }
                                            verticalCardListState.model.lastFocusedCardIdentifier = document.identifier
                                            documentStore.deleteDocument(placeholderDocument.identifier)
                                        }
                                        document.setProvisionedDocumentIdentifier(key.provisionedDocumentIdentifier)
                                    } else {
                                        // We've provisioned a new document, add it to the shared data so other
                                        // clients can pick it up.
                                        document.setProvisionedDocumentIdentifier(provisionedDocument.identifier)
                                        Logger.i(TAG, "Adding a new provisioned document to shared data")
                                        walletClient.refreshSharedData()
                                        val provisionedDocumentToAdd = provisionedDocument.cardArt?.let { cardArt ->
                                            val origBytes = cardArt.size
                                            val scaledCardArt = encodeCardArt(
                                                cardArt = cardArt,
                                                maxBytes = BuildConfig.MAX_CARD_ART_SIZE_IN_SHARED_DATA_KB * 1024
                                            )
                                            if (scaledCardArt != null) {
                                                val newBytes = scaledCardArt.size
                                                Logger.i(
                                                    TAG,
                                                    "Scaled down card art from $origBytes bytes to $newBytes bytes"
                                                )
                                                provisionedDocument.withCardArt(scaledCardArt)
                                            } else {
                                                null
                                            }
                                        } ?: provisionedDocument
                                        walletClient.setSharedData(
                                            sharedData = walletClient.sharedData.value!!.addProvisionedDocument(
                                                provisionedDocumentToAdd
                                            ),
                                            suppressSpinner = true
                                        )
                                    }
                                } catch (e: Exception) {
                                    if (e is CancellationException) throw e
                                    Logger.e(TAG, "Error adding pass", e)
                                    errorDialogToAdd = ErrorDialogDestination(
                                        title = context.getString(R.string.provisioning_add_pass_to_shared_data_error_title),
                                        textMarkdown = context.getString(
                                            R.string.provisioning_add_pass_to_shared_data_error_message_md,
                                            e.toString()
                                        )
                                    )
                                }
                            }
                            if (!settingsModel.preconsentForNewDocuments.value) {
                                document.setPreconsentSetting(DocumentPreconsentSetting.AlwaysRequireConsent)
                            } else {
                                document.setPreconsentSetting(DocumentPreconsentSetting.NeverRequireConsent)
                            }
                            backStack.clear()
                            backStack.add(WalletDestination())
                            backStack.add(
                                WalletDestination(
                                    documentId = document.identifier,
                                    justAddedAtMillis = Clock.System.now().toEpochMilliseconds(),
                                )
                            )
                            if (errorDialogToAdd != null) {
                                backStack.add(errorDialogToAdd)
                            }
                        }
                    },
                    onFailed = {
                        backStack.removeAt(backStack.size - 1)
                    }
                )
            }
            is WalletDestination -> {
                val previousKey = backStack.getOrNull(backStack.size - 2)
                val isPreviousScreenCardList = previousKey is WalletDestination
                // Always disable NavDisplay page transitions for WalletDestination.
                // Card expansion, focusing, reordering, and dismiss transitions are animated internally
                // by VerticalCardList. Allowing NavDisplay to animate page entry/exit causes visual glitches
                // and double-animations on startup and document selection.
                val metadata = NavDisplay.transitionSpec { EnterTransition.None togetherWith ExitTransition.None } +
                        NavDisplay.popTransitionSpec { EnterTransition.None togetherWith ExitTransition.None }
                NavEntry(key, metadata = metadata) {
                    val justAdded = key.justAddedAtMillis?.let {
                        Clock.System.now() - Instant.fromEpochMilliseconds(it) < 5.seconds
                    } ?: false

                    WalletScreen(
                        verticalCardListState = verticalCardListState,
                        walletClient = walletClient,
                        documentStore = documentStore,
                        documentModel = documentModel,
                        settingsModel = settingsModel,
                        focusedDocumentId = key.documentId,
                        justAdded = justAdded,
                        animateListTransitions = key.animateListTransitions,
                        isPreviousScreenCardList = isPreviousScreenCardList,
                        onAvatarClicked = { backStack.add(SettingsDestination) },
                        onAddClicked = { backStack.add(AddToWalletDestination) },
                        onVerifyClicked = { backStack.add(RequestVerificationDestination) },
                        onDocumentClicked = { documentInfo ->
                            backStack.add(
                                WalletDestination(
                                    documentId = documentInfo.document.identifier,
                                    animateListTransitions = true
                                )
                            )
                        },
                        onDocumentQrClicked = { documentInfo ->
                            backStack.add(DocumentQrPresentmentDialogDestination(documentInfo.document.identifier))
                        },
                        onDocumentShareClicked = { documentInfo ->
                            backStack.add(SharePassConfirmationDialogDestination(documentInfo.document.identifier))
                        },
                        onDocumentActivityClicked = { documentInfo ->
                            backStack.add(DocumentEventListDestination(documentInfo.document.identifier))
                        },
                        onDocumentInfoClicked = { documentInfo ->
                            backStack.add(DocumentInfoDestination(documentInfo.document.identifier))
                        },
                        onDocumentInfoExtrasClicked = { documentInfo ->
                            backStack.add(DocumentInfoExtrasDestination(documentInfo.document.identifier))
                        },
                        onDocumentRemoveClicked = { documentInfo ->
                            backStack.add(
                                RemoveDocumentConfirmationDialogDestination(
                                    documentId = documentInfo.document.identifier,
                                    isSyncing = walletClient.signedInUser.value != null && documentInfo.document.isSyncing
                                )
                            )
                        },
                        onDocumentSetupClicked = { documentInfo ->
                            walletClient.sharedData.value?.provisionedDocuments?.find {
                                it.identifier == documentInfo.document.provisionedDocumentIdentifier
                            }?.let { provisionedDocument ->
                                // Only support OpenID4VCI right now
                                provisionedDocument as WalletClientProvisionedDocumentOpenID4VCI
                                backStack.add(
                                    ProvisioningDestination(
                                        openID4VCIIssuerUrl = provisionedDocument.url,
                                        openID4VCICredentialId = provisionedDocument.credentialId,
                                        provisionedDocumentIdentifier = provisionedDocument.identifier
                                    )
                                )
                            }
                        },
                        onDocumentSyncClicked = { documentInfo ->
                            backStack.add(DeviceSessionsDestination)
                        },
                        onDocumentUnsetupClicked = { documentInfo ->
                            backStack.add(
                                UnsetupDocumentConfirmationDialogDestination(
                                    documentId = documentInfo.document.identifier
                                )
                            )
                        },
                        onDocumentPreconsentSettingsClicked = { documentInfo ->
                            backStack.add(DocumentPreconsentSettingsDestination(documentInfo.document.identifier))
                        },
                        onBackClicked = {
                            backStack.removeAt(backStack.size - 1)
                        },
                        onRefresh = {
                            app.refreshWallet(reason = RefreshReason.USER_PULL_TO_REFRESH)
                        },
                        showToast = showToast
                    )
                }
            }
            is DocumentQrPresentmentDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                DocumentQrPresentmentDialog(
                    documentStore = documentStore,
                    documentId = key.documentId,
                    scope = coroutineScope,
                    onDismissed = { backStack.removeAt(backStack.size - 1) },
                    onTransactionUnderway = {
                        backStack.removeAt(backStack.size - 1)
                    },
                )
            }
            is RemoveDocumentConfirmationDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                val textMarkdown = if (key.isSyncing) {
                    stringResource(R.string.app_navigation_remove_document_text_syncing)
                } else {
                    stringResource(R.string.app_navigation_remove_document_text)
                }
                ConfirmationDialog(
                    title = stringResource(R.string.app_navigation_remove_document_title),
                    textMarkdown = textMarkdown,
                    confirmButtonText = stringResource(R.string.app_navigation_remove_document_confirm),
                    isDestructive = true,
                    onDismissed = { backStack.removeAt(backStack.size - 1) },
                    onConfirmClicked = {
                        coroutineScope.launch {
                            try {
                                val document = documentStore.lookupDocument(key.documentId)
                                document?.let {
                                    documentStore.deleteDocumentFromWalletBackend(
                                        document = document,
                                        walletClient = walletClient,
                                    )
                                }
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                Logger.e(TAG, "Error deleting pass", e)
                                backStack.add(
                                    ErrorDialogDestination(
                                        title = context.getString(R.string.app_navigation_delete_document_error_dialog_title),
                                        textMarkdown = context.getString(
                                            R.string.app_navigation_delete_document_error_dialog_text,
                                            e.toString()
                                        )
                                    )
                                )
                            }
                        }
                        backStack.removeAt(backStack.size - 1)
                        val lastKey = backStack.lastOrNull()
                        if (lastKey is WalletDestination && lastKey.documentId == key.documentId) {
                            backStack.removeAt(backStack.size - 1)
                        }
                    }
                )
            }
            is UnsetupDocumentConfirmationDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                ConfirmationDialog(
                    title = stringResource(R.string.app_navigation_unsetup_document_title),
                    textMarkdown = stringResource(R.string.app_navigation_unsetup_document_text),
                    confirmButtonText = stringResource(R.string.app_navigation_unsetup_document_confirm),
                    isDestructive = true,
                    onDismissed = { backStack.removeAt(backStack.size - 1) },
                    onConfirmClicked = {
                        backStack.removeAt(backStack.size - 1)
                        coroutineScope.launch {
                            try {
                                val oldDoc = documentStore.lookupDocument(key.documentId)
                                if (oldDoc != null) {
                                    val placeholder = documentStore.unsetupDocument(
                                        document = oldDoc,
                                        walletClient = walletClient
                                    )
                                    val oldIndex = documentModel.documentInfos.value.indexOfFirst {
                                        it.document.identifier == oldDoc.identifier
                                    }
                                    if (oldIndex != -1) {
                                        val newDocInfo = documentModel.documentInfos.first { list ->
                                            list.any { it.document.identifier == placeholder.identifier }
                                        }.find { it.document.identifier == placeholder.identifier }
                                        if (newDocInfo != null) {
                                            documentModel.setDocumentPosition(newDocInfo, oldIndex)
                                        }
                                    }
                                    val order = verticalCardListState.model.displayOrderIdentifiers.toMutableList()
                                    val idx = order.indexOf(oldDoc.identifier)
                                    if (idx != -1) {
                                        order[idx] = placeholder.identifier
                                        verticalCardListState.model.displayOrderIdentifiers = order
                                    }
                                    verticalCardListState.model.lastFocusedCardIdentifier = placeholder.identifier
                                    val currentIdx = backStack.indexOfLast {
                                        it is WalletDestination && it.documentId == oldDoc.identifier
                                    }
                                    if (currentIdx != -1) {
                                        backStack[currentIdx] = WalletDestination(
                                            documentId = placeholder.identifier,
                                            animateListTransitions = false
                                        )
                                    }
                                    showToast(context.getString(R.string.wallet_screen_unsetup_success))
                                }
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                Logger.e(TAG, "Error unsetting up document", e)
                                showToast(
                                    context.getString(
                                        R.string.wallet_screen_unsetup_error,
                                        e.message ?: e.toString()
                                    )
                                )
                            }
                        }
                    }
                )
            }
            is SharePassConfirmationDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                ConfirmationDialog(
                    title = stringResource(R.string.share_pass_confirmation_dialog_title),
                    textMarkdown = stringResource(R.string.share_pass_confirmation_dialog_text),
                    confirmButtonText = stringResource(R.string.share_pass_confirmation_dialog_confirm),
                    onDismissed = { backStack.removeAt(backStack.size - 1) },
                    onConfirmClicked = {
                        backStack.removeAt(backStack.size - 1)
                        coroutineScope.launch {
                            try {
                                val document = documentStore.lookupDocument(key.documentId)
                                if (document != null) {
                                    shareMpzPass(
                                        context = context,
                                        document = document,
                                        walletClient = walletClient,
                                    )
                                }
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                Logger.e(TAG, "Error sharing pass", e)
                                backStack.add(
                                    ErrorDialogDestination(
                                        title = context.getString(R.string.share_pass_error_dialog_title),
                                        textMarkdown = context.getString(
                                            R.string.share_pass_error_dialog_text,
                                            e.toString()
                                        )
                                    )
                                )
                            }
                        }
                    }
                )
            }
            is DocumentInfoDestination -> NavEntry(key) {
                DocumentInfoScreen(
                    documentId = key.documentId,
                    documentModel = documentModel,
                    settingsModel = settingsModel,
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    onDeveloperExtrasClicked = {
                        backStack.add(DocumentInfoExtrasDestination(key.documentId))
                    }
                )
            }
            is DocumentInfoExtrasDestination -> NavEntry(key) {
                // No need for translations, this is a dev-mode feature
                DocumentInfoExtrasScreen(
                    documentId = key.documentId,
                    documentModel = documentModel,
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    onRefreshCredentialsClicked = {
                        coroutineScope.launch {
                            val document = documentStore.lookupDocument(key.documentId)
                            val authorizationData = document?.authorizationData
                            if (authorizationData == null) {
                                showToast(context.getString(R.string.openid4vci_refresh_not_supported))
                            } else {
                                try {
                                    showToast(context.getString(R.string.openid4vci_refreshing))
                                    val numCredentialsAdded = provisioningModel.openID4VCIRefreshCredentials(
                                        document = document,
                                        authorizationData = authorizationData,
                                        clientPreferences = walletClient.getOpenID4VCIClientPreferences(),
                                        backend = walletClient.getOpenID4VCIBackend()
                                    )
                                    showToast(context.getString(R.string.openid4vci_refreshed_count, numCredentialsAdded))
                                } catch (e: Exception) {
                                    if (e is CancellationException) throw e
                                    Logger.w(TAG, "Error refreshing credentials", e)
                                    showToast(context.getString(R.string.openid4vci_refresh_error, e.message ?: ""))
                                }
                            }
                        }
                    },
                    onCredentialClicked = { credentialId ->
                        backStack.add(CredentialInfoDestination(key.documentId, credentialId))
                    },
                    onReaderIdentifiersClicked = {
                        backStack.add(DocumentInfoReaderIdentifiersDestination(key.documentId))
                    },
                    onViewCbor = { title, cborBytes ->
                        backStack.add(CborViewerDestination.create(title, cborBytes))
                    }
                )
            }
            is DocumentInfoReaderIdentifiersDestination -> NavEntry(key) {
                DocumentInfoReaderIdentifiersScreen(
                    documentId = key.documentId,
                    documentModel = documentModel,
                    backendReaderTrustManagerModel = backendReaderTrustManagerModel,
                    userReaderTrustManagerModel = userReaderTrustManagerModel,
                    readerTrustManager = readerTrustManager,
                    imageLoader = imageLoader,
                    onAddReaderIdentifierClicked = {
                        backStack.add(AddReaderIdentifierDialogDestination(key.documentId))
                    },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) }
                )
            }
            is AddReaderIdentifierDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                AddReaderIdentifierDialog(
                    documentId = key.documentId,
                    documentModel = documentModel,
                    onDismiss = { backStack.removeAt(backStack.size - 1) }
                )
            }
            is DocumentPreconsentSettingsDestination -> NavEntry(key) {
                DocumentPreconsentSettingsScreen(
                    documentId = key.documentId,
                    documentModel = documentModel,
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    onManageTrustedReaders = {
                        backStack.add(ManageTrustedReadersDestination(key.documentId))
                    }
                )
            }
            is ManageTrustedReadersDestination -> NavEntry(key) {
                ManageTrustedReadersScreen(
                    documentId = key.documentId,
                    documentModel = documentModel,
                    readerTrustManager = readerTrustManager,
                    imageLoader = imageLoader,
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    onAddReaderClicked = { certData ->
                        backStack.add(
                            ManageTrustedReadersAddReaderDialogDestination(
                                key.documentId,
                                certData
                            )
                        )
                    },
                    onViewCertificateClicked = { cert ->
                        backStack.add(CertificateViewerDestination.create(cert))
                    }
                )
            }
            is ManageTrustedReadersAddReaderDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                ManageTrustedReadersAddReaderDialog(
                    documentId = key.documentId,
                    certData = key.certData,
                    documentModel = documentModel,
                    readerTrustManager = readerTrustManager,
                    imageLoader = imageLoader,
                    onDismissed = { backStack.removeAt(backStack.size - 1) }
                )
            }
            is CredentialInfoDestination -> NavEntry(key) {
                CredentialInfoScreen(
                    documentModel = documentModel,
                    documentId = key.documentId,
                    credentialId = key.credentialId,
                    revocationChecker = revocationChecker,
                    issuerTrustManager = issuerTrustManager,
                    onViewCertificateChain = { certChain ->
                        backStack.add(CertificateViewerDestination.create(certChain))
                    },
                    onViewCbor = { title, cborBytes ->
                        backStack.add(CborViewerDestination.create(title, cborBytes))
                    },
                    onViewJwt = { title, jwtString ->
                        backStack.add(JwtViewerDestination.create(title, jwtString))
                    },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    showToast = showToast
                )
            }
            is AddToWalletDestination -> NavEntry(key) {
                AddToWalletScreen(
                    walletClient = walletClient,
                    settingsModel = settingsModel,
                    imageLoader = imageLoader,
                    onCredentialIssuerClicked = { credentialIssuer ->
                        credentialIssuer as CredentialIssuerOpenID4VCI
                        backStack.add(
                            ProvisioningDestination(
                                credentialIssuer = credentialIssuer
                            )
                        )
                    },
                    onImportMpzPass = { encodedMpzPass ->
                        coroutineScope.launch {
                            mpzPassesToImportChannel.send(encodedMpzPass)
                        }
                    },
                    onScanCredentialOfferClicked = {
                        backStack.add(ScanCredentialOfferDestination)
                    },
                    onEnterIssuerUrlClicked = {
                        backStack.add(EnterIssuerUrlDestination)
                    },
                    onAddSelfSignedDocumentClicked = {
                        backStack.add(DeveloperAddSelfSignedDocumentDestination)
                    },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    showToast = showToast
                )
            }
            is ScanCredentialOfferDestination -> NavEntry(key) {
                ScanCredentialOfferScreen(
                    onCredentialOfferScanned = { offerUri ->
                        backStack.removeAt(backStack.size - 1)
                        backStack.add(
                            ProvisioningDestination(
                                openID4VCICredentialOfferUri = offerUri
                            )
                        )
                    },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) }
                )
            }
            is EnterIssuerUrlDestination -> NavEntry(key) {
                EnterIssuerUrlScreen(
                    settingsModel = settingsModel,
                    onConnect = { issuerUrl ->
                        backStack.removeAt(backStack.size - 1)
                        backStack.add(
                            ProvisioningDestination(
                                credentialIssuer = null,
                                openID4VCIIssuerUrl = issuerUrl
                            )
                        )
                    },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) }
                )
            }
            is AboutDestination -> NavEntry(key) {
                AboutScreen(
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    showToast = showToast
                )
            }
            is SettingsDestination -> NavEntry(key) {
                SettingsScreen(
                    walletClient = walletClient,
                    settingsModel = settingsModel,
                    isSigningOut = isSigningOut,
                    isSigningIn = isSigningIn,
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    onSignedInUserClicked = {
                        backStack.add(DeviceSessionsDestination)
                    },
                    onUseWithoutGoogleAccountClicked = {
                        backStack.add(SignOutConfirmationDialogDestination)
                    },
                    onSignInToGoogleClicked = {
                        coroutineScope.launch {
                            isSigningIn.value = true
                            onSignIn(
                                context,
                                walletClient,
                                signInWithGoogle,
                                backStack,
                                true,
                                false,
                            )
                            try {
                                walletClient.sharedData.value?.let {
                                    val preconsentSetting = if (settingsModel.preconsentForNewDocuments.value) {
                                        DocumentPreconsentSetting.NeverRequireConsent
                                    } else {
                                        DocumentPreconsentSetting.AlwaysRequireConsent
                                    }
                                    documentStore.syncWithSharedData(
                                        sharedData = it,
                                        mpzPassIsoMdocDomain = Domains.DOMAIN_MDOC_SOFTWARE,
                                        mpzPassSdJwtVcDomain = Domains.DOMAIN_SDJWT_SOFTWARE,
                                        mpzPassKeylessSdJwtVcDomain = Domains.DOMAIN_SDJWT_KEYLESS,
                                        mpzPassKeylessIsoMdocDomain = Domains.DOMAIN_MDOC_KEYLESS,
                                        walletClient = walletClient,
                                        initialPreconsentSetting = preconsentSetting,
                                        onDocumentOrderChanged = { order ->
                                            coroutineScope.launch {
                                                documentModel.setDocumentOrder(order)
                                            }
                                        }
                                    )
                                }
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                Logger.e(TAG, "Failed syncing shared data during sign in", e)
                            }
                            isSigningIn.value = false
                        }
                    },
                    onTrustedIssuersClicked = {
                        backStack.add(TrustedIssuersDestination)
                    },
                    onTrustedReadersClicked = {
                        backStack.add(TrustedVerifiersDestination)
                    },
                    onExternalNfcReadersClicked = {
                        backStack.add(ExternalNfcReadersDestination)
                    },
                    onActivityLoggingClicked = {
                        backStack.add(ActivityLoggingSettingsDestination)
                    },
                    onPreconsentSettingsClicked = {
                        backStack.add(PreconsentSettingsDestination)
                    },
                    onDeveloperSettingsClicked = {
                        backStack.add(DeveloperSettingsDestination)
                    },
                    onAboutClicked = {
                        backStack.add(AboutDestination)
                    },
                    showToast = showToast,
                )
            }
            is PreconsentSettingsDestination -> NavEntry(key) {
                PreconsentSettingsScreen(
                    settingsModel = settingsModel,
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    onApplyToAllClicked = {
                        backStack.add(ApplyPreconsentSettingsToAllConfirmationDialogDestination)
                    }
                )
            }
            is ApplyPreconsentSettingsToAllConfirmationDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                ConfirmationDialog(
                    title = stringResource(R.string.app_navigation_preconsent_apply_to_all_title),
                    textMarkdown = stringResource(R.string.app_navigation_preconsent_apply_to_all_text),
                    confirmButtonText = stringResource(R.string.app_navigation_preconsent_apply_to_all_confirm),
                    onDismissed = { backStack.removeAt(backStack.size - 1) },
                    onConfirmClicked = {
                        coroutineScope.launch {
                            try {
                                val setting = if (settingsModel.preconsentForNewDocuments.value) {
                                    DocumentPreconsentSetting.NeverRequireConsent
                                } else {
                                    DocumentPreconsentSetting.AlwaysRequireConsent
                                }
                                for (document in documentStore.listDocuments()) {
                                    document.setPreconsentSetting(setting)
                                }
                            } catch (e: Throwable) {
                                if (e is CancellationException) throw e
                                Logger.e(TAG, "Error applying pre-consent setting to all documents", e)
                            }
                            backStack.removeAt(backStack.size - 1)
                        }
                    }
                )
            }
            is ExternalNfcReadersDestination -> NavEntry(key) {
                ExternalNfcReadersScreen(
                    externalNfcReaderStore = externalNfcReaderStore,
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    onReaderClicked = { readerId ->
                        backStack.add(ExternalNfcReaderDestination(readerId))
                    }
                )
            }
            is ExternalNfcReaderDestination -> NavEntry(key) {
                val readerId = (key as ExternalNfcReaderDestination).readerId
                var showRemoveConfirmationDialog by remember { mutableStateOf(false) }

                if (showRemoveConfirmationDialog) {
                    ConfirmationDialog(
                        title = stringResource(R.string.external_nfc_reader_remove_dialog_title),
                        textMarkdown = stringResource(R.string.external_nfc_reader_remove_dialog_text),
                        confirmButtonText = stringResource(R.string.external_nfc_reader_remove_button),
                        isDestructive = true,
                        onDismissed = { showRemoveConfirmationDialog = false },
                        onConfirmClicked = {
                            showRemoveConfirmationDialog = false
                            val reader = externalNfcReaderStore.readers.value.find { it.id == readerId }
                            if (reader != null) {
                                coroutineScope.launch {
                                    externalNfcReaderStore.removeReader(reader)
                                    backStack.removeAt(backStack.size - 1)
                                }
                            }
                        }
                    )
                }

                ExternalNfcReaderScreen(
                    externalNfcReaderStore = externalNfcReaderStore,
                    readerId = readerId,
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    onEditNameClicked = {
                        backStack.add(EditExternalNfcReaderNameDialogDestination(readerId))
                    },
                    onRemoveReaderClicked = {
                        showRemoveConfirmationDialog = true
                    }
                )
            }
            is EditExternalNfcReaderNameDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                val readerId = (key as EditExternalNfcReaderNameDialogDestination).readerId
                EditExternalNfcReaderNameDialog(
                    externalNfcReaderStore = externalNfcReaderStore,
                    readerId = readerId,
                    onDismiss = { backStack.removeAt(backStack.size - 1) }
                )
            }
            is DeviceSessionsDestination -> NavEntry(key) {
                DeviceSessionsScreen(
                    walletClient = walletClient,
                    onBackClicked = { backStack.removeAt(backStack.size - 1) }
                )
            }
            is ActivityLoggingSettingsDestination -> NavEntry(key) {
                @OptIn(ExperimentalPermissionsApi::class)
                val locationPermissionState = rememberPermissionState(
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) { isGranted ->
                    settingsModel.eventLoggingLocationEnabled.value = isGranted
                }
                ActivityLoggingSettingsScreen(
                    settingsModel = settingsModel,
                    onActivityLoggingEnabledToggled = { newEnabledValue ->
                        if (!newEnabledValue) {
                            backStack.add(SettingsActivityLogDisableConfirmationDialogDestination)
                        } else {
                            settingsModel.eventLoggingEnabled.value = true
                        }
                    },
                    onActivityLoggingLocationEnabledToggled = { newEnabledValue ->
                        if (newEnabledValue) {
                            @OptIn(ExperimentalPermissionsApi::class)
                            if (locationPermissionState.status.isGranted) {
                                settingsModel.eventLoggingLocationEnabled.value = true
                            } else {
                                locationPermissionState.launchPermissionRequest()
                            }
                        } else {
                            settingsModel.eventLoggingLocationEnabled.value = false
                        }
                    },
                    onActivityLogView = {
                        backStack.add(EventListDestination)
                    },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    showToast = showToast,
                )
            }
            is SettingsActivityLogDisableConfirmationDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                ConfirmationDialog(
                    title = stringResource(R.string.app_navigation_disable_activity_log_title),
                    textMarkdown = stringResource(R.string.app_navigation_disable_activity_log_text),
                    confirmButtonText = stringResource(R.string.app_navigation_disable_activity_log_confirm),
                    isDestructive = true,
                    onDismissed = { backStack.removeAt(backStack.size - 1) },
                    onConfirmClicked = {
                        coroutineScope.launch {
                            try {
                                eventLogger.deleteAllEvents()
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                Logger.e(TAG, "Error deleting activity log", e)
                                backStack.add(
                                    ErrorDialogDestination(
                                        title = context.getString(R.string.app_navigation_error_deleting_activity_log_title),
                                        textMarkdown = context.getString(R.string.app_navigation_error_deleting_activity_log_text)
                                    )
                                )
                            }
                            settingsModel.eventLoggingEnabled.value = false
                        }
                        backStack.removeAt(backStack.size - 1)
                    }
                )
            }
            is EventListDestination -> NavEntry(key) {
                EventListScreen(
                    eventLogger = eventLogger,
                    imageLoader = imageLoader,
                    documentModel = documentModel,
                    onDeleteAllEvents = { backStack.add(DeleteAllEventsConfirmationDialogDestination) },
                    onEventClicked = { event ->
                        backStack.add(EventViewerDestination(event.identifier))
                    },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    showToast = showToast
                )
            }
            is VerificationEventListDestination -> NavEntry(key) {
                VerificationEventListScreen(
                    eventLogger = eventLogger,
                    documentTypeRepository = documentTypeRepository,
                    zkSystemRepository = zkSystemRepository,
                    issuerTrustManager = issuerTrustManager,
                    onDeleteAllEvents = { backStack.add(DeleteAllEventsConfirmationDialogDestination) },
                    onEventClicked = { event ->
                        val queryDataItem = event.appData["query"]
                        if (queryDataItem != null) {
                            val query = Query.fromCbor(Cbor.encode(queryDataItem))
                            backStack.add(
                                VerificationShowResponseDestination(
                                    query = query,
                                    presentmentRecord = event.presentmentRecord,
                                    atTime = event.timestamp,
                                    eventIdentifier = event.identifier,
                                    telemetry = event.toTelemetry()
                                )
                            )
                        }
                    },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) }
                )
            }
            is DeleteAllEventsConfirmationDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                ConfirmationDialog(
                    title = stringResource(R.string.app_navigation_delete_all_events_title),
                    textMarkdown = stringResource(R.string.app_navigation_delete_all_events_text),
                    confirmButtonText = stringResource(R.string.app_navigation_delete_all_events_confirm),
                    isDestructive = true,
                    onDismissed = { backStack.removeAt(backStack.size - 1) },
                    onConfirmClicked = {
                        coroutineScope.launch {
                            try {
                                eventLogger.deleteAllEvents()
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                Logger.e(TAG, "Error deleting all events in activity log", e)
                                backStack.add(
                                    ErrorDialogDestination(
                                        title = context.getString(R.string.app_navigation_error_deleting_activity_log_title),
                                        textMarkdown = context.getString(R.string.app_navigation_error_deleting_activity_log_text)
                                    )
                                )
                            }
                        }
                        backStack.removeAt(backStack.size - 1)
                    }
                )
            }
            is DocumentEventListDestination -> NavEntry(key) {
                DocumentEventListScreen(
                    eventLogger = eventLogger,
                    documentId = key.documentId,
                    imageLoader = imageLoader,
                    documentModel = documentModel,
                    onDeleteAllEvents = {
                        backStack.add(
                            DeleteAllEventsForDocumentConfirmationDialogDestination(key.documentId)
                        )
                    },
                    onEventClicked = { event ->
                        backStack.add(EventViewerDestination(event.identifier))
                    },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    showToast = showToast
                )
            }
            is DeleteAllEventsForDocumentConfirmationDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                ConfirmationDialog(
                    title = stringResource(R.string.app_navigation_delete_all_events_for_document_title),
                    textMarkdown = stringResource(R.string.app_navigation_delete_all_events_for_document_text),
                    confirmButtonText = stringResource(R.string.app_navigation_delete_all_events_for_document_confirm),
                    isDestructive = true,
                    onDismissed = { backStack.removeAt(backStack.size - 1) },
                    onConfirmClicked = {
                        coroutineScope.launch {
                            try {
                                val eventsForDocument = eventLogger.getEvents().filter {
                                    it.isForDocumentId(key.documentId)
                                }
                                eventsForDocument.forEach { event ->
                                    eventLogger.deleteEvent(event)
                                }
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                Logger.e(TAG, "Error deleting events for a pass", e)
                                backStack.add(
                                    ErrorDialogDestination(
                                        title = context.getString(R.string.app_navigation_error_delete_events_for_document_title),
                                        textMarkdown = context.getString(R.string.app_navigation_error_delete_event_for_document_text)
                                    )
                                )
                            }
                        }
                        backStack.removeAt(backStack.size - 1)
                    }
                )
            }
            is EventViewerDestination -> NavEntry(key) {
                EventViewerScreen(
                    eventLogger = eventLogger,
                    eventId = key.eventId,
                    documentTypeRepository = documentTypeRepository,
                    documentModel = documentModel,
                    imageLoader = imageLoader,
                    onEventDelete = {
                        backStack.add(DeleteEventConfirmationDialogDestination(key.eventId))
                    },
                    onViewCertificateChain = { certChain ->
                        backStack.add(CertificateViewerDestination.create(certChain))
                    },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    promptModel = promptModel,
                    showToast = showToast,
                    zkSystemRepository = zkSystemRepository,
                    issuerTrustManager = issuerTrustManager,
                    settingsModel = settingsModel,
                    onDeveloperExtrasClicked = { presentmentRecord, query, atTime, telemetry ->
                        backStack.add(
                            VerificationShowResponseDeveloperExtrasDestination(
                                query = query,
                                presentmentRecord = presentmentRecord,
                                atTime = atTime,
                                telemetry = telemetry
                            )
                        )
                    },
                    onViewCbor = { title, cborBytes ->
                        backStack.add(CborViewerDestination.create(title, cborBytes))
                    },
                    onViewJson = { title, jsonString ->
                        backStack.add(JsonViewerDestination.create(title, jsonString))
                    },
                    onViewJwt = { title, jwtString ->
                        backStack.add(JwtViewerDestination.create(title, jwtString))
                    },
                )
            }
            is DeleteEventConfirmationDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                ConfirmationDialog(
                    title = stringResource(R.string.app_navigation_delete_event_title),
                    textMarkdown = stringResource(R.string.app_navigation_delete_event_text),
                    confirmButtonText = stringResource(R.string.app_navigation_delete_event_confirm),
                    isDestructive = true,
                    onDismissed = { backStack.removeAt(backStack.size - 1) },
                    onConfirmClicked = {
                        coroutineScope.launch {
                            try {
                                val event = eventLogger.getEvents().find { it.identifier == key.eventId }
                                eventLogger.deleteEvent(event!!)
                                backStack.removeAt(backStack.size - 1)
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                Logger.e(TAG, "Error deleting event", e)
                                backStack.add(
                                    ErrorDialogDestination(
                                        title = context.getString(R.string.app_navigation_error_delete_event_title),
                                        textMarkdown = context.getString(R.string.app_navigation_error_delete_event_text)
                                    )
                                )
                            }
                        }
                        backStack.removeAt(backStack.size - 1)
                    }
                )
            }
            is SignInClearEncryptionKeyDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                SignInClearEncryptionKeyDialog(
                    onConfirm = {
                        backStack.removeAt(backStack.size - 1)
                        coroutineScope.launch {
                            isSigningIn.value = true
                            onSignIn(
                                context,
                                walletClient,
                                signInWithGoogle,
                                backStack,
                                true,
                                true,
                            )
                            isSigningIn.value = false
                        }
                    },
                    onDismissed = { backStack.removeAt(backStack.size - 1) }
                )
            }
            is DeveloperSettingsDestination -> NavEntry(key) {
                DeveloperSettingsScreen(
                    walletClient = walletClient,
                    settingsModel = settingsModel,
                    onCorruptEncryptionKeyClicked = {
                        coroutineScope.launch {
                            try {
                                signInWithGoogle.corruptEncryptionKey(walletClient.signedInUser.value!!.id)
                                backStack.add(
                                    ErrorDialogDestination(
                                        title = context.getString(R.string.app_navigation_corrupt_key_success_title),
                                        textMarkdown = context.getString(R.string.app_navigation_corrupt_key_success_text)
                                    )
                                )
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                Logger.e(TAG, "Error corrupting encryption key", e)
                                backStack.add(
                                    ErrorDialogDestination(
                                        title = context.getString(R.string.app_navigation_corrupt_key_error_title),
                                        textMarkdown = context.getString(
                                            R.string.app_navigation_corrupt_key_error_text,
                                            e.toString()
                                        )
                                    )
                                )
                            }
                        }
                    },
                    onConfigureWalletBackendClicked = {
                        backStack.add(DeveloperSettingsConfigureWalletBackendDialogDestination)
                    },
                    onSelectFaceMatcherClicked = {
                        backStack.add(DeveloperSettingsSelectFaceMatcherDialogDestination)
                    },
                    onRunFirstTimeSetupClicked = {
                        backStack.clear()
                        backStack.add(SetupWelcomeScreenDestination)
                    },
                    onClearAppDataClicked = {
                        backStack.add(DeveloperSettingsClearAppDataDialogDestination)
                    },
                    onClearReaderKeys = {
                        coroutineScope.launch {
                            walletClient.clearReaderKeys()
                            walletClient.refreshReaderKeys()
                        }
                    },
                    onClearRevocationCache = {
                        coroutineScope.launch {
                            revocationChecker.clearCache()
                            showToast(context.getString(R.string.dev_settings_clear_revocation_cache_success))
                        }
                    },
                    onRunPeriodicBookkeeping = {
                        coroutineScope.launch {
                            val success = app.refreshWallet(
                                reason = RefreshReason.DEVELOPER_SETTINGS
                            )
                            val msg = if (success) {
                                context.getString(R.string.dev_settings_periodic_bookkeeping_success)
                            } else {
                                context.getString(R.string.dev_settings_periodic_bookkeeping_failed)
                            }
                            showToast(msg)
                        }
                    },
                    onDeveloperModeDocumentationClicked = {
                        backStack.add(DeveloperModeDocumentationDestination)
                    },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    showToast = showToast
                )
            }
            is DeveloperAddSelfSignedDocumentDestination -> NavEntry(key) {
                DeveloperAddSelfSignedDocumentScreen(
                    documentStore = documentStore,
                    secureArea = secureArea,
                    userIssuerTrustManager = app.userIssuerTrustManager,
                    settingsModel = settingsModel,
                    documentTypeRepository = documentTypeRepository,
                    onDocumentCreated = { document ->
                        backStack.clear()
                        backStack.add(WalletDestination())
                        backStack.add(
                            WalletDestination(
                                documentId = document.identifier,
                                justAddedAtMillis = Clock.System.now().toEpochMilliseconds(),
                            )
                        )
                    },
                    onBackClicked = {
                        backStack.removeAt(backStack.size - 1)
                    },
                    showToast = showToast
                )
            }
            is DeveloperModeDocumentationDestination -> NavEntry(key) {
                DeveloperModeDocumentationScreen(
                    onBackClicked = { backStack.removeAt(backStack.size - 1) }
                )
            }
            is DeveloperSettingsClearAppDataDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                ConfirmationDialog(
                    title = context.getString(R.string.dev_settings_clear_app_data_dialog_title),
                    textMarkdown = context.getString(R.string.dev_settings_clear_app_data_dialog_text),
                    confirmButtonText = context.getString(R.string.dev_settings_clear_app_data_dialog_confirm),
                    isDestructive = true,
                    onDismissed = { backStack.removeAt(backStack.size - 1) },
                    onConfirmClicked = {
                        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                        am.clearApplicationUserData()
                    }
                )
            }
            is DeveloperSettingsSelectFaceMatcherDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                val choices = remember {
                    app.faceMatcherRepository.all.map { it.displayName } + listOf("None")
                }
                DeveloperSettingsSelectFaceMatcherDialog(
                    settingsModel = settingsModel,
                    choices = choices,
                    onSelected = { selectedMatcher ->
                        settingsModel.presentmentFaceMatcher.value = selectedMatcher
                    },
                    onDismissed = { backStack.removeAt(backStack.size - 1) }
                )
            }
            is DeveloperSettingsConfigureWalletBackendDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                DeveloperSettingsConfigureWalletBackendDialog(
                    settingsModel = settingsModel,
                    onConfirmed = { walletBackendUrl ->
                        val newUrl = walletBackendUrl ?: BuildConfig.BACKEND_URL
                        if (newUrl != walletClient.url) {
                            coroutineScope.launch {
                                try {
                                    onSignOut(
                                        walletClient,
                                        settingsModel,
                                        signInWithGoogle
                                    )
                                } catch (e: Exception) {
                                    if (e is CancellationException) throw e
                                    Logger.w(
                                        TAG,
                                        "Ignoring exception when signing out for new wallet server",
                                        e
                                    )
                                }
                                documentStore.listDocumentIds().forEach {
                                    documentStore.deleteDocument(it)
                                }
                                backStack.add(
                                    DeveloperSettingsConnectToWalletServerDialogDestination(
                                        walletBackendUrl = walletBackendUrl
                                    )
                                )
                            }
                        } else {
                            backStack.removeAt(backStack.size - 1)
                        }
                    },
                    onDismissed = {
                        backStack.removeAt(backStack.size - 1)
                    },
                )
            }
            is DeveloperSettingsConnectToWalletServerDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                DeveloperSettingsConnectToWalletServerDialog(
                    walletClient = walletClient,
                    settingsModel = settingsModel,
                    newWalletBackendUrl = key.walletBackendUrl,
                    onSuccess = {
                        backStack.removeAt(backStack.size - 1)
                        backStack.removeAt(backStack.size - 1)
                    },
                    onFailed = { error ->
                        showToast("$error")
                        backStack.removeAt(backStack.size - 1)
                    },
                    onDismissed = {
                        backStack.removeAt(backStack.size - 1)
                    }
                )
            }
            is SignOutConfirmationDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                SignOutConfirmationDialog(
                    onConfirmed = {
                        backStack.removeAt(backStack.size - 1)
                        coroutineScope.launch {
                            isSigningOut.value = true
                            try {
                                onSignOut(
                                    walletClient,
                                    settingsModel,
                                    signInWithGoogle
                                )
                            } catch (e: WalletClientBackendUnreachableException) {
                                // This happens when signing out and the wallet backend is
                                // unreachable, as the very last step of signing out. Don't
                                // bother the user with this
                                Logger.w(
                                    TAG,
                                    "Ignoring WalletBackendUnreachableException when signing out",
                                    e
                                )
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                Logger.e(TAG, "Error signing out", e)
                                backStack.add(
                                    ErrorDialogDestination(
                                        title = context.getString(R.string.app_navigation_error_signing_out_title),
                                        textMarkdown = context.getString(
                                            R.string.app_navigation_error_signing_out_text,
                                            e.toString()
                                        )
                                    )
                                )
                            }
                            documentStore.listDocumentIds().forEach {
                                documentStore.deleteDocument(it)
                            }
                            isSigningOut.value = false
                        }
                    },
                    onDismissed = {
                        backStack.removeAt(backStack.size - 1)
                    },
                )
            }
            is ErrorDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                ErrorDialog(
                    title = key.title,
                    textMarkdown = key.textMarkdown,
                    onDismissed = {
                        backStack.removeAt(backStack.size - 1)
                    }
                )
            }
            is InfoDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                InfoDialog(
                    title = key.title,
                    textMarkdown = key.textMarkdown,
                    onDismissed = {
                        backStack.removeAt(backStack.size - 1)
                    }
                )
            }
            is TrustedIssuersDestination -> NavEntry(key) {
                TrustManagerScreen(
                    builtIn = backendIssuerTrustManagerModel,
                    user = userIssuerTrustManagerModel,
                    isVical = true,
                    imageLoader = imageLoader,
                    onTrustEntryClicked = { trustManagerId, trustEntryId ->
                        backStack.add(
                            TrustEntryDestination(
                                trustManagerId = trustManagerId,
                                trustEntryId = trustEntryId
                            )
                        )
                    },
                    onTrustEntryAdded = { trustManagerId, trustEntryId ->
                        backStack.add(
                            TrustEntryDestination(
                                trustManagerId = trustManagerId,
                                trustEntryId = trustEntryId,
                                justImported = true
                            )
                        )
                    },
                    onTrustEntryImportError = { errorTitle, errorMessage ->
                        backStack.add(
                            ErrorDialogDestination(
                                title = errorTitle,
                                textMarkdown = errorMessage
                            )
                        )
                    },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    showToast = showToast
                )
            }
            is TrustedVerifiersDestination -> NavEntry(key) {
                TrustManagerScreen(
                    builtIn = backendReaderTrustManagerModel,
                    user = userReaderTrustManagerModel,
                    isVical = false,
                    imageLoader = imageLoader,
                    onTrustEntryClicked = { trustManagerId, trustEntryId ->
                        backStack.add(
                            TrustEntryDestination(
                                trustManagerId = trustManagerId,
                                trustEntryId = trustEntryId
                            )
                        )
                    },
                    onTrustEntryAdded = { trustManagerId, trustEntryId ->
                        backStack.add(
                            TrustEntryDestination(
                                trustManagerId = trustManagerId,
                                trustEntryId = trustEntryId,
                                justImported = true
                            )
                        )
                    },
                    onTrustEntryImportError = { errorTitle, errorMessage ->
                        backStack.add(
                            ErrorDialogDestination(
                                title = errorTitle,
                                textMarkdown = errorMessage
                            )
                        )
                    },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    showToast = showToast
                )
            }
            is TrustEntryDestination -> NavEntry(key) {
                TrustEntryScreen(
                    trustManagerModel = getTrustManagerModelFromId(key.trustManagerId),
                    trustEntryId = key.trustEntryId,
                    justImported = key.justImported,
                    imageLoader = imageLoader,
                    onViewSignerCertificateChain = { certificateChain ->
                        backStack.add(
                            CertificateViewerDestination.create(certificateChain)
                        )
                    },
                    onViewVicalEntry = { certNum ->
                        backStack.add(
                            TrustEntryVicalEntryDestination(
                                trustManagerId = key.trustManagerId,
                                trustEntryId = key.trustEntryId,
                                vicalCertNumber = certNum
                            )
                        )
                    },
                    onViewRicalEntry = { certNum ->
                        backStack.add(
                            TrustEntryRicalEntryDestination(
                                trustManagerId = key.trustManagerId,
                                trustEntryId = key.trustEntryId,
                                ricalCertNumber = certNum
                            )
                        )
                    },
                    onEditClicked = {
                        backStack.add(
                            TrustEntryEditDestination(
                                trustManagerId = key.trustManagerId,
                                trustEntryId = key.trustEntryId,
                            )
                        )
                    },
                    onShowInfoDialog = { title, textMarkdown ->
                        backStack.add(
                            InfoDialogDestination(
                                title = title,
                                textMarkdown = textMarkdown
                            )
                        )
                    },
                    onShowErrorDialog = { title, textMarkdown ->
                        backStack.add(
                            ErrorDialogDestination(
                                title = title,
                                textMarkdown = textMarkdown
                            )
                        )
                    },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    showToast = showToast,
                    onViewCbor = { title, cborBytes ->
                        backStack.add(CborViewerDestination.create(title, cborBytes))
                    },
                )
            }
            is TrustEntryEditDestination -> NavEntry(key) {
                TrustEntryEditScreen(
                    trustManagerModel = getTrustManagerModelFromId(key.trustManagerId),
                    trustEntryId = key.trustEntryId,
                    imageLoader = imageLoader,
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    showToast = showToast,
                )
            }
            is TrustEntryVicalEntryDestination -> NavEntry(key) {
                TrustEntryVicalEntryScreen(
                    trustManagerModel = getTrustManagerModelFromId(key.trustManagerId),
                    vicalTrustEntryId = key.trustEntryId,
                    certNum = key.vicalCertNumber,
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    onViewCbor = { title, cborBytes ->
                        backStack.add(CborViewerDestination.create(title, cborBytes))
                    },
                )
            }
            is TrustEntryRicalEntryDestination -> NavEntry(key) {
                TrustEntryRicalEntryScreen(
                    trustManagerModel = getTrustManagerModelFromId(key.trustManagerId),
                    ricalTrustEntryId = key.trustEntryId,
                    certNum = key.ricalCertNumber,
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    onViewCbor = { title, cborBytes ->
                        backStack.add(CborViewerDestination.create(title, cborBytes))
                    },
                )
            }
            is CertificateViewerDestination -> NavEntry(key) {
                when (val dataItem = Cbor.decode(key.certificateData.fromBase64Url())) {
                    is CborArray -> CertificateViewerScreen(
                        x509CertChain = X509CertChain.fromDataItem(dataItem),
                        onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    )
                    else -> CertificateViewerScreen(
                        x509Cert = X509Cert.fromDataItem(dataItem),
                        onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    )
                }
            }
            is CborViewerDestination -> NavEntry(key) {
                CborViewerScreen(
                    title = key.title,
                    cborBytes = key.cborEncoded.fromBase64Url(),
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                )
            }
            is JsonViewerDestination -> NavEntry(key) {
                JsonViewerScreen(
                    title = key.title,
                    jsonString = key.jsonString,
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                )
            }
            is JwtViewerDestination -> NavEntry(key) {
                JwtViewerScreen(
                    title = key.title,
                    jwtString = key.jwtString,
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                )
            }

            is RequestVerificationDestination -> NavEntry(key) {
                val context = LocalContext.current
                RequestVerificationScreen(
                    walletClient = walletClient,
                    storage = storage,
                    settingsModel = settingsModel,
                    externalNfcReaderStore = externalNfcReaderStore,
                    documentModel = documentModel,
                    promptModel = promptModel,
                    documentTypeRepository = documentTypeRepository,
                    zkSystemRepository = zkSystemRepository,
                    issuerTrustManager = issuerTrustManager,
                    eventLogger = eventLogger,
                    onSelectVerificationTypeClicked = { backStack.add(SelectVerificationTypeDestination) },
                    onSelectNfcReaderClicked = { backStack.add(SelectExternalNfcReaderDestination) },
                    onRequestVerificationAdvancedOptionsClicked = { backStack.add(RequestVerificationAdvancedOptionsDestination) },
                    onScanQrClicked = {
                        proximityReaderModel.reset()
                        backStack.add(VerificationProximityTransferDestination(ProximityScanMode.QR))
                    },
                    onScanNfcClicked = { nfcOnly ->
                        coroutineScope.launch {
                            val selectedReaderId = settingsModel.selectedExternalNfcReaderId.value
                            if (selectedReaderId != null) {
                                val reader = externalNfcReaderStore.readers.value.find { it.id == selectedReaderId }
                                val state = reader?.observeState()?.first()
                                if (reader == null || state == ExternalNfcReaderState.NOT_CONNECTED) {
                                    backStack.add(
                                        ErrorDialogDestination(
                                            title = context.getString(R.string.request_verification_reader_not_connected_title),
                                            textMarkdown = context.getString(R.string.request_verification_reader_not_connected_message)
                                        )
                                    )
                                    return@launch
                                }
                            }
                            proximityReaderModel.reset()
                            backStack.add(
                                VerificationProximityTransferDestination(
                                    initialScanMode = ProximityScanMode.NFC,
                                    nfcOnly = nfcOnly
                                )
                            )
                        }
                    },
                    onGenerateVerificationLinkClicked = {
                        coroutineScope.launch {
                            try {
                                val verificationLink = generateVerificationLink(
                                    walletClient = walletClient,
                                    settingsModel = settingsModel,
                                    storage = storage,
                                    secureArea = secureArea,
                                )
                                shareVerificationLink(context, verificationLink)
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                showToast(context.getString(R.string.verification_link_generate_error, e.message ?: e.toString()))
                                Logger.e(TAG, "Error generating verification link", e)
                            }
                        }
                    },
                    onViewVerificationClicked = { query, presentmentRecord, atTime, showNotTrusted, telemetry, eventIdentifier ->
                        backStack.add(VerificationShowResponseDestination(
                            query = query,
                            presentmentRecord = presentmentRecord,
                            atTime = atTime,
                            eventIdentifier = eventIdentifier,
                            telemetry = telemetry
                        ))
                    },
                    onDeletePendingVerificationClicked = { requestId ->
                        backStack.add(DeletePendingVerificationConfirmationDialogDestination(requestId))
                    },
                    refreshTrigger = backStack.size,
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    onVerificationHistoryClicked = { backStack.add(VerificationEventListDestination) },
                    showToast = showToast
                )
            }
            is DeletePendingVerificationConfirmationDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                val context = LocalContext.current
                ConfirmationDialog(
                    title = stringResource(R.string.request_verification_delete_pending_title),
                    textMarkdown = stringResource(R.string.request_verification_delete_pending_text),
                    confirmButtonText = stringResource(R.string.request_verification_delete_confirm),
                    isDestructive = true,
                    onDismissed = { backStack.removeAt(backStack.size - 1) },
                    onConfirmClicked = {
                        val requestId = key.requestId
                        coroutineScope.launch {
                            try {
                                walletClient.deleteVerificationRequest(requestId)
                                deleteVerification(storage, requestId)
                            } catch (e: Exception) {
                                Logger.e(TAG, "Failed to delete pending request", e)
                                Logger.e(TAG, "Error deleting pending request", e)
                                showToast(context.getString(R.string.request_verification_failed_delete_request, e.message))
                            } finally {
                                backStack.removeAt(backStack.size - 1)
                            }
                        }
                    }
                )
            }
            is RequestVerificationFromMdocUrlDestination -> NavEntry(key) {
                RequestVerificationFromMdocUrlScreen(
                    walletClient = walletClient,
                    settingsModel = settingsModel,
                    documentModel = documentModel,
                    onSelectVerificationTypeClicked = { backStack.add(SelectVerificationTypeDestination) },
                    onContinueClicked = {
                        coroutineScope.launch {
                            proximityReaderModel.reset()
                            handleQrCodeScanned(
                                mdocUrl = key.mdocUrl,
                                proximityReaderModel = proximityReaderModel
                            )
                            backStack.add(VerificationProximityTransferDestination(ProximityScanMode.NONE))
                            if (backStack.size >= 3) {
                                // We were at [Wallet, MdocUrl, Transfer]. Remove MdocUrl.
                                backStack.removeAt(backStack.size - 2)
                            } else if (backStack.size == 2) {
                                // We were at [MdocUrl, Transfer]. Replace MdocUrl with Wallet at bottom.
                                backStack.add(0, WalletDestination())
                                backStack.removeAt(1)
                            }
                        }
                    },
                    onBackClicked = {
                        if (backStack.size > 1) {
                            backStack.removeAt(backStack.size - 1)
                        } else {
                            backStack.clear()
                            backStack.add(WalletDestination())
                        }
                    }
                )
            }
            is RequestVerificationAdvancedOptionsDestination -> NavEntry(key) {
                RequestVerificationAdvancedOptionsScreen(
                    settingsModel = settingsModel,
                    onIssuerIdentifiersClicked = { backStack.add(RequestVerificationIssuerIdentifiersDestination) },
                    onCustomReaderAuthenticationClicked = { backStack.add(RequestVerificationCustomReaderAuthenticationDestination) },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) }
                )
            }
            is RequestVerificationCustomReaderAuthenticationDestination -> NavEntry(key) {
                val context = LocalContext.current
                RequestVerificationCustomReaderAuthenticationScreen(
                    settingsModel = settingsModel,
                    onImportPkcs12 = { bytes ->
                        coroutineScope.launch {
                            try {
                                val (keyPair, certChain) = Pkcs12.fromDer(bytes)
                                if (!keyPair.isSigningKey()) {
                                    keyPair.close()
                                    throw IllegalArgumentException("PKCS#12 private key does not support signing")
                                }
                                settingsModel.customVerificationReaderKey.value = keyPair
                                settingsModel.customVerificationReaderCertChain.value = certChain
                            } catch (_: Pkcs12WrongPassphraseException) {
                                backStack.add(Pkcs12PassphraseDialogDestination(pkcs12Data = bytes))
                            } catch (_: IllegalArgumentException) {
                                backStack.add(
                                    ErrorDialogDestination(
                                        title = context.getString(R.string.request_verification_custom_reader_auth_error_title),
                                        textMarkdown = context.getString(R.string.request_verification_custom_reader_auth_error_invalid_file)
                                    )
                                )
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                Logger.w(TAG, "Error importing PKCS#12 file", e)
                                backStack.add(
                                    ErrorDialogDestination(
                                        title = context.getString(R.string.request_verification_custom_reader_auth_error_title),
                                        textMarkdown = e.message ?: e.toString()
                                    )
                                )
                            }
                        }
                    },
                    onDeleteClicked = {
                        backStack.add(DeleteCustomReaderKeyConfirmationDialogDestination)
                    },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) }
                )
            }
            is Pkcs12PassphraseDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                val context = LocalContext.current
                Pkcs12PassphraseDialog(
                    errorMessage = key.errorMessage,
                    onDismiss = { backStack.removeAt(backStack.size - 1) },
                    onConfirm = { passphrase ->
                        val pkcs12Bytes = key.pkcs12Data
                        coroutineScope.launch {
                            try {
                                val (keyPair, certChain) = Pkcs12.fromDer(pkcs12Bytes, passphrase)
                                if (!keyPair.isSigningKey()) {
                                    keyPair.close()
                                    throw IllegalArgumentException("PKCS#12 private key does not support signing")
                                }
                                settingsModel.customVerificationReaderKey.value = keyPair
                                settingsModel.customVerificationReaderCertChain.value = certChain
                                backStack.removeAt(backStack.size - 1)
                            } catch (_: Pkcs12WrongPassphraseException) {
                                backStack.removeAt(backStack.size - 1)
                                backStack.add(
                                    Pkcs12PassphraseDialogDestination(
                                        pkcs12Data = pkcs12Bytes,
                                        errorMessage = context.getString(R.string.request_verification_custom_reader_auth_error_wrong_passphrase)
                                    )
                                )
                            } catch (_: IllegalArgumentException) {
                                backStack.removeAt(backStack.size - 1)
                                backStack.add(
                                    ErrorDialogDestination(
                                        title = context.getString(R.string.request_verification_custom_reader_auth_error_title),
                                        textMarkdown = context.getString(R.string.request_verification_custom_reader_auth_error_invalid_file)
                                    )
                                )
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                Logger.w(TAG, "Error importing PKCS#12 file", e)
                                backStack.removeAt(backStack.size - 1)
                                backStack.add(
                                    ErrorDialogDestination(
                                        title = context.getString(R.string.request_verification_custom_reader_auth_error_title),
                                        textMarkdown = e.message ?: e.toString()
                                    )
                                )
                            }
                        }
                    }
                )
            }
            is DeleteCustomReaderKeyConfirmationDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                ConfirmationDialog(
                    title = stringResource(R.string.request_verification_custom_reader_auth_delete_dialog_title),
                    textMarkdown = stringResource(R.string.request_verification_custom_reader_auth_delete_dialog_desc),
                    confirmButtonText = stringResource(R.string.request_verification_custom_reader_auth_delete_dialog_confirm),
                    onDismissed = { backStack.removeAt(backStack.size - 1) },
                    onConfirmClicked = {
                        settingsModel.customVerificationReaderKey.value = null
                        settingsModel.customVerificationReaderCertChain.value = null
                        backStack.removeAt(backStack.size - 1)
                    },
                    isDestructive = true
                )
            }
            is RequestVerificationIssuerIdentifiersDestination -> NavEntry(key) {
                RequestVerificationIssuerIdentifiersScreen(
                    settingsModel = settingsModel,
                    backendIssuerTrustManagerModel = backendIssuerTrustManagerModel,
                    userIssuerTrustManagerModel = userIssuerTrustManagerModel,
                    issuerTrustManager = issuerTrustManager,
                    imageLoader = imageLoader,
                    onAddIssuerIdentifierClicked = { backStack.add(AddIssuerIdentifierDialogDestination) },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) }
                )
            }
            is AddIssuerIdentifierDialogDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                AddIssuerIdentifierDialog(
                    settingsModel = settingsModel,
                    onDismiss = { backStack.removeAt(backStack.size - 1) }
                )
            }
            is SelectVerificationTypeDestination -> NavEntry(key) {
                SelectVerificationTypeScreen(
                    settingsModel = settingsModel,
                    onCustomAgeClicked = {
                        backStack.add(SelectCustomAgeDestination)
                    },
                    onUserDefinedClicked = { index ->
                        backStack.add(SelectUserDefinedQueryDestination(index))
                    },
                    onImportUserDefinedClicked = {
                        backStack.add(ImportUserDefinedQueryUrlDestination)
                    },
                    onBackClicked = { backStack.removeAt(backStack.size - 1) }
                )
            }
            is SelectExternalNfcReaderDestination -> NavEntry(key) {
                SelectExternalNfcReaderScreen(
                    settingsModel = settingsModel,
                    externalNfcReaderStore = externalNfcReaderStore,
                    onBackClicked = { backStack.removeAt(backStack.size - 1) }
                )
            }
            is SelectCustomAgeDestination -> NavEntry(
                key = key,
                metadata = DialogSceneStrategy.dialog()
            ) {
                SelectCustomAgeDialog(
                    onDismissed = { backStack.removeAt(backStack.size - 1) },
                    onConfirmed = { age ->
                        settingsModel.readerQuery.value = AgeOverQuery(age)
                        backStack.removeAt(backStack.size - 1)
                    }
                )
            }
            is SelectUserDefinedQueryDestination -> NavEntry(key) {
                val userDefinedQueries by settingsModel.userDefinedQueries.collectAsState()
                org.multipaz.wallet.android.ui.verification.SelectUserDefinedQueryScreen(
                    initialQuery = key.index?.let { userDefinedQueries.getOrNull(it) } ?: key.importedQuery,
                    onBackClicked = { backStack.removeAt(backStack.size - 1) },
                    onSaved = { userDefinedQuery ->
                        settingsModel.saveUserDefinedQuery(key.index, userDefinedQuery)
                        backStack.removeAt(backStack.size - 1)
                    },
                    onDeleted = key.index?.let { index ->
                        {
                            settingsModel.deleteUserDefinedQuery(index)
                            backStack.removeAt(backStack.size - 1)
                        }
                    }
                )
            }

            is VerificationProximityTransferDestination -> NavEntry(key) {
                VerificationProximityTransferScreen(
                    proximityReaderModel = proximityReaderModel,
                    walletClient = walletClient,
                    secureArea = secureArea,
                    settingsModel = settingsModel,
                    externalNfcReaderStore = externalNfcReaderStore,
                    promptModel = promptModel,
                    initialScanMode = key.initialScanMode,
                    nfcOnly = key.nfcOnly,
                    onNfcHandover = { scanResult ->
                        handleNfcHandover(
                            scanResult = scanResult,
                            proximityReaderModel = proximityReaderModel
                        )
                        scanResult
                    },
                    onQrCodeScanned = { qrCode ->
                        handleQrCodeScanned(
                            mdocUrl = qrCode,
                            proximityReaderModel = proximityReaderModel
                        )
                    },
                    onBackClicked = {
                        backStack.removeAt(backStack.size - 1)
                    },
                    onTransferComplete = { presentmentRecord, result ->
                        val query = settingsModel.readerQuery.value
                        val engagementType = result.nfcHandoverType?.toEngagementType() ?: EngagementType.QR_CODE
                        val event = EventVerificationIso18013Proximity(
                            appData = mapOf("query" to Cbor.decode(query.toCbor())),
                            presentmentRecord = presentmentRecord,
                            engagementType = engagementType,
                            durationNfcTapToEngagement = result.durationNfcTapToEngagement,
                            durationEngagementReceivedToRequestSent = result.durationEngagementReceivedToRequestSent,
                            durationRequestSentToResponseReceived = result.durationRequestSentToResponseReceived,
                            durationScanningTime = result.durationScanningTime,
                            transportStats = result.transportStats,
                        )
                        val telemetry = result.toTelemetry()
                        coroutineScope.launch {
                            val eventId = if (settingsModel.verificationStoreResponse.value) {
                                try {
                                    val loggedEvent = eventLogger.addEvent(event)
                                    loggedEvent?.identifier
                                } catch (e: Exception) {
                                    Logger.e(TAG, "Failed to log proximity verification event", e)
                                    null
                                }
                            } else null
                            backStack.removeAt(backStack.size - 1)
                            backStack.add(VerificationShowResponseDestination(
                                query = query,
                                presentmentRecord = presentmentRecord,
                                atTime = Clock.System.now(),
                                eventIdentifier = eventId,
                                telemetry = telemetry
                            ))
                        }
                    },
                    onTransferError = {
                        backStack.removeAt(backStack.size - 1)
                        backStack.add(VerificationProximityTransferErrorDestination)
                    },
                )
            }
            is VerificationProximityTransferErrorDestination -> NavEntry(key) {
                VerificationProximityTransferErrorScreen(
                    onAnimationComplete = {
                        backStack.removeAt(backStack.size - 1)
                    }
                )
            }
            is VerificationShowResponseDestination -> NavEntry(key) {
                VerificationShowResponseScreen(
                    query = key.query,
                    presentmentRecord = key.presentmentRecord,
                    atTime = Instant.fromEpochMilliseconds(key.atTimeMillis),
                    documentTypeRepository = documentTypeRepository,
                    zkSystemRepository = zkSystemRepository,
                    issuerTrustManager = issuerTrustManager,
                    builtInIssuerTrustManagerModel = backendIssuerTrustManagerModel,
                    userIssuerTrustManagerModel = userIssuerTrustManagerModel,
                    settingsModel = settingsModel,
                    imageLoader = imageLoader,
                    promptModel = promptModel,
                    eventLogger = eventLogger,
                    eventIdentifier = key.eventIdentifier,
                    revocationChecker = revocationChecker,
                    onTrustEntryClicked = { trustManagerId, trustEntryId ->
                        backStack.add(
                            TrustEntryDestination(
                                trustManagerId = trustManagerId,
                                trustEntryId = trustEntryId
                            )
                        )
                    },
                    onDeveloperExtrasClicked = {
                        backStack.add(VerificationShowResponseDeveloperExtrasDestination(
                            query = key.query,
                            presentmentRecord = key.presentmentRecord,
                            atTime = Instant.fromEpochMilliseconds(key.atTimeMillis),
                            telemetry = key.telemetry
                        ))
                    },
                    onViewCbor = { title, cborBytes ->
                        backStack.add(CborViewerDestination.create(title, cborBytes))
                    },
                    onBackClicked = {
                        backStack.removeAt(backStack.size - 1)
                    },
                    onEventDelete = key.eventIdentifier?.let { eventId ->
                        {
                            backStack.add(DeleteEventConfirmationDialogDestination(eventId))
                        }
                    }
                )
            }
            is VerificationShowResponseDeveloperExtrasDestination -> NavEntry(key) {
                VerificationShowResponseDeveloperExtrasScreen(
                    query = key.query,
                    presentmentRecord = key.presentmentRecord,
                    atTime = Instant.fromEpochMilliseconds(key.atTimeMillis),
                    telemetry = key.telemetry,
                    issuerTrustManager = issuerTrustManager,
                    settingsModel = settingsModel,
                    documentTypeRepository = documentTypeRepository,
                    zkSystemRepository = zkSystemRepository,
                    revocationChecker = revocationChecker,
                    onBackClicked = {
                        backStack.removeAt(backStack.size - 1)
                    },
                    onViewCertChain = { certChain ->
                        backStack.add(CertificateViewerDestination.create(certChain))
                    },
                    onViewCbor = { title, cborBytes ->
                        backStack.add(CborViewerDestination.create(title, cborBytes))
                    },
                    onViewJson = { title, jsonString ->
                        backStack.add(JsonViewerDestination.create(title, jsonString))
                    },
                    onViewJwt = { title, jwtString ->
                        backStack.add(JwtViewerDestination.create(title, jwtString))
                    }
                )
            }
            else -> importUserDefinedQueryEntry(
                key = key,
                backStack = backStack,
                settingsModel = settingsModel,
                provisioningModel = provisioningModel,
                walletClient = walletClient
            )
        }
    }
}

private fun PrivateKey.isSigningKey(): Boolean = when (this) {
    is EcPrivateKey -> curve.defaultSigningAlgorithmFullySpecified.isSigning
    is RsaPrivateKey -> true
    is MlDsaPrivateKey -> true
    is HybridPrivateKey -> true
    is MlKemPrivateKey -> false
    is HybridKemPrivateKey -> false
}