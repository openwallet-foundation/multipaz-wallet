package org.multipaz.wallet.client.verification.display

import kotlinx.io.bytestring.ByteString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import org.multipaz.cbor.Bstr
import org.multipaz.cbor.Cbor
import org.multipaz.cbor.CborArray
import org.multipaz.cbor.CborDouble
import org.multipaz.cbor.CborFloat
import org.multipaz.cbor.CborInt
import org.multipaz.cbor.CborMap
import org.multipaz.cbor.DataItem
import org.multipaz.cbor.IndefLengthBstr
import org.multipaz.cbor.IndefLengthTstr
import org.multipaz.cbor.Simple
import org.multipaz.cbor.Tagged
import org.multipaz.cbor.Tstr
import org.multipaz.cbor.toCdn
import org.multipaz.cbor.toDataItem
import org.multipaz.wallet.client.verification.isJpeg2000
import org.multipaz.wallet.client.verification.isJpegOrPng
import kotlin.time.Instant

// Values nested deeper than this are shown in CBOR diagnostic notation instead of as nested key-value pairs.
private const val MAX_DEPTH = 16

/**
 * Separates the components of the path of a value nested in a data element, see [buildDisplayNode].
 */
const val DISPLAY_PATH_SEPARATOR = "."

/**
 * A received value laid out as nested key-value pairs, so it can be shown to people.
 */
sealed class DisplayNode {
    /** The label of the node. */
    abstract val label: String

    /**
     * A value which can be shown as text.
     *
     * @property value the value as text.
     */
    data class Field(override val label: String, val value: String) : DisplayNode()

    /**
     * A value made of other values, such as a map or an array of maps.
     *
     * @property children the values it is made of.
     */
    data class Group(override val label: String, val children: List<DisplayNode>) : DisplayNode()

    /**
     * A JPEG or PNG image, such as a portrait.
     *
     * @property encoded the encoded image.
     */
    data class Image(override val label: String, val encoded: ByteString) : DisplayNode()
}

/**
 * Texts used when turning values into [DisplayNode]s, so the caller can localize them.
 *
 * @property yes shown for the boolean `true`.
 * @property no shown for the boolean `false`.
 * @property none shown for `null`, `undefined` and empty arrays.
 * @property listSeparator put between the values of an array of simple values.
 * @property binary gets the text shown for binary data which is not an image, given its size in bytes.
 * @property item gets the label of an element of an array, given its 1-based position and the size of the array.
 */
data class DisplayStrings(
    val yes: String,
    val no: String,
    val none: String,
    val listSeparator: String,
    val binary: (size: Int) -> String,
    val item: (position: Int, count: Int) -> String
)

/**
 * Turns the value of an ISO mdoc data element into a [DisplayNode].
 *
 * Maps become groups, arrays of simple values become a single field, other arrays become a group with one numbered
 * entry per element, full-date and date-time tags become dates, encoded CBOR is decoded, and JPEG and PNG images
 * are kept as images.
 *
 * Labels are looked up with [displayNameOf] by path. The path of a data element is its identifier, and the path of
 * a value nested in it is made of the identifier followed by the keys leading to the value, separated by
 * [DISPLAY_PATH_SEPARATOR], leaving out array positions. For instance the `relationship` key of each map in the
 * array `members` has the path `members.relationship`, which corresponds to the claims path pointer
 * `[namespace, "members", null, "relationship"]` of OpenID4VCI. When there is no name for the path of a nested
 * value, the name of the data element with the same identifier as its key is used, and then the key itself.
 *
 * @param dataElement the identifier of the data element.
 * @param value the value of the data element.
 * @param displayNameOf gets the name to show for a path in the namespace of the data element, or `null` if none.
 * @param strings the texts to use.
 * @return the node.
 */
fun buildDisplayNode(
    dataElement: String,
    value: DataItem,
    displayNameOf: (path: String) -> String?,
    strings: DisplayStrings
): DisplayNode = value.toDisplayNode(
    label = displayNameOf(dataElement) ?: dataElement,
    path = dataElement,
    labelOf = { path, key -> displayNameOf(path) ?: displayNameOf(key) ?: key },
    strings = strings,
    depth = 0
)

/**
 * Turns the value of a JSON claim, such as a claim of an IETF SD-JWT VC, into a [DisplayNode].
 *
 * This works as [buildDisplayNode] does for ISO mdoc data elements, with the claim name in place of the data element
 * identifier. Objects become groups and arrays are shown as for CBOR.
 *
 * @param claimName the name of the claim.
 * @param value the value of the claim.
 * @param displayNameOf gets the name to show for a path, or `null` if none.
 * @param strings the texts to use.
 * @return the node.
 */
