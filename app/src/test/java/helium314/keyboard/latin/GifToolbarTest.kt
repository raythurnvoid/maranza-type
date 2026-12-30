// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.latin.gif.GifPluginManager
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ToolbarKey.*
import helium314.keyboard.latin.utils.getEnabledClipboardToolbarKeys
import helium314.keyboard.latin.utils.getEnabledToolbarKeys
import helium314.keyboard.latin.utils.getPinnedToolbarKeys
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GifToolbarTest {
    @Test fun trustsOnlyMaranzaGifPlugin() {
        assertTrue(GifPluginManager.isTrustedPlugin(setOf("7a0fe5071bc3f32b990dcf9e7e2b00753ab8f6bf7a2d6a495cdce0f5b2f8511d")))
        assertFalse(GifPluginManager.isTrustedPlugin(setOf("01cfc72120c539ec4cc846cd70d25f83e3fc694d8bdcd2211454a8c993c4f5a3")))
        assertFalse(GifPluginManager.isTrustedPlugin(emptySet()))
    }

    @Test fun hidesRemovedShortcutsAndKeepsSavedOrder() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("toolbar", Context.MODE_PRIVATE)
        val defaults = getEnabledToolbarKeys(prefs)
        val saved = "GIF:true|HANDWRITING:true|VOICE:false|OCR:true|INCOGNITO:true|COPY:true"
        prefs.edit {
            putString(Settings.PREF_TOOLBAR_KEYS, saved)
            putString(Settings.PREF_PINNED_TOOLBAR_KEYS, saved)
            putString(Settings.PREF_CLIPBOARD_TOOLBAR_KEYS, saved)
        }
        val visible = listOf(GIF, COPY)
        assertEquals(visible, getEnabledToolbarKeys(prefs))
        assertEquals(visible, getPinnedToolbarKeys(prefs))
        assertEquals(visible, getEnabledClipboardToolbarKeys(prefs))
        assertTrue(prefs.all.values.all { it == saved })
        assertFalse(HANDWRITING in defaults)
        assertFalse(OCR in defaults)
        assertFalse(INCOGNITO in defaults)
        assertTrue(GIF in defaults)
    }
}
