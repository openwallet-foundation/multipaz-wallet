package org.multipaz.wallet.android.ui.document

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.jsonPrimitive
import org.multipaz.claim.Claim
import org.multipaz.claim.JsonClaim
import org.multipaz.claim.MdocClaim
import org.multipaz.compose.decodeImage
import org.multipaz.compose.items.SegmentedItemHeadingAndContent
import org.multipaz.compose.items.SegmentedItemHeadingAndText
import org.multipaz.documenttype.DocumentAttributeType
import org.multipaz.util.fromBase64Url
import org.multipaz.wallet.android.ui.verification.DisplayNodeItem
import org.multipaz.wallet.android.ui.verification.rememberDisplayStrings
import org.multipaz.wallet.client.verification.display.DISPLAY_PATH_SEPARATOR
import org.multipaz.wallet.client.verification.display.DisplayNode
import org.multipaz.wallet.client.verification.display.buildDisplayNode

/**
 * A composable item that displays a claim within a segmented item list.
 *
 * If the claim is of type [DocumentAttributeType.Picture], it decodes the image bytes and renders
 * the image. Dates, date-times and claims with a set of options are rendered with [Claim.render], so
 * they are formatted and options are shown by name. Other values are shown as text, or as nested key-value
 * pairs for maps, objects and arrays, see [buildDisplayNode]. This also covers claims whose type is not known,
 * or does not match their value, as with document types synthesized from issuer metadata.
 *
 * @param claim The [Claim] to display.
 * @param heading The heading to display above the claim value, defaulting to [Claim.displayName].
 * @param modifier The modifier to apply to the item.
 * @param timeZone The time zone to use when rendering date/time values, defaulting to current system default.
 * @param nestedDisplayNameOf gets the name to show for a value nested in the claim, given its path, or `null` to
 *   fall back to its key.
 * @param image shown at the start of the item, for instance an icon.
 */
@Composable
fun SegmentedItemListClaim(
    claim: Claim,
    heading: String = claim.displayName,
    modifier: Modifier = Modifier,
    timeZone: TimeZone = TimeZone.currentSystemDefault(),
    nestedDisplayNameOf: (path: String) -> String? = { null },
    image: @Composable () -> Unit = {},
) {
    when (claim.attribute?.type) {
        DocumentAttributeType.Picture -> ClaimPicture(claim, heading, modifier)
        DocumentAttributeType.Date,
        DocumentAttributeType.DateTime,
        is DocumentAttributeType.StringOptions,
        is DocumentAttributeType.IntegerOptions -> SegmentedItemHeadingAndText(
            heading = heading,
            text = claim.render(timeZone),
            modifier = modifier,
            image = image
        )
        else -> {
            val strings = rememberDisplayStrings()
            val node = remember(claim, heading, strings) {
                val displayNameOf = { path: String -> nestedDisplayNameOf(path) }
                when (claim) {
                    is MdocClaim -> buildDisplayNode(claim.dataElementName, claim.value, displayNameOf, strings)
                    is JsonClaim -> buildDisplayNode(
                        claimName = claim.claimPath.joinToString(DISPLAY_PATH_SEPARATOR) { it.jsonPrimitive.content },
                        value = claim.value,
                        displayNameOf = displayNameOf,
                        strings = strings
                    )
                }.withLabel(heading)
            }
            DisplayNodeItem(node = node, modifier = modifier, image = image)
        }
    }
}

private fun DisplayNode.withLabel(label: String): DisplayNode = when (this) {
    is DisplayNode.Field -> copy(label = label)
    is DisplayNode.Group -> copy(label = label)
    is DisplayNode.Image -> copy(label = label)
}

@Composable
private fun ClaimPicture(claim: Claim, heading: String, modifier: Modifier) {
    val img = try {
        val bytes = when (claim) {
            is MdocClaim -> claim.value.asBstr
            is JsonClaim -> claim.value.jsonPrimitive.content.fromBase64Url()
        }
        decodeImage(bytes)
    } catch (err: Exception) {
        if (err is CancellationException) throw err
        SegmentedItemHeadingAndText(
            heading = heading,
            text = "Image decoding: $err",
            modifier = modifier
        )
        null
    }
    if (img != null) {
        SegmentedItemHeadingAndContent(
            heading = heading,
            modifier = modifier,
            content = {
                Image(
                    bitmap = img,
                    contentDescription = null,
                    alignment = Alignment.TopStart,
                    modifier = Modifier.fillMaxWidth().size(250.dp),
                )
            }
        )
    }
}