fun buildDisplayNode(
    claimName: String,
    value: JsonElement,
    displayNameOf: (path: String) -> String?,
    strings: DisplayStrings
): DisplayNode = buildDisplayNode(claimName, value.toDataItem(), displayNameOf, strings)

private val DATE_TAGS = setOf(Tagged.FULL_DATE_STRING, Tagged.DATE_TIME_STRING, Tagged.DATE_TIME_NUMBER)

private fun JsonElement.toDataItem(): DataItem = when (this) {
    is JsonObject -> CborMap(entries.associateTo(linkedMapOf()) { (key, value) -> key.toDataItem() to value.toDataItem() })
    is JsonArray -> CborArray(mapTo(mutableListOf()) { it.toDataItem() })
    JsonNull -> Simple.NULL
    is JsonPrimitive -> when {
        isString -> content.toDataItem()
        booleanOrNull != null -> booleanOrNull!!.toDataItem()
        longOrNull != null -> longOrNull!!.toDataItem()
        doubleOrNull != null -> doubleOrNull!!.toDataItem()
        else -> content.toDataItem()
    }
}

private fun DataItem.toDisplayNode(
    label: String,
    path: String,
    labelOf: (path: String, key: String) -> String,
    strings: DisplayStrings,
    depth: Int
): DisplayNode {
    if (depth >= MAX_DEPTH) {
        return DisplayNode.Field(label, cdnOrString())
    }
    return when (this) {
        is CborMap -> DisplayNode.Group(
            label,
            items.map { (key, value) ->
                val keyText = if (key is Tstr) key.value else key.cdnOrString()
                val keyPath = path + DISPLAY_PATH_SEPARATOR + keyText
                value.toDisplayNode(labelOf(keyPath, keyText), keyPath, labelOf, strings, depth + 1)
            }
        )
        is CborArray -> when {
            items.isEmpty() -> DisplayNode.Field(label, strings.none)
            items.all { it.isSimpleValue() } -> DisplayNode.Field(
                label,
                items.joinToString(strings.listSeparator) { it.toText(strings) }
            )
            // Array positions are not part of the path, so all elements are labelled alike.
            else -> DisplayNode.Group(
                label,
                items.mapIndexed { index, item ->
                    item.toDisplayNode(strings.item(index + 1, items.size), path, labelOf, strings, depth + 1)
                }
            )
        }
        is Tagged -> when (tagNumber) {
            Tagged.ENCODED_CBOR -> {
                val decoded = (taggedItem as? Bstr)?.let { runCatching { Cbor.decode(it.value) }.getOrNull() }
                decoded?.toDisplayNode(label, path, labelOf, strings, depth + 1)
                    ?: DisplayNode.Field(label, toText(strings))
            }
            in DATE_TAGS -> DisplayNode.Field(label, toText(strings))
            else -> taggedItem.toDisplayNode(label, path, labelOf, strings, depth + 1)
        }
        is Bstr -> if (isJpegOrPng(value) && !isJpeg2000(value)) {
            DisplayNode.Image(label, ByteString(value))
        } else {
            DisplayNode.Field(label, toText(strings))
        }
        else -> DisplayNode.Field(label, toText(strings))
    }
}

// Whether the value is shown as a single line of text, so an array of them fits in one field.
private fun DataItem.isSimpleValue(): Boolean = when (this) {
    is CborMap, is CborArray -> false
    is Bstr -> !isJpegOrPng(value)
    is Tagged -> tagNumber != Tagged.ENCODED_CBOR && taggedItem.isSimpleValue()
    else -> true
}

private fun DataItem.toText(strings: DisplayStrings): String = when (this) {
    is Tstr -> value
    is IndefLengthTstr -> chunks.joinToString("")
    is CborInt -> asNumber.toString()
    is CborFloat -> value.toString()
    is CborDouble -> value.toString()
    is Bstr -> strings.binary(value.size)
    is IndefLengthBstr -> strings.binary(chunks.sumOf { it.size })
    is Simple -> when (this) {
        Simple.TRUE -> strings.yes
        Simple.FALSE -> strings.no
        Simple.NULL, Simple.UNDEFINED -> strings.none
        else -> cdnOrString()
    }
    is Tagged -> when (tagNumber) {
        Tagged.FULL_DATE_STRING -> runCatching { asDateString.toString() }.getOrElse { taggedItem.toText(strings) }
        Tagged.DATE_TIME_STRING -> runCatching { asDateTimeString.toString() }.getOrElse { taggedItem.toText(strings) }
        Tagged.DATE_TIME_NUMBER -> (taggedItem as? CborInt)?.let { Instant.fromEpochSeconds(it.asNumber).toString() }
            ?: taggedItem.toText(strings)
        else -> taggedItem.toText(strings)
    }
    else -> cdnOrString()
}

private fun DataItem.cdnOrString(): String = try {
    toCdn()
} catch (_: Throwable) {
    toString()
}
