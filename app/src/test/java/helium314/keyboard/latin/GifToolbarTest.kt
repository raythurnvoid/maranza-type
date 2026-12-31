// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.latin.gif.GifPluginManager
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ToolbarKey.*
import helium314.keyboard.latin.utils.defaultPinnedToolbarPref
import helium314.keyboard.latin.utils.defaultToolbarPref
import helium314.keyboard.latin.utils.getEnabledClipboardToolbarKeys
import helium314.keyboard.latin.utils.getEnabledToolbarKeys
import helium314.keyboard.latin.utils.getPinnedToolbarKeys
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.screens.saveGifKey
import kotlinx.coroutines.runBlocking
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
    @Test fun savesOnlyProviderStateInKeyboard() = runBlocking {
        val prefs = ApplicationProvider.getApplicationContext<Context>().prefs()
        val message = saveGifKey(prefs, "klipy", " demo-key ") {
            assertEquals("demo-key", it)
            Result.success(true)
        }
        assertEquals(R.string.gif_api_key_saved, message)
        assertEquals("klipy", prefs.getString(Settings.PREF_GIF_PROVIDER, null))
        assertFalse(prefs.all.values.contains("demo-key"))
    }

    @Test fun refusedKeyShowsErrorAndKeepsCurrentProvider() = runBlocking {
        val prefs = ApplicationProvider.getApplicationContext<Context>().prefs()
        prefs.edit { putString(Settings.PREF_GIF_PROVIDER, "local") }
        Settings.setGifProviderEnabled(prefs, "klipy", false)
        val message = saveGifKey(prefs, "klipy", "demo-key") { Result.success(false) }
        assertEquals(R.string.gif_error_generic, message)
        assertEquals("local", prefs.getString(Settings.PREF_GIF_PROVIDER, null))
        assertFalse(Settings.isGifProviderEnabled(prefs, "klipy"))
    }

    @Test fun startupRemovesOldGifKeysOnly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.prefs()
        prefs.edit {
            putString("gif_cred_klipy_api_key", "demo-key")
            putString("gif_cred_giphy_api_key", "other-demo")
            putString(Settings.PREF_GIF_PROVIDER, "local")
        }
        Settings.init(context)
        assertFalse(prefs.all.keys.any { it.startsWith("gif_cred_") })
        assertEquals("local", prefs.getString(Settings.PREF_GIF_PROVIDER, null))
    }

    @Test fun trustsOnlyMaranzaGifPlugin() {
        assertTrue(GifPluginManager.isTrustedPlugin(setOf("7a0fe5071bc3f32b990dcf9e7e2b00753ab8f6bf7a2d6a495cdce0f5b2f8511d")))
        assertFalse(GifPluginManager.isTrustedPlugin(setOf("01cfc72120c539ec4cc846cd70d25f83e3fc694d8bdcd2211454a8c993c4f5a3")))
        assertFalse(GifPluginManager.isTrustedPlugin(emptySet()))
    }

    @Test fun newInstallStartsWithAutoCorrectionOff() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        MaranzaDefaults.apply(context)
        assertFalse(context.prefs().getBoolean(Settings.PREF_AUTO_CORRECTION, true))
    }

    @Test fun hidesRemovedShortcutsAndKeepsSavedOrder() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("toolbar", Context.MODE_PRIVATE)
        val defaults = getEnabledToolbarKeys(prefs)
        val saved = "GIF:true|HANDWRITING:true|VOICE:true|OCR:true|INCOGNITO:true|COPY:true|PROOFREAD:true|" +
            "UNDO:true|PASTE:true|TRANSLATE:true|TEXT_EDIT:true|AUTOCORRECT:true"
        prefs.edit {
            putString(Settings.PREF_TOOLBAR_KEYS, saved)
            putString(Settings.PREF_PINNED_TOOLBAR_KEYS, saved)
            putString(Settings.PREF_CLIPBOARD_TOOLBAR_KEYS, saved)
        }
        val visible = listOf(GIF, UNDO)
        val main = getEnabledToolbarKeys(prefs)
        assertFalse(TEXT_EDIT in main || AUTOCORRECT in main, "Hide Text editing and Auto-correction even in a saved menu")
        assertFalse(PROOFREAD in main || TRANSLATE in main, "Hide Proofread and Translate even in a saved menu")
        assertFalse(VOICE in main || VOICE in defaults, "Space starts the dictation, the bar has no microphone")
        assertEquals(visible, main, "Copy and Paste belong only on the Clipboard toolbar")
        assertEquals(visible, getPinnedToolbarKeys(prefs))
        assertEquals(listOf(GIF, VOICE, COPY, PROOFREAD, UNDO, PASTE, TRANSLATE, TEXT_EDIT, AUTOCORRECT), getEnabledClipboardToolbarKeys(prefs))
        assertTrue(prefs.all.values.all { it == saved })
        assertFalse(HANDWRITING in defaults)
        assertFalse(OCR in defaults)
        assertFalse(INCOGNITO in defaults)
        assertFalse(COPY in defaults || PASTE in defaults)
        assertFalse(PROOFREAD in defaults || TRANSLATE in defaults)
        for (layout in listOf(defaultToolbarPref, defaultPinnedToolbarPref)) {
            assertFalse("TEXT_EDIT:" in layout || "AUTOCORRECT:" in layout)
        }
        assertTrue(GIF in defaults)
    }
}
