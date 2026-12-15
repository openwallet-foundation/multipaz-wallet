package org.multipaz.wallet.android.ui.document

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import org.multipaz.wallet.android.R
import org.multipaz.wallet.android.ui.AppBackButton
import org.multipaz.wallet.android.ui.AppMediumTopAppBar
import org.multipaz.revocation.IdentifierList
import org.multipaz.revocation.RevocationCheckState
import org.multipaz.revocation.RevocationChecker
import org.multipaz.revocation.RevocationInfo
import org.multipaz.revocation.RevocationStatus
import org.multipaz.revocation.StatusList
import org.multipaz.revocation.getRevocationInfo
import org.multipaz.trustmanagement.TrustManagerInterface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.io.bytestring.decodeToString
import kotlinx.serialization.json.jsonPrimitive
import org.multipaz.cbor.Cbor
import org.multipaz.cbor.Tagged
import org.multipaz.claim.JsonClaim
import org.multipaz.claim.MdocClaim
import org.multipaz.claim.organizeByNamespace
import org.multipaz.compose.datetime.formattedDateTime
import org.multipaz.compose.document.CredentialInfo
import org.multipaz.compose.document.DocumentModel
import org.multipaz.compose.items.SegmentedItemCenteredText
import org.multipaz.compose.items.SegmentedItemHeadingAndText
import org.multipaz.compose.items.SegmentedItemList
import org.multipaz.cose.Cose
import org.multipaz.cose.CoseNumberLabel
import org.multipaz.credential.Credential
import org.multipaz.credential.SecureAreaBoundCredential
import org.multipaz.crypto.X509CertChain
import org.multipaz.mdoc.credential.MdocCredential
import org.multipaz.sdjwt.credential.SdJwtVcCredential
import org.multipaz.util.Logger
import org.multipaz.util.toHex
import kotlin.time.Duration
import org.multipaz.securearea.AndroidKeystoreKeyInfo
import org.multipaz.securearea.software.SoftwareKeyInfo
import org.multipaz.securearea.cloud.CloudKeyInfo
import org.multipaz.wallet.android.ui.Note

