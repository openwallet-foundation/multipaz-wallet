package org.multipaz.wallet.android.ui.document

import android.os.LocaleList
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import org.multipaz.claim.Claim
import org.multipaz.claim.JsonClaim
import org.multipaz.claim.MdocClaim
import org.multipaz.document.Document
import org.multipaz.openid.claim.OpenID4VCIClaimDescription
import org.multipaz.wallet.android.ui.verification.claimDisplayNames

/**
 * The names the issuer of a document gave to its claims and to the values nested in them.
 *
 * @param descriptions the claims descriptions the issuer gave when the document was provisioned.
 * @param locales the preferred languages, most preferred first, used to pick the names.
 */
class IssuerClaimDisplayNames(
    descriptions: List<OpenID4VCIClaimDescription>,
    locales: List<String>
) {
    private val mdocNames = claimDisplayNames(descriptions, locales, namespaced = true)
    private val jsonNames = claimDisplayNames(descriptions, locales, namespaced = false)[""].orEmpty()

    /**
     * Gets the name of a value nested in a claim.
     *
     * @param claim the claim.
     * @param path the path of the value, see
     *   [org.multipaz.wallet.client.verification.display.buildDisplayNode].
     * @return the name, or `null` if the issuer gave none.
     */
    fun get(claim: Claim, path: String): String? = when (claim) {
        is MdocClaim -> mdocNames[claim.namespaceName]?.get(path)
        is JsonClaim -> jsonNames[path]
    }
}

/**
 * Remembers the names the issuer of [document] gave to its claims, in the languages the device prefers.
 *
 * @param document the document.
 * @return the names.
 */
@Composable
fun rememberIssuerClaimDisplayNames(document: Document?): IssuerClaimDisplayNames {
    val locales = remember { LocaleList.getDefault().toLanguageTags().split(",") }
    return remember(document, locales) {
        IssuerClaimDisplayNames(document?.openID4VCIClaimDescriptions.orEmpty(), locales)
    }
}
