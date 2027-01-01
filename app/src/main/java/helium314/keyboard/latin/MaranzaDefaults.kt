// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import androidx.core.content.edit
import com.leanbitlab.leantype.voice.VoiceConstants
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.createPrefKeyForBooleanSettings
import helium314.keyboard.latin.utils.prefs

/** The settings and colors a new maranza-type starts with. LeanType's own defaults stay as they are in Defaults. */
object MaranzaDefaults {
    private const val THEME = "Whisper Orange"
    private const val SPACE_DICTATES = "maranza_space_dictates"
    private const val NUMBER_ROW = "maranza_number_row"
    private const val THEME_COLORS =
        "ACTION_KEY_ICON,-14936817;ACTION_KEY_BACKGROUND,-1012946;ACTION_KEY_POPUP_KEYS_BACKGROUND,-1012946;" +
        "AUTOFILL_BACKGROUND_CHIP,-13292249;CLIPBOARD_PIN,-1012946;EMOJI_CATEGORY,-3689313;" +
        "EMOJI_CATEGORY_SELECTED,-1012946;EMOJI_KEY_TEXT,-923949;FUNCTIONAL_KEY_TEXT,-923949;" +
        "FUNCTIONAL_KEY_BACKGROUND,-14345195;GESTURE_TRAIL,-1012946;GESTURE_PREVIEW,-12569042;" +
        "KEY_BACKGROUND,-13292249;KEY_ICON,-923949;KEY_TEXT,-923949;KEY_HINT_TEXT,-3689313;" +
        "KEY_PREVIEW_BACKGROUND,-1012946;KEY_PREVIEW_TEXT,-14936817;MORE_SUGGESTIONS_HINT,-3689313;" +
        "MORE_SUGGESTIONS_BACKGROUND,-15462645;MORE_SUGGESTIONS_WORD_BACKGROUND,-13292249;" +
        "POPUP_KEYS_BACKGROUND,-12569042;POPUP_KEY_TEXT,-923949;POPUP_KEY_ICON,-923949;NAVIGATION_BAR,-15462645;" +
        "SHIFT_KEY_ICON,-1012946;SPACE_BAR_BACKGROUND,-13292249;SPACE_BAR_TEXT,-923949;ONE_HANDED_MODE_BUTTON,-923949;" +
        "REMOVE_SUGGESTION_ICON,-3689313;STRIP_BACKGROUND,-15462645;CLIPBOARD_SUGGESTION_BACKGROUND,-13292249;" +
        "SUGGESTED_WORD,-923949;SUGGESTION_AUTO_CORRECT,-613030;SUGGESTION_TYPED_WORD,-613030;" +
        "SUGGESTION_VALID_WORD,-923949;TOOL_BAR_EXPAND_KEY,-1012946;TOOL_BAR_EXPAND_KEY_BACKGROUND,-12966380;" +
        "TOOL_BAR_KEY,-923949;TOOL_BAR_KEY_ENABLED_BACKGROUND,-1012946;EDIT_MODE_DELETE_BACKGROUND,-10209518;" +
        "EDIT_MODE_FUNC_BACKGROUND,-11456233;EDIT_MODE_ALPHA_BACKGROUND,-13292249;EDIT_MODE_NAV_BACKGROUND,-14345195;" +
        "EDIT_MODE_JUMP_BACKGROUND,-12441327;MAIN_BACKGROUND,-15462645"

    /** Once: holding Space opened the list of keyboards before, also without a saved choice. A later choice stays. */
    fun holdSpaceToDictate(context: Context) {
        val prefs = context.prefs()
        if (prefs.getBoolean(SPACE_DICTATES, false)) return
        prefs.edit {
            putBoolean(SPACE_DICTATES, true)
            if (prefs.getString(Settings.PREF_SPACE_LONG_PRESS, null) == "input_method_picker")
                putString(Settings.PREF_SPACE_LONG_PRESS, Defaults.PREF_SPACE_LONG_PRESS)
        }
    }

    /** Once, also for an install from before. If the user turns the row off later, it stays off. */
    fun showNumberRow(context: Context) {
        val prefs = context.prefs()
        if (prefs.getBoolean(NUMBER_ROW, false)) return
        prefs.edit {
            putBoolean(NUMBER_ROW, true)
            putBoolean(Settings.PREF_SHOW_NUMBER_ROW, true)
        }
    }

    /** Only for a new install: later starts and restored backups keep the settings of the user. */
    fun apply(context: Context) {
        val prefs = context.prefs()
        prefs.edit {
            putString(Settings.PREF_USER_ALL_COLORS_PREFIX + THEME, THEME_COLORS)
            putInt(Settings.PREF_USER_MORE_COLORS_PREFIX + THEME, 2) // all colors are set one by one
            putString(Settings.PREF_THEME_COLORS, THEME)
            putString(Settings.PREF_THEME_COLORS_NIGHT, THEME)
            putString(Settings.PREF_THEME_STYLE, KeyboardTheme.STYLE_MATERIAL)
            putFloat(createPrefKeyForBooleanSettings(Settings.PREF_KEYBOARD_HEIGHT_SCALE_PREFIX, 0, 1), 1f)
            putFloat(createPrefKeyForBooleanSettings(Settings.PREF_SIDE_PADDING_SCALE_PREFIX, 0, 2), 0f)
            putBoolean(Settings.PREF_SHOW_EMOJI_KEY, true)
            putBoolean(Settings.PREF_VIBRATE_ON, true)
            putBoolean(Settings.PREF_AUTO_CORRECTION, false)
            putFloat(Settings.PREF_AUTO_CORRECT_THRESHOLD, 0.185f) // Modest
            putBoolean(Settings.PREF_SUGGEST_EMOJIS, false)
            putBoolean(Settings.PREF_INLINE_EMOJI_SEARCH, false)
            putBoolean(Settings.PREF_SUGGEST_CLIPBOARD_CONTENT, false)
            putBoolean(Settings.PREF_PRESERVE_SPACE_BEFORE_PUNCTUATION, true)
            putBoolean(Settings.PREF_CLIPBOARD_SKIP_SENSITIVE, true)
            putInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, 10)
            putBoolean(Settings.PREF_REMOVE_REDUNDANT_POPUPS, false)
            putBoolean(Settings.PREF_AUTO_HIDE_TOOLBAR, false)
            putString(VoiceConstants.PREF_VOICE_THIRD_PARTY_APP, "com.raythurnvoid.onlywhispers")
        }
    }
}