private const val TAG = "CredentialInfoScreen"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CredentialInfoScreen(
    documentModel: DocumentModel,
    documentId: String,
    credentialId: String,
    revocationChecker: RevocationChecker,
    issuerTrustManager: TrustManagerInterface,
    onBackClicked: () -> Unit,
    onViewCertificateChain: (certChain: X509CertChain) -> Unit,
    onViewCbor: ((title: String, cborBytes: ByteArray) -> Unit)? = null,
    onViewJwt: ((title: String, jwtString: String) -> Unit)? = null,
    showToast: (message: String) -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    var showDeleteConfirmationDialog by remember { mutableStateOf(false) }

    val documentInfos = documentModel.documentInfos.collectAsState().value
    val documentInfo = documentInfos.find { it.document.identifier == documentId }
    val credentialInfo = documentInfo?.credentialInfos?.find { it.credential.identifier == credentialId  }

    if (showDeleteConfirmationDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmationDialog = false },
            title = {
                Text(text = stringResource(R.string.credential_info_delete_pending_title))
            },
            text = {
                Text(text = stringResource(R.string.credential_info_delete_pending_text))
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteConfirmationDialog = false }
                ) {
                    Text(text = stringResource(R.string.credential_info_delete_pending_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirmationDialog = false
                        coroutineScope.launch {
                            try {
                                documentInfo?.document?.deleteCredential(credentialId)
                                onBackClicked()
                            } catch (e: Throwable) {
                                if (e is CancellationException) throw e
                                Logger.e(TAG, "Failed to delete credential $credentialId", e)
                                showToast("Failed to delete credential: ${e.message}")
                            }
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text(text = stringResource(R.string.credential_info_delete_pending_confirm))
                }
            }
        )
    }

    val hazeState = remember { HazeState() }
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior(rememberTopAppBarState())
    Scaffold(
        modifier = Modifier
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .fillMaxSize(),
        topBar = {
            AppMediumTopAppBar(
                title = {
                    Text(stringResource(R.string.credential_info_title))
                },
                navigationIcon = {
                    AppBackButton(onClick = onBackClicked)
                },
                actions = {
                    if (credentialInfo != null && !credentialInfo.credential.isCertified) {
                        IconButton(onClick = { showDeleteConfirmationDialog = true }) {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = stringResource(R.string.credential_info_delete_pending_content_description)
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
                hazeState = hazeState
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(hazeState)
                .verticalScroll(rememberScrollState())
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = 16.dp
                ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(modifier = Modifier.height(padding.calculateTopPadding()))
            Note(
                markdownString = stringResource(R.string.credential_info_note)
            )
            if (credentialInfo != null) {
                SegmentedItemList() {
                    CredentialInfoSection(
                        credentialInfo = credentialInfo,
                        revocationChecker = revocationChecker,
                        issuerTrustManager = issuerTrustManager,
                        onViewCertificateChain = onViewCertificateChain,
                        onViewCbor = onViewCbor,
                        onViewJwt = onViewJwt,
                        showToast = showToast
                    )
                }
                if (credentialInfo.credential.isCertified) {
                    CredentialClaimsSection(credentialInfo, rememberIssuerClaimDisplayNames(documentInfo.document))
                }
            } else {
                SegmentedItemList {
                    SegmentedItemCenteredText(stringResource(R.string.credential_info_empty))
                }
            }
        }
    }
}

@Composable
private fun CredentialInfoSection(
    credentialInfo: CredentialInfo,
    revocationChecker: RevocationChecker,
    issuerTrustManager: TrustManagerInterface,
    onViewCertificateChain: (certChain: X509CertChain) -> Unit,
    onViewCbor: ((title: String, cborBytes: ByteArray) -> Unit)? = null,
    onViewJwt: ((title: String, jwtString: String) -> Unit)? = null,
    showToast: (message: String) -> Unit
) {
    val coroutineScope = rememberCoroutineScope()

    SegmentedItemHeadingAndText(stringResource(R.string.credential_info_type), credentialInfo.credential.credentialType)
    SegmentedItemHeadingAndText(stringResource(R.string.credential_info_identifier), credentialInfo.credential.identifier)
    SegmentedItemHeadingAndText(stringResource(R.string.credential_info_domain), credentialInfo.credential.domain)
    SegmentedItemHeadingAndText(stringResource(R.string.credential_info_certified), if (credentialInfo.credential.isCertified) stringResource(R.string.credential_info_yes) else stringResource(R.string.credential_info_no))
    if (credentialInfo.credential.isCertified) {
        SegmentedItemHeadingAndText(
            stringResource(R.string.credential_info_valid_from),
            formattedDateTime(credentialInfo.credential.validFrom)
        )
        SegmentedItemHeadingAndText(
            stringResource(R.string.credential_info_valid_until),
            formattedDateTime(credentialInfo.credential.validUntil)
        )
        val (issuerDataText, onIssuerDataClicked) = when (credentialInfo.credential) {
            is MdocCredential -> Pair(
                "${"%,d".format(credentialInfo.credential.issuerProvidedData.size)} bytes of CBOR",
                if (onViewCbor != null) {
                    {
                        onViewCbor(
                            "Issuer provided data",
                            credentialInfo.credential.issuerProvidedData.toByteArray()
                        )
                    }
                } else null
            )
            is SdJwtVcCredential -> Pair(
                "${"%,d".format(credentialInfo.credential.issuerProvidedData.size)} bytes of SD-JWT",
                if (onViewJwt != null) {
                    {
                        onViewJwt(
                            "Issuer provided data",
                            credentialInfo.credential.issuerProvidedData.decodeToString()
                        )
                    }
                } else null
            )
            else -> Pair(
                "${"%,d".format(credentialInfo.credential.issuerProvidedData.size)} bytes",
                null
            )
        }
        SegmentedItemHeadingAndText(
            heading = "Issuer provided data",
            text = issuerDataText,
            showChevron = onIssuerDataClicked != null,
            modifier = if (onIssuerDataClicked != null) {
                Modifier.clickable { onIssuerDataClicked() }
            } else {
                Modifier
            }
        )
        SegmentedItemHeadingAndText("Usage Count", credentialInfo.credential.usageCount.toString())
        RevocationStatusSection(
            revocationChecker = revocationChecker,
            issuerTrustManager = issuerTrustManager,
            credential = credentialInfo.credential
        )
        when (credentialInfo.credential) {
            is MdocCredential -> {
                val issuerSigned = Cbor.decode(credentialInfo.credential.issuerProvidedData.toByteArray())
                val issuerAuth = issuerSigned["issuerAuth"].asCoseSign1
                val msoBytes = try {
                    Cbor.decode(issuerAuth.payload!!).asTagged.asBstr
                } catch (_: Throwable) {
                    issuerAuth.payload
                }
                if (msoBytes != null) {
                    SegmentedItemHeadingAndText(
                        heading = "Mobile Security Object (MSO)",
                        text = "${"%,d".format(msoBytes.size)} bytes of CBOR",
                        showChevron = onViewCbor != null,
                        modifier = if (onViewCbor != null) {
                            Modifier.clickable {
                                onViewCbor("Mobile Security Object (MSO)", msoBytes)
                            }
                        } else {
                            Modifier
                        }
                    )
                }
                SegmentedItemHeadingAndText(
                    "ISO mdoc DocType",
                    (credentialInfo.credential as MdocCredential).docType
                )
                SegmentedItemHeadingAndText(
                    showChevron = true,
                    heading = "ISO mdoc DS Key Certificate",
                    text = buildAnnotatedString {
                        withStyle(style = SpanStyle(color = MaterialTheme.colorScheme.secondary)) {
                            append("Click for details")
                        }
                    },
                    modifier = Modifier.clickable {
                        coroutineScope.launch {
                            val certChain =
                                issuerAuth.unprotectedHeaders[
                                    CoseNumberLabel(Cose.COSE_LABEL_X5CHAIN)
                                ]!!.asX509CertChain
                            onViewCertificateChain(certChain)
                        }
                    }
                )
            }

            is SdJwtVcCredential -> {
                SegmentedItemHeadingAndText(
                    "Verifiable Credential Type",
                    (credentialInfo.credential as SdJwtVcCredential).vct
                )
                // TODO: Show cert chain for key used to sign issuer-signed data. Involves
                //  getting this over the network as specified in section 5 "JWT VC Issuer Metadata"
                //  of https://datatracker.ietf.org/doc/draft-ietf-oauth-sd-jwt-vc/ ... how annoying
            }
        }
    }

    if (credentialInfo.credential is SecureAreaBoundCredential) {
        val keyInfo = credentialInfo.keyInfo
        SegmentedItemHeadingAndText(
            "Secure Area",
            (credentialInfo.credential as SecureAreaBoundCredential).secureArea.displayName
        )
        SegmentedItemHeadingAndText(
            "Secure Area Identifier",
            (credentialInfo.credential as SecureAreaBoundCredential).secureArea.identifier
        )
        if (keyInfo != null) {
            SegmentedItemHeadingAndText(
                "Device Key Algorithm",
                keyInfo.algorithm.description
            )
            when (keyInfo) {
                is AndroidKeystoreKeyInfo -> {
                    SegmentedItemHeadingAndText(
                        "Device Key in StrongBox",
                        if (keyInfo.isStrongBoxBacked) "Yes" else "No"
                    )
                    SegmentedItemHeadingAndText(
                        "Device Key User Auth Required",
                        if (keyInfo.isUserAuthenticationRequired) "Yes" else "No"
                    )
                    if (keyInfo.isUserAuthenticationRequired) {
                        val timeoutText = if (keyInfo.userAuthenticationTimeout == Duration.ZERO) {
                            "0 (Authenticate for every use)"
                        } else {
                            "${keyInfo.userAuthenticationTimeout.inWholeSeconds} s"
                        }
                        SegmentedItemHeadingAndText("Device Key User Auth Timeout", timeoutText)
                        val typesText = if (keyInfo.userAuthenticationTypes.isEmpty()) {
                            "None"
                        } else {
                            keyInfo.userAuthenticationTypes.joinToString(", ") { it.name }
                        }
                        SegmentedItemHeadingAndText("Device Key User Auth Types", typesText)
                    }
                    if (keyInfo.attestKeyAlias != null) {
                        SegmentedItemHeadingAndText("Device Key Attest Key Alias", keyInfo.attestKeyAlias!!)
                    }
                    if (keyInfo.validFrom != null) {
                        SegmentedItemHeadingAndText("Device Key Valid From", formattedDateTime(keyInfo.validFrom!!))
                    }
                    if (keyInfo.validUntil != null) {
                        SegmentedItemHeadingAndText("Device Key Valid Until", formattedDateTime(keyInfo.validUntil!!))
                    }
                }
                is SoftwareKeyInfo -> {
                    SegmentedItemHeadingAndText(
                        "Device Key Passphrase Protected",
                        if (keyInfo.isPassphraseProtected) "Yes" else "No"
                    )
                    SegmentedItemHeadingAndText(
                        "Device Key User Auth Required",
                        if (keyInfo.isUserAuthenticationRequired) "Yes" else "No"
                    )
                    if (keyInfo.isUserAuthenticationRequired) {
                        val typesText = if (keyInfo.userAuthenticationTypes.isEmpty()) {
                            "None"
                        } else {
                            keyInfo.userAuthenticationTypes.joinToString(", ") { it.name }
                        }
                        SegmentedItemHeadingAndText("Device Key User Auth Types", typesText)
                    }
                }
                is CloudKeyInfo -> {
                    SegmentedItemHeadingAndText(
                        "Device Key Passphrase Required",
                        if (keyInfo.isPassphraseRequired) "Yes" else "No"
                    )
                    SegmentedItemHeadingAndText(
                        "Device Key User Auth Required",
                        if (keyInfo.isUserAuthenticationRequired) "Yes" else "No"
                    )
                    if (keyInfo.isUserAuthenticationRequired) {
                        val typesText = if (keyInfo.userAuthenticationTypes.isEmpty()) {
                            "None"
                        } else {
                            keyInfo.userAuthenticationTypes.joinToString(", ") { it.name }
                        }
                        SegmentedItemHeadingAndText("Device Key User Auth Types", typesText)
                    }
                    if (keyInfo.validFrom != null) {
                        SegmentedItemHeadingAndText("Device Key Valid From", formattedDateTime(keyInfo.validFrom!!))
                    }
                    if (keyInfo.validUntil != null) {
                        SegmentedItemHeadingAndText("Device Key Valid Until", formattedDateTime(keyInfo.validUntil!!))
                    }
                }
            }
        }
        SegmentedItemHeadingAndText("Device Key Invalidated",
            buildAnnotatedString {
                if (credentialInfo.keyInvalidated) {
                    withStyle(style = SpanStyle(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )) {
                        append("YES")
                    }
                } else {
                    append("No")
                }
            })
        SegmentedItemHeadingAndText(
            showChevron = true,
            heading = "Device Key Attestation",
            text = buildAnnotatedString {
                withStyle(style = SpanStyle(color = MaterialTheme.colorScheme.secondary)) {
                    append("Click for details")
                }
            },
            modifier = Modifier.clickable {
                coroutineScope.launch {
                    val attestation = (credentialInfo.credential as SecureAreaBoundCredential).getAttestation()
                    if (attestation.certChain != null) {
                        onViewCertificateChain(attestation.certChain!!)
                    } else {
                        showToast("No attestation for Device Key")
                    }
                }
            }
        )
        if (credentialInfo.credential is MdocCredential && credentialInfo.credential.isCertified) {
            val keyAuthorizationsText = try {
                val mso = (credentialInfo.credential as MdocCredential).mso
                val authorizedNamespaces = mso.deviceKeyAuthorizedNamespaces
                val authorizedDataElements = mso.deviceKeyAuthorizedDataElements
                if (authorizedNamespaces.isEmpty() && authorizedDataElements.isEmpty()) {
                    AnnotatedString("None")
                } else {
                    buildAnnotatedString {
                        val allNamespaces = (authorizedNamespaces + authorizedDataElements.keys).distinct().sorted()
                        for ((index, ns) in allNamespaces.withIndex()) {
                            if (index > 0) {
                                append("\n")
                            }
                            append("• $ns")
                            if (ns in authorizedNamespaces) {
                                append("\n  - (all data elements)")
                            } else {
                                val elements = authorizedDataElements[ns] ?: emptyList()
                                for (elem in elements) {
                                    append("\n  - $elem")
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Logger.w(TAG, "Error getting MSO key authorizations", e)
                AnnotatedString("Error parsing MSO")
            }
            SegmentedItemHeadingAndText(
                heading = "Device Key Authorizations",
                text = keyAuthorizationsText
            )
        }
    } else {
        SegmentedItemHeadingAndText("Secure Area", "N/A")
    }
}

@Composable
private fun CredentialClaimsSection(
    credentialInfo: CredentialInfo,
    issuerClaimDisplayNames: IssuerClaimDisplayNames
) {
    when (credentialInfo.credential) {
        is MdocCredential -> {
            val mdocClaimsByNamespace = (credentialInfo.claims as List<MdocClaim>).organizeByNamespace()
            for ((namespace, claims) in mdocClaimsByNamespace) {
                SegmentedItemList(title = "Namespace $namespace") {
                    claims.forEach { claim ->
                        SegmentedItemListClaim(
                            claim = claim,
                            heading = claim.dataElementName,
                            nestedDisplayNameOf = { path -> issuerClaimDisplayNames.get(claim, path) }
                        )
                    }
                }
            }
        }
        else -> {
            SegmentedItemList(title = "Claims") {
                credentialInfo.claims.forEach { claim ->
                    val claimName = if (claim is JsonClaim) {
                        claim.claimPath.map { it.jsonPrimitive.content }.joinToString(".")
                    } else {
                        claim.displayName
                    }
                    SegmentedItemListClaim(
                        claim = claim,
                        heading = claimName,
                        nestedDisplayNameOf = { path -> issuerClaimDisplayNames.get(claim, path) }
                    )
                }
            }
        }
    }
}

@Composable
private fun RevocationStatusSection(
    revocationChecker: RevocationChecker,
    issuerTrustManager: TrustManagerInterface,
    credential: Credential
) {
    val coroutineScope = rememberCoroutineScope()
    val revocationData = remember { mutableStateOf<RevocationInfo?>(null) }

    LaunchedEffect(Unit) {
        coroutineScope.launch {
            revocationData.value = credential.getRevocationInfo(issuerTrustManager)
        }
    }
    val value = revocationData.value
    if (value != null) {
        RevocationCheckSection(revocationChecker, value)
    } else {
        SegmentedItemHeadingAndText(
            heading = "Revocation info",
            text = "Not found"
        )
    }
}

@Composable
private fun RevocationCheckSection(
    revocationChecker: RevocationChecker,
    revocationData: RevocationInfo
) {
    val coroutineScope = rememberCoroutineScope()
    val statusText = remember { mutableStateOf("Click to check status") }
    val heading = when (revocationData.revocationStatus) {
        is RevocationStatus.StatusList -> "Status List Revocation"
        is RevocationStatus.IdentifierList -> "Identifier List Revocation"
        else -> "Revocation info"
    }
    val detailsText = when (val status = revocationData.revocationStatus) {
        is RevocationStatus.StatusList -> {
            "Index: ${status.idx}\nUrl: ${status.uri}"
        }
        is RevocationStatus.IdentifierList -> {
            "Identifier: ${status.id.toByteArray().toHex()}\nUrl: ${status.uri}"
        }
        else -> "Unknown revocation data format"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                coroutineScope.launch {
                    val result = revocationChecker.check(
                        revocationStatus = revocationData.revocationStatus,
                        issuerCert = revocationData.certificate,
                        onlyTrusted = false
                    )
                    Logger.i(TAG, "RevocationCheckResult: $result")
                    val state = when (result.state) {
                        RevocationCheckState.VALID -> "Valid"
                        RevocationCheckState.INVALID -> "Invalid"
                        RevocationCheckState.SUSPENDED -> "Suspended"
                        RevocationCheckState.UNKNOWN -> "Unknown"
                    }
                    val trust = if (result.isTrusted) "Trusted" else "Not trusted"
                    statusText.value = if (result.error == null) {
                        "$state ($trust)"
                    } else {
                        "$state ($trust) [${result.error!!::class.simpleName}]"
                    }
                }
            }
    ) {
        SegmentedItemHeadingAndText(
            heading = heading,
            text = "$detailsText\n${statusText.value}"
        )
    }
}


