package org.multipaz.wallet.android.ui.trustmanagement

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.io.bytestring.ByteString
import org.multipaz.compose.certificateviewer.X509CertViewer
import org.multipaz.compose.items.SegmentedItemHeadingAndText
import org.multipaz.compose.items.SegmentedItemList
import org.multipaz.compose.trustmanagement.TrustEntryInfo
import org.multipaz.compose.trustmanagement.TrustManagerModel
import org.multipaz.trustmanagement.TrustEntryBasedTrustManager
import org.multipaz.wallet.android.R

/**
 * A Composable that displays the details of a specific individual certificate
 * embedded within a larger RICAL trust entry.
 *
 * @param trustManagerModel A [TrustManagerModel].
 * @param ricalTrustEntryId The identifier of the parent RICAL trust entry.
 * @param certNum The index position of the specific certificate within the RICAL's certificate list.
 */
@Composable
fun TrustEntryRicalEntryViewer(
    trustManagerModel: TrustManagerModel,
    ricalTrustEntryId: String,
    certNum: Int,
    onViewCbor: ((title: String, cborBytes: ByteString) -> Unit)? = null
) {
    val info = trustManagerModel.trustManagerInfos.collectAsState().value?.find {
        it.entry.identifier == ricalTrustEntryId
    } ?: return

    val rical = info.signedRical!!.rical
    val ricalCertInfo = rical.certificateInfos[certNum]

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ricalCertInfo.RenderIconWithFallback(size = 160.dp)

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = ricalCertInfo.displayNameWithFallback,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(16.dp))

        val hasEntryDetails = ricalCertInfo.name != null ||
            ricalCertInfo.type != null ||
            ricalCertInfo.issuingCountry != null ||
            ricalCertInfo.stateOrProvinceName != null ||
            ricalCertInfo.extensions.isNotEmpty()
        if (hasEntryDetails) {
            SegmentedItemList(
                title = stringResource(R.string.trust_entry_rical_entry_title)
            ) {
                ricalCertInfo.name?.let {
                    SegmentedItemHeadingAndText(
                        heading = stringResource(R.string.trust_entry_rical_entry_name),
                        text = it
                    )
                }
                ricalCertInfo.type?.let {
                    SegmentedItemHeadingAndText(
                        heading = stringResource(R.string.trust_entry_rical_entry_type),
                        text = it
                    )
                }
                ricalCertInfo.issuingCountry?.let {
                    SegmentedItemHeadingAndText(
                        heading = stringResource(R.string.trust_entry_rical_entry_issuing_country),
                        text = it
                    )
                }
                ricalCertInfo.stateOrProvinceName?.let {
                    SegmentedItemHeadingAndText(
                        heading = stringResource(R.string.trust_entry_rical_entry_state_or_province),
                        text = it
                    )
                }
                if (ricalCertInfo.extensions.isNotEmpty()) {
                    ItemWithExtensions(
                        heading = stringResource(R.string.trust_entry_rical_entry_extensions),
                        extensions = ricalCertInfo.extensions,
                        onViewCbor = onViewCbor
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }

        X509CertViewer(certificate = ricalCertInfo.certificate)
    }
}
