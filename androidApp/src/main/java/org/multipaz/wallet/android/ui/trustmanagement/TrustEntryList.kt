package org.multipaz.wallet.android.ui.trustmanagement

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import kotlinx.io.bytestring.encodeToByteString
import org.multipaz.compose.branding.Branding
import org.multipaz.compose.decodeImage
import org.multipaz.compose.items.SegmentedItemHeadingAndText
import org.multipaz.compose.items.segmentedItemList
import org.multipaz.compose.trustmanagement.TrustEntryInfo
import org.multipaz.compose.trustmanagement.TrustManagerModel
import org.multipaz.compose.trustmanagement.getDetails
import org.multipaz.trustmanagement.TrustEntry
import org.multipaz.trustmanagement.TrustEntryBasedTrustManager
import org.multipaz.trustmanagement.TrustEntryX509Cert

/**
 * Adds a list of trust entries managed in a [TrustEntryBasedTrustManager] into a [LazyListScope].
 *
 * It uses [LazyListScope.segmentedItemList] to display items lazily.
 *
 * @param trustEntryInfos The list of [TrustEntryInfo] to display, or `null` if loading.
 * @param title The title to display at the top of the list.
 * @param imageLoader a [ImageLoader].
 * @param loading A Composable to render when loading entries, normally a [SegmentedItemCenteredText].
 * @param noItems A Composable to render when the trust manager is empty, normally a [SegmentedItemCenteredText].
 * @param onTrustEntryClicked Callback invoked when a specific trust entry in the list is clicked.
 */
fun LazyListScope.trustEntryList(
    trustEntryInfos: List<TrustEntryInfo>?,
    title: String,
    imageLoader: ImageLoader,
    loading: @Composable () -> Unit = {},
    noItems: @Composable () -> Unit = {},
    onTrustEntryClicked: (trustEntry: TrustEntry) -> Unit,
) {
    if (trustEntryInfos == null) {
        segmentedItemList(count = 1, title = title) {
            loading()
        }
    } else if (trustEntryInfos.isEmpty()) {
        segmentedItemList(count = 1, title = title) {
            noItems()
        }
    } else {
        segmentedItemList(
            items = trustEntryInfos,
            title = title,
            key = { it.entry.identifier }
        ) { trustEntryInfo ->
            SegmentedItemHeadingAndText(
                modifier = Modifier.clickable { onTrustEntryClicked(trustEntryInfo.entry) },
                showChevron = true,
                image = {
                    trustEntryInfo.RenderImage(
                        size = 40.dp,
                        imageLoader = imageLoader
                    )
                },
                heading = trustEntryInfo.getDisplayName(),
                text = trustEntryInfo.entry.getDetails(trustEntryInfo.signedVical, trustEntryInfo.signedRical),
            )
        }
    }
}

/**
 * Renders the visual icon for a [TrustEntryInfo].
 *
 * This function first checks if a custom display icon is provided in the entry's metadata.
 * If present, it decodes and renders that image. If missing, it dynamically generates a
 * fallback avatar containing the initials of the entry's display name, set against a
 * deterministically colored circular background based on the name's hash.
 *
 * @param size The physical dimensions (width and height) of the rendered image.
 * @param imageLoader a [ImageLoader].
 * @param modifier The modifier to be applied to the resulting image or avatar box.
 */
@Composable
internal fun TrustEntryInfo.RenderImage(
    size: Dp,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier
) {
    entry.metadata.displayIcon?.let { displayIcon ->
        val bitmap = remember { decodeImage(displayIcon) }
        Image(
            modifier = modifier.size(size),
            bitmap = bitmap,
            contentDescription = null
        )
        return
    }

    entry.metadata.displayIconUrl?.let { displayIconUrl ->
        if (displayIconUrl.isNotEmpty()) {
            AsyncImage(
                modifier = modifier.size(size),
                model = displayIconUrl,
                imageLoader = imageLoader,
                contentScale = ContentScale.Crop,
                contentDescription = null
            )
            return
        }
    }

    Branding.Current.collectAsState().value.AvatarIcon(
        size = size,
        name = getDisplayName(),
        additionalData = when (entry) {
            is TrustEntryX509Cert -> (entry as TrustEntryX509Cert).certificate.subjectKeyIdentifier
            else -> entry.identifier.encodeToByteString()
        }
    )
}
