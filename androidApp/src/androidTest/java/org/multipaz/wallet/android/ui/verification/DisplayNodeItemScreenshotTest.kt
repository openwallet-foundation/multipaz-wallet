package org.multipaz.wallet.android.ui.verification

import android.graphics.Bitmap
import android.os.Bundle
import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.multipaz.cbor.DataItem
import org.multipaz.cbor.Simple
import org.multipaz.cbor.Tstr
import org.multipaz.cbor.addCborMap
import org.multipaz.cbor.buildCborArray
import org.multipaz.cbor.toCdn
import org.multipaz.cbor.toDataItemFullDate
import org.multipaz.claim.MdocClaim
import org.multipaz.compose.branding.Branding
import org.multipaz.compose.items.SegmentedItemHeadingAndText
import org.multipaz.compose.items.SegmentedItemList
import org.multipaz.documenttype.DocumentAttribute
import org.multipaz.documenttype.DocumentAttributeType
import org.multipaz.wallet.android.R
import org.multipaz.wallet.android.ui.document.SegmentedItemListClaim
import org.multipaz.wallet.client.verification.display.DisplayStrings
import org.multipaz.wallet.client.verification.display.buildDisplayNode
import java.io.ByteArrayOutputStream

private const val EXPORT_CHUNK_SIZE = 60_000

/**
 * Renders received data elements as the response screen showed them before [DisplayNodeItem] and as it shows them
 * now, and claims as the document screens show them. Run with `-e exportFiles true` to get the images as Base64 chunks in the instrumentation status output.
 */
@RunWith(AndroidJUnit4::class)
class DisplayNodeItemScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val namespace = "org.example.residence.1"

    private val elements: Map<String, DataItem> = linkedMapOf(
        "family_name" to Tstr("Smith"),
        "given_name" to Tstr("John"),
        "address" to Tstr("123 Main Street, Springfield"),
        "household_members" to buildCborArray {
            addCborMap {
                put("family_name", "Smith")
                put("given_name", "John")
                put("relationship", "Head")
            }
            addCborMap {
                put("family_name", "Smith")
                put("given_name", "Jane")
                put("relationship", "Spouse")
            }
        }
    )

    // As imported from issuer metadata, including the claims path ["org.example.residence.1",
    // "household_members", null, "relationship"].
    private val displayNames = mapOf(
        "family_name" to "Family name",
        "given_name" to "Given name",
        "address" to "Address",
        "household_members" to "Household members",
        "household_members.relationship" to "Relationship to head"
    )

    @Test
    fun before() = capture("response-elements-before.png") {
        SegmentedItemList(title = "Namespace: $namespace") {
            elements.forEach { (dataElement, value) ->
                SegmentedItemHeadingAndText(heading = dataElement, text = value.toCdn())
            }
        }
    }

    @Test
    fun after() = capture("response-elements-after.png") {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val strings = DisplayStrings(
            yes = context.getString(R.string.verification_show_response_value_yes),
            no = context.getString(R.string.verification_show_response_value_no),
            none = context.getString(R.string.verification_show_response_value_none),
            listSeparator = context.getString(R.string.verification_show_response_value_list_separator),
            binary = { context.getString(R.string.verification_show_response_value_binary, it) },
            item = { position, count ->
                context.getString(R.string.verification_show_response_value_item, position, count)
            }
        )
        SegmentedItemList(title = "Namespace: $namespace") {
            elements.forEach { (dataElement, value) ->
                DisplayNodeItem(buildDisplayNode(dataElement, value, { displayNames[it] }, strings))
            }
        }
    }

    @Test
    fun documentClaims() = capture("document-claims.png") {
        // As shown for a document type synthesized from issuer metadata, where every claim has the String type.
        val claims = elements + ("birth_date" to LocalDate(1980, 4, 1).toDataItemFullDate()) +
            ("is_head" to Simple.TRUE)
        val names = displayNames + mapOf("birth_date" to "Date of birth", "is_head" to "Head of household")
        SegmentedItemList {
            claims.forEach { (dataElement, value) ->
                val claim = MdocClaim(
                    displayName = names[dataElement] ?: dataElement,
                    attribute = DocumentAttribute(
                        type = DocumentAttributeType.String,
                        identifier = dataElement,
                        displayName = names[dataElement] ?: dataElement,
                        description = ""
                    ),
                    docType = "org.example.residence",
                    namespaceName = namespace,
                    dataElementName = dataElement,
                    value = value
                )
                SegmentedItemListClaim(claim = claim, nestedDisplayNameOf = { names[it] })
            }
        }
    }

    private fun capture(name: String, content: @Composable () -> Unit) {
        composeRule.setContent {
            Branding.Default.theme {
                Column(
                    modifier = Modifier
                        .width(400.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(16.dp)
                ) {
                    content()
                }
            }
        }
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        assertTrue(bitmap.width > 0 && bitmap.height > 0)
        exportIfRequested(name, bitmap)
    }

    private fun exportIfRequested(name: String, bitmap: Bitmap) {
        if (InstrumentationRegistry.getArguments().getString("exportFiles") != "true") {
            return
        }
        val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        Base64.encodeToString(bytes, Base64.NO_WRAP).chunked(EXPORT_CHUNK_SIZE).forEachIndexed { index, chunk ->
            InstrumentationRegistry.getInstrumentation().sendStatus(
                0,
                Bundle().apply {
                    putString("exportFile", name)
                    putInt("exportIndex", index)
                    putString("exportChunk", chunk)
                }
            )
        }
    }
}
