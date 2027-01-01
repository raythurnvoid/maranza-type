// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.settings

import androidx.core.content.edit
import helium314.keyboard.latin.MaranzaDefaults
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class NumberRowTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = app.prefs()
    private val isOn get() = prefs.getBoolean(Settings.PREF_SHOW_NUMBER_ROW, Defaults.PREF_SHOW_NUMBER_ROW)

    @Test fun `an install from before gets the number row once`() {
        prefs.edit { clear().putBoolean(Settings.PREF_SHOW_NUMBER_ROW, false) }
        MaranzaDefaults.showNumberRow(app)
        assertTrue(isOn)
        prefs.edit { putBoolean(Settings.PREF_SHOW_NUMBER_ROW, false) }
        MaranzaDefaults.showNumberRow(app)
        assertFalse("the user turned it off", isOn)
    }

    @Test fun `a new install starts with the number row`() = assertTrue(isOn)

    private fun height(numberRow: Boolean) = ResourceUtils.getDefaultKeyboardHeight(app.resources, numberRow)

    @Test @Config(qualifiers = "w411dp-h891dp-port") fun `the keyboard grows by one row`() =
        assertEquals(height(false) * 1.33f, height(true).toFloat(), 2f)

    @Test @Config(qualifiers = "w891dp-h411dp-land") fun `the keyboard of a turned phone grows too`() =
        assertEquals(height(false) * 1.33f, height(true).toFloat(), 2f)
}
