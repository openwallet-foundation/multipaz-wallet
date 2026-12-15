package org.multipaz.wallet.client.verification.display

import kotlinx.datetime.LocalDate
import kotlinx.io.bytestring.ByteString
import kotlinx.serialization.json.Json
import org.multipaz.cbor.Bstr
import org.multipaz.cbor.Cbor
import org.multipaz.cbor.DataItem
import org.multipaz.cbor.Simple
import org.multipaz.cbor.Tagged
import org.multipaz.cbor.Tstr
import org.multipaz.cbor.addCborMap
import org.multipaz.cbor.buildCborArray
import org.multipaz.cbor.buildCborMap
import org.multipaz.cbor.toDataItem
import org.multipaz.cbor.toDataItemFullDate
import kotlin.test.Test
import kotlin.test.assertEquals

class DisplayNodesTest {

    private val strings = DisplayStrings(
        yes = "Yes",
        no = "No",
        none = "None",
        listSeparator = ", ",
        binary = { "Binary ($it bytes)" },
        item = { position, count -> "$position of $count" }
    )

    private val names = mapOf(
        "family_name" to "Family name",
        "given_name" to "Given name",
        "household_members" to "Household members",
        "household_members.relationship" to "Relationship to head"
    )

    private fun node(dataElement: String, value: DataItem): DisplayNode =
        buildDisplayNode(dataElement, value, { names[it] }, strings)

    @Test
    fun simpleValues() {
        assertEquals(DisplayNode.Field("Family name", "Smith"), node("family_name", Tstr("Smith")))
        assertEquals(DisplayNode.Field("age", "42"), node("age", 42L.toDataItem()))
        assertEquals(DisplayNode.Field("is_adult", "Yes"), node("is_adult", Simple.TRUE))
        assertEquals(DisplayNode.Field("note", "None"), node("note", Simple.NULL))
        assertEquals(
            DisplayNode.Field("birth_date", "2000-01-02"),
            node("birth_date", LocalDate(2000, 1, 2).toDataItemFullDate())
        )
    }

    @Test
    fun arrayOfMapsBecomesNumberedGroupsLabelledByPath() {
        val members = buildCborArray {
            addCborMap {
                put("family_name", "Smith")
                put("relationship", "Head")
                put("birth_date", "1980-04-01")
            }
            addCborMap {
                put("given_name", "Alice")
            }
        }
        assertEquals(
            DisplayNode.Group(
                "Household members",
                listOf(
                    DisplayNode.Group(
                        "1 of 2",
                        listOf(
                            // No name for the path, so the name of the data element with the same identifier.
                            DisplayNode.Field("Family name", "Smith"),
                            // The name for the path household_members.relationship.
                            DisplayNode.Field("Relationship to head", "Head"),
                            // No name at all, so the key.
                            DisplayNode.Field("birth_date", "1980-04-01")
                        )
                    ),
                    DisplayNode.Group("2 of 2", listOf(DisplayNode.Field("Given name", "Alice")))
                )
            ),
            node("household_members", members)
        )
    }

    @Test
    fun nestedMapsExtendThePath() {
        val names = mapOf("address.locality" to "City")
        val address = buildCborMap {
            put("locality", "Springfield")
            put("postal_code", "12345")
        }
        assertEquals(
            DisplayNode.Group(
                "address",
                listOf(DisplayNode.Field("City", "Springfield"), DisplayNode.Field("postal_code", "12345"))
            ),
            buildDisplayNode("address", address, { names[it] }, strings)
        )
    }

    @Test
    fun arrayOfSimpleValuesBecomesOneField() {
        assertEquals(
            DisplayNode.Field("nationalities", "US, CA"),
            node("nationalities", buildCborArray {
                add("US")
                add("CA")
            })
        )
        assertEquals(DisplayNode.Field("empty", "None"), node("empty", buildCborArray {}))
    }

    @Test
    fun imagesAreKeptAndOtherBinaryIsSummarized() {
        val jpeg = ByteArray(600).also {
            it[0] = 0xFF.toByte()
            it[1] = 0xD8.toByte()
            it[2] = 0xFF.toByte()
        }
        assertEquals(DisplayNode.Image("portrait", ByteString(jpeg)), node("portrait", Bstr(jpeg)))
        assertEquals(DisplayNode.Field("signature", "Binary (10 bytes)"), node("signature", Bstr(ByteArray(10))))
    }

    @Test
    fun encodedCborIsDecoded() {
        val inner = buildCborMap { put("family_name", "Smith") }
        assertEquals(
            DisplayNode.Group("wrapped", listOf(DisplayNode.Field("Family name", "Smith"))),
            node("wrapped", Tagged(Tagged.ENCODED_CBOR, Bstr(Cbor.encode(inner))))
        )
    }

    @Test
    fun deeplyNestedValuesAreCut() {
        var value: DataItem = Tstr("leaf")
        repeat(20) {
            val inner = value
            value = buildCborArray {
                add(inner)
                add(buildCborMap { put("k", "v") })
            }
        }
        var depth = 0
        var current = node("deep", value)
        while (current is DisplayNode.Group) {
            current = current.children.first()
            depth++
        }
        // Cut off at the maximum depth and shown as a single field instead.
        assertEquals(16, depth)
    }

    @Test
    fun jsonValuesAreShownAsForCbor() {
        val value = Json.parseToJsonElement(
            """
            [
              {"family_name": "Doe", "given_name": "Jane", "relationship": "Head", "age": 42, "minor": false,
               "address": {"locality": "Springfield", "postal_code": null}},
              {"family_name": "Doe", "given_name": "John", "relationship": "Son", "age": 1.5, "minor": true}
            ]
            """
        )
        val names = names + ("household_members.address.locality" to "City")
        assertEquals(
            DisplayNode.Group(
                "Household members",
                listOf(
                    DisplayNode.Group(
                        "1 of 2",
                        listOf(
                            DisplayNode.Field("Family name", "Doe"),
                            DisplayNode.Field("Given name", "Jane"),
                            DisplayNode.Field("Relationship to head", "Head"),
                            DisplayNode.Field("age", "42"),
                            DisplayNode.Field("minor", "No"),
                            DisplayNode.Group(
                                "address",
                                listOf(
                                    DisplayNode.Field("City", "Springfield"),
                                    DisplayNode.Field("postal_code", "None")
                                )
                            )
                        )
                    ),
                    DisplayNode.Group(
                        "2 of 2",
                        listOf(
                            DisplayNode.Field("Family name", "Doe"),
                            DisplayNode.Field("Given name", "John"),
                            DisplayNode.Field("Relationship to head", "Son"),
                            DisplayNode.Field("age", "1.5"),
                            DisplayNode.Field("minor", "Yes")
                        )
                    )
                )
            ),
            buildDisplayNode("household_members", value, { names[it] }, strings)
        )
    }
}
