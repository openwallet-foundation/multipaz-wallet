package org.multipaz.wallet.android.ui.verification

import kotlinx.serialization.json.JsonPrimitive
import org.multipaz.openid.claim.OpenID4VCIClaimDescription
import org.multipaz.openid.claim.OpenID4VCIClaimDisplay
import org.multipaz.wallet.client.verification.display.DISPLAY_PATH_SEPARATOR

/**
 * A data element listed in the claims descriptions of an ISO mdoc credential configuration.
 *
 * @property dataElement the data element identifier.
 * @property displayName the name of the data element in the best matching language, or `null` if the issuer gave
 *   none.
 */
internal data class ImportableDataElement(
    val dataElement: String,
    val displayName: String?
)

/**
 * A namespace listed in the claims descriptions of an ISO mdoc credential configuration.
 *
 * @property namespace the namespace identifier.
 * @property dataElements the data elements in this namespace, in the order the issuer lists them.
 */
internal data class ImportableNamespace(
    val namespace: String,
    val dataElements: List<ImportableDataElement>
)

/**
 * Gets the namespaces and data elements of an ISO mdoc credential configuration from its claims descriptions.
 *
 * For ISO mdoc, the first two components of a claims path are the namespace and the data element identifier.
 * Descriptions whose path does not start with two strings are left out. The display name of a data element is taken
 * from the first description whose path has exactly these two components, since longer paths describe values
 * nested in the data element.
 *
 * @param descriptions the claims descriptions from the credential configuration.
 * @param locales the preferred languages, most preferred first, used to pick the display names.
 * @return the namespaces, in the order the issuer first lists them.
 */
internal fun importableNamespaces(
    descriptions: List<OpenID4VCIClaimDescription>,
    locales: List<String>
): List<ImportableNamespace> {
    val namespaces = linkedMapOf<String, LinkedHashMap<String, ImportableDataElement>>()
    for (description in descriptions) {
        val namespace = description.path.getOrNull(0).stringOrNull() ?: continue
        val dataElement = description.path.getOrNull(1).stringOrNull() ?: continue
        val dataElements = namespaces.getOrPut(namespace) { linkedMapOf() }
        val displayName = if (description.path.size == 2) pickDisplayName(description.display, locales) else null
        val existing = dataElements[dataElement]
        if (existing == null || existing.displayName == null) {
            dataElements[dataElement] = ImportableDataElement(dataElement, existing?.displayName ?: displayName)
        }
    }
    return namespaces.map { (namespace, dataElements) ->
        ImportableNamespace(namespace, dataElements.values.toList())
    }
}

/**
 * Gets the display names of the data elements and of the values nested in them, keyed by namespace and path.
 *
 * The path of a data element is its identifier. The path of a nested value is made of the components of its claims
 * path after the namespace which are strings, separated by [DISPLAY_PATH_SEPARATOR], so array positions and `null`
 * are left out and `[namespace, "members", null, "relationship"]` becomes `members.relationship`. A nested value
 * whose keys contain the separator is left out since its path would be ambiguous. Only the first name for a path
 * is used.
 *
 * @param descriptions the claims descriptions from the credential configuration.
 * @param locales the preferred languages, most preferred first, used to pick the display names.
 * @param selection map from namespace to the data elements whose names, and those of the values nested in them, to
 *   get.
 * @return the display names, or `null` if there are none.
 */
internal fun dataElementDisplayNames(
    descriptions: List<OpenID4VCIClaimDescription>,
    locales: List<String>,
    selection: Map<String, List<String>>
): Map<String, Map<String, String>>? = claimDisplayNames(descriptions, locales, namespaced = true) { namespace, dataElement ->
    selection[namespace]?.contains(dataElement) == true
}.ifEmpty { null }

/**
 * Gets the display names of all claims and of the values nested in them, keyed by namespace and path, as
 * [dataElementDisplayNames] does for selected data elements.
 *
 * @param descriptions the claims descriptions from the issuer.
 * @param locales the preferred languages, most preferred first, used to pick the display names.
 * @param namespaced whether the first component of claims paths is a namespace, as for ISO mdoc. When not, as for
 *   IETF SD-JWT VC, the first component is the claim name and the names are keyed by the empty namespace.
 * @param include whether to get the names of a claim, given its namespace and name, and of the values nested in it.
 * @return the display names.
 */
internal fun claimDisplayNames(
    descriptions: List<OpenID4VCIClaimDescription>,
    locales: List<String>,
    namespaced: Boolean,
    include: (namespace: String, claimName: String) -> Boolean = { _, _ -> true }
): Map<String, Map<String, String>> {
    val names = linkedMapOf<String, LinkedHashMap<String, String>>()
    val skip = if (namespaced) 1 else 0
    for (description in descriptions) {
        val namespace = if (namespaced) description.path.getOrNull(0).stringOrNull() ?: continue else ""
        val claimName = description.path.getOrNull(skip).stringOrNull() ?: continue
        if (!include(namespace, claimName)) {
            continue
        }
        val nested = description.path.drop(skip + 1).mapNotNull { it.stringOrNull() }
        if (nested.any { DISPLAY_PATH_SEPARATOR in it } || (nested.isNotEmpty() && DISPLAY_PATH_SEPARATOR in claimName)) {
            continue
        }
        val path = (listOf(claimName) + nested).joinToString(DISPLAY_PATH_SEPARATOR)
        val displayName = pickDisplayName(description.display, locales) ?: continue
        names.getOrPut(namespace) { linkedMapOf() }.putIfAbsent(path, displayName)
    }
    return names
}

/**
 * Picks the display name in the best matching language.
 *
 * Each preferred language is tried in order, first for an exact match and then for an entry of the same language
 * in another region or script. When none match, English is used, then an entry without a language, then the first
 * entry.
 *
 * @param displays the display names given by the issuer.
 * @param locales the preferred languages as BCP 47 tags, most preferred first.
 * @return the display name, or `null` if no entry has a name.
 */
internal fun pickDisplayName(displays: List<OpenID4VCIClaimDisplay>, locales: List<String>): String? {
    val named = displays.filter { !it.name.isNullOrBlank() }
    if (named.isEmpty()) {
        return null
    }
    val tagged = named.map { it.locale?.normalizedTag() to it.name!! }
    for (locale in locales) {
        val tag = locale.normalizedTag() ?: continue
        tagged.firstOrNull { it.first == tag }?.let { return it.second }
        val language = tag.substringBefore('-')
        tagged.firstOrNull { it.first?.substringBefore('-') == language }?.let { return it.second }
    }
    tagged.firstOrNull { it.first?.substringBefore('-') == "en" }?.let { return it.second }
    tagged.firstOrNull { it.first == null }?.let { return it.second }
    return tagged.first().second
}

private fun String.normalizedTag(): String? = trim().replace('_', '-').lowercase().ifEmpty { null }

private fun Any?.stringOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
