// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.settings

import androidx.core.content.edit
import helium314.keyboard.latin.MaranzaDefaults
import helium314.keyboard.latin.utils.prefs
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class SpaceLongPressTest {
    private val prefs get() = RuntimeEnvironment.getApplication().prefs()

    @Before fun clear() = prefs.edit { clear() }

    @Test fun `default is dictation`() {
        assertEquals("dictate", Settings.readSpaceLongPress(prefs))
    }

    @Test fun `the old switch turned off means nothing`() {
        prefs.edit { putBoolean(Settings.PREF_SPACE_TO_CHANGE_LANG, false) }
        assertEquals("none", Settings.readSpaceLongPress(prefs))
    }

    @Test fun `the old switch turned on means the default`() {
        prefs.edit { putBoolean(Settings.PREF_SPACE_TO_CHANGE_LANG, true) }
        assertEquals("dictate", Settings.readSpaceLongPress(prefs))
    }

    private fun afterUpdate(saved: String?): String {
        prefs.edit { if (saved != null) putString(Settings.PREF_SPACE_LONG_PRESS, saved) }
        MaranzaDefaults.holdSpaceToDictate(RuntimeEnvironment.getApplication())
        return Settings.readSpaceLongPress(prefs)
    }

    @Test fun `the update changes only the list of keyboards, and only once`() {
        assertEquals("dictate", afterUpdate("input_method_picker"))
        assertEquals("a later choice stays", "input_method_picker", afterUpdate("input_method_picker"))
    }

    @Test fun `the update keeps other choices`() {
        assertEquals("switch_language", afterUpdate("switch_language"))
        clear()
        assertEquals("none", afterUpdate("none"))
        clear()
        prefs.edit { putBoolean(Settings.PREF_SPACE_TO_CHANGE_LANG, false) }
        assertEquals("none", afterUpdate(null))
        clear()
        assertEquals("dictate", afterUpdate(null))
    }

    @Test fun `the update changes a saved list of keyboards also with the old switch off`() {
        prefs.edit { putBoolean(Settings.PREF_SPACE_TO_CHANGE_LANG, false) }
        assertEquals("dictate", afterUpdate("input_method_picker"))
    }

    @Test fun `the new setting wins over the old switch`() {
        prefs.edit {
            putBoolean(Settings.PREF_SPACE_TO_CHANGE_LANG, false)
            putString(Settings.PREF_SPACE_LONG_PRESS, "switch_language")
        }
        assertEquals("switch_language", Settings.readSpaceLongPress(prefs))
    }
}
