package org.multipaz.wallet.android

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.multipaz.storage.ephemeral.EphemeralStorage
import org.multipaz.wallet.android.settings.SettingsModel

class ConsentOptionsTest {

    @Test
    fun testShowRequestInDetailsRequiresDeveloperMode() {
        val disabled = consentOptionsForDeveloperMode(devMode = false, developerModeAvailable = true)
        assertFalse(disabled.showRequestInDetails)
        assertNull(disabled.platformSpecific)

        val enabled = consentOptionsForDeveloperMode(devMode = true, developerModeAvailable = true)
        assertTrue(enabled.showRequestInDetails)
        assertNull(enabled.platformSpecific)

        val unavailable = consentOptionsForDeveloperMode(devMode = true, developerModeAvailable = false)
        assertFalse(unavailable.showRequestInDetails)
        assertNull(unavailable.platformSpecific)

        val bothFalse = consentOptionsForDeveloperMode(devMode = false, developerModeAvailable = false)
        assertFalse(bothFalse.showRequestInDetails)
        assertNull(bothFalse.platformSpecific)
    }

    @Test
    fun testShowRequestInDetailsTracksSettingsModelDevMode() = runBlocking {
        val storage = EphemeralStorage()
        val settingsModel = SettingsModel.create(storage)

        assertFalse(
            consentOptionsForDeveloperMode(
                devMode = settingsModel.devMode.value,
                developerModeAvailable = true,
            ).showRequestInDetails
        )

        settingsModel.devMode.value = true
        assertTrue(
            consentOptionsForDeveloperMode(
                devMode = settingsModel.devMode.value,
                developerModeAvailable = true,
            ).showRequestInDetails
        )

        settingsModel.devMode.value = false
        assertFalse(
            consentOptionsForDeveloperMode(
                devMode = settingsModel.devMode.value,
                developerModeAvailable = true,
            ).showRequestInDetails
        )
    }
}
