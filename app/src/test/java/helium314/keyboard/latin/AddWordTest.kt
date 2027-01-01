// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.os.Bundle
import android.os.Looper
import android.provider.UserDictionary
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.core.view.children
import com.raythurnvoid.onlywhispers.voice.IVoiceInput
import com.raythurnvoid.onlywhispers.voice.IVoiceInputCallback
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.ShadowProximityInfo
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.SuggestedWords.SuggestedWordInfo
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.dictionary.DictionaryCollection
import helium314.keyboard.latin.dictionary.ExpandableBinaryDictionary
import helium314.keyboard.latin.personalization.SessionWordBoost
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.voice.OnlyWhispersInput
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The plus sign in the row. The dictionaries have "storp" and "iPlonk" in English and "gattero" in Italian. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], shadows = [ShadowInputMethodManager2::class, ShadowLocaleManagerCompat::class, ShadowProximityInfo::class])
class AddWordTest {
    private val app = RuntimeEnvironment.getApplication()
    private val clock = shadowOf(Looper.getMainLooper())
    private lateinit var ims: LatinIME
    private lateinit var facilitator: DictionaryFacilitatorImpl
    private val sent = mutableListOf<String>()
    private val onlyWhispers = object : IVoiceInput.Stub() {
        override fun prepare() {}
        override fun start(callback: IVoiceInputCallback) {}
        override fun cancel() {}
        override fun computers() = Bundle()
        override fun setComputerOrder(revision: String, order: IntArray) = false
        override fun addWord(word: String) = sent.add(word)
    }
    private val strip get() = KeyboardSwitcher.getInstance().suggestionStripView!!
    private val row get() = strip.findViewById<ViewGroup>(R.id.suggestions_strip)
    private val plus get() = row.children.filterIsInstance<TextView>().find { it.text.startsWith("+ ") }
    private val english = dictionary("storp", "iPlonk")
    /** What the personal dictionary of the phone got. */
    private val added get() = shadowOf(app.contentResolver).insertStatements
        .filter { it.uri == UserDictionary.Words.CONTENT_URI }.map { it.contentValues.getAsString(UserDictionary.Words.WORD) }

    private fun dictionary(vararg words: String) = mock(Dictionary::class.java).also { dict ->
        `when`(dict.isInitialized).thenReturn(true)
        `when`(dict.isInDictionary(anyString())).thenAnswer { it.getArgument<String>(0) in words }
        `when`(dict.getMaxFrequencyOfExactMatches(anyString())).thenAnswer { call ->
            if (words.any { it.equals(call.getArgument<String>(0), ignoreCase = true) }) 100 else Dictionary.NOT_A_PROBABILITY
        }
        `when`(dict.mDictType).thenReturn(Dictionary.TYPE_MAIN)
    }

    private fun group(locale: Locale, main: Dictionary): Any {
        val personal = mock(ExpandableBinaryDictionary::class.java)
        `when`(personal.mContext).thenReturn(app)
        return Class.forName("helium314.keyboard.latin.DictionaryGroup").declaredConstructors.first { it.parameterCount == 4 }
            .apply { isAccessible = true }.newInstance(locale,
                DictionaryCollection(Dictionary.TYPE_MAIN, locale, listOf(main), floatArrayOf(1f)),
                mapOf(Dictionary.TYPE_USER to personal), app)
    }

    @Before fun setUp() {
        ims = Robolectric.setupService(LatinIME::class.java)
        val page = ims.onCreateInputView()
        Robolectric.buildActivity(Activity::class.java).setup().visible().get().setContentView(page)
        strip.setListener(ims, page)
        // without a dictionary in the test the row would only offer to download one
        ims.prefs().edit().putBoolean(Settings.PREF_SHOW_DOWNLOAD_BUTTON_IN_TOOLBAR, false).commit()
        goTo()
        facilitator = ims.getDictionaryFacilitator() as DictionaryFacilitatorImpl
        // the keyboard loads its own dictionaries first, later that would replace the ones of the test
        facilitator.waitForLoadingMainDictionaries(10, TimeUnit.SECONDS)
        pass(3000)
        ims.mHandler.removeCallbacksAndMessages(null)
        ReflectionHelpers.setField(facilitator, "dictionaryGroups",
            listOf(group(Locale.US, english), group(Locale.ITALY, dictionary("gattero"))))
        loading(false)
        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName("com.raythurnvoid.onlywhispers", "com.raythurnvoid.onlywhispers.VoiceService"), onlyWhispers)
        installOnlyWhispers("4f8d021269790d1c4e3e6587de1cd1605abb83c488244e5cffecaeb19b0627cf")
    }

    private fun installOnlyWhispers(vararg certificates: String) {
        val voice = OnlyWhispersInput(ims)
        val signers: () -> Set<String> = { certificates.toSet() }
        ReflectionHelpers.setField(voice, "signers", signers)
        ReflectionHelpers.setField(ims, "onlyWhispersInput\$delegate", lazyOf(voice))
    }

    @After fun tearDown() {
        // the keyboard keeps its settings in memory, so the next test would get them
        ims.prefs().edit().remove(Settings.PREF_SUGGESTIONS_COUNT_IN_STRIP)
            .remove(Settings.PREF_SUGGEST_CLIPBOARD_CONTENT)
            .remove(Settings.PREF_ALWAYS_INCOGNITO_MODE).remove(Settings.PREF_ADD_TO_PERSONAL_DICTIONARY)
            .remove(Settings.PREF_ADD_TO_PERSONAL_DICT_THRESHOLD).remove(Settings.PREF_SHOW_DOWNLOAD_BUTTON_IN_TOOLBAR).commit()
        ims.onDestroy()
    }

    private fun loading(isLoading: Boolean) =
        ReflectionHelpers.getField<AtomicBoolean>(facilitator, "pendingMainDictionaryLoad").set(isLoading)

    private fun goTo(variation: Int = 0, options: Int = 0) {
        val field = EditorInfo().apply {
            packageName = "notes"
            inputType = InputType.TYPE_CLASS_TEXT or variation
            imeOptions = options
        }
        ReflectionHelpers.setField(ims, "mInputEditorInfo", field)
        ims.settings.loadSettings(ims, Locale.US, InputAttributes(field, false, "test"), "Latn")
    }

    private fun info(word: String, kind: Int, dict: Dictionary) = SuggestedWordInfo(word, "", 1, kind, dict, 0, 0)

    /** The word at the cursor and the other words of the row. */
    private fun show(word: String, vararg others: String, resumed: Boolean = true) {
        val codePoints = word.codePoints().toArray()
        ims.inputLogic.wordComposer.setComposingWord(codePoints, ims.getCoordinatesForCurrentKeyboard(codePoints), resumed)
        val typed = info(word, SuggestedWordInfo.KIND_TYPED, Dictionary.DICTIONARY_USER_TYPED)
        strip.setSuggestions(SuggestedWords(ArrayList(listOf(typed) + others.map { info(it, SuggestedWordInfo.KIND_CORRECTION, english) }),
            null, typed, false, false, false, SuggestedWords.INPUT_STYLE_TYPING, 0), false)
    }

    private fun type(word: String, vararg others: String) {
        strip.onKeyPressed()
        show(word, *others)
    }

    private fun pass(ms: Long) = clock.idleFor(Duration.ofMillis(ms))

    private fun tapPlus() {
        pass(700)
        plus!!.performClick()
    }

    private fun waitForAdded(vararg words: String) {
        val until = System.nanoTime() + 5_000_000_000
        while (added.size < words.size && System.nanoTime() < until) Thread.sleep(5)
        assertEquals(words.toList(), added)
    }

    private fun shownWords() = row.children.filterIsInstance<TextView>().map { it.text.toString() }.filter { it.isNotEmpty() }.toSet()

    @Test fun `the plus waits until the user stops typing`() {
        type("blorp", "blur", "bloom", "blob")
        val before = shownWords()
        assertEquals(3, before.size)
        pass(900)
        assertNull(plus, "half a word")
        type("blorpt", "blur", "bloom", "blob")
        pass(900)
        assertNull(plus, "another key")
        pass(200)
        assertEquals("+ blorpt", plus!!.text.toString())
        assertEquals(2, shownWords().count { it in before }, "only the last word leaves")
    }

    @Test fun `a tapped word gets the plus at once`() {
        pass(2000)
        show("blorp", "blur")
        assertEquals("+ blorp", plus!!.text.toString())
    }

    @Test fun `a new clip waits for the word to end before replacing suggestions and the plus`() {
        ims.prefs().edit().putBoolean(Settings.PREF_SUGGEST_CLIPBOARD_CONTENT, true).commit()
        goTo()
        ReflectionHelpers.setField(ims, "suggestionStripView", strip)
        type("blorp", "blur", "bloom", "blob")
        pass(2000)
        val before = shownWords()
        assertEquals("+ blorp", plus!!.text.toString())

        val clipboard = app.getSystemService(ClipboardManager::class.java)!!
        clipboard.setPrimaryClip(ClipData.newPlainText("", "fresh clip"))
        // Robolectric uses time since boot for the clip.
        ClipDescription::class.java.getDeclaredMethod("setTimestamp", Long::class.java)
            .invoke(clipboard.primaryClipDescription, System.currentTimeMillis())
        ims.tryShowClipboardSuggestion()
        assertEquals(before, shownWords())
        assertEquals("+ blorp", plus!!.text.toString())

        ims.pickSuggestionManually(SuggestedWordInfo("expanded text", "", 1, SuggestedWordInfo.KIND_SHORTCUT,
            Dictionary.DICTIONARY_USER_TYPED, SuggestedWordInfo.NOT_AN_INDEX, SuggestedWordInfo.NOT_A_CONFIDENCE, "Expand"))
        assertFalse(ims.inputLogic.isComposingWord)
        assertTrue(strip.isExternalSuggestionVisible)
        assertEquals("fresh clip", row.findViewById<TextView>(R.id.clipboard_suggestion_text).text.toString())
    }

    @Test fun `the plus keeps typed and tapped capitals`() {
        ims.inputLogic.wordComposer.setCapitalizedModeAtStartComposingTime(WordComposer.CAPS_MODE_AUTO_SHIFTED)
        show("Blorp", "blur", resumed = false)
        assertEquals("+ Blorp", plus!!.text.toString())
        show("BLORP", "blur", resumed = false)
        assertEquals("+ BLORP", plus!!.text.toString())
        show("Kiita", "kit")
        assertEquals("+ Kiita", plus!!.text.toString())
        tapPlus()
        waitForAdded("Kiita")
        pass(1000)
        assertEquals(listOf("Kiita"), sent)
    }

    @Test fun `two slots keep the best suggestion`() {
        ims.prefs().edit().putInt(Settings.PREF_SUGGESTIONS_COUNT_IN_STRIP, 2).commit()
        goTo()
        strip.onStartInputView()
        type("blorp", "blur", "blob")
        assertEquals(2, row.children.count { it is TextView })
        assertEquals(setOf("blur", "blob"), shownWords())
        pass(2000) // the guard against accidental taps has expired
        assertEquals(setOf("blur", "+ blorp"), shownWords())
        val add = checkNotNull(plus)
        assertTrue(add === row.children.last())
        val arrow = strip.findViewById<View>(R.id.suggestions_strip_toolbar_key)
        assertTrue(add.width > 0)
        assertEquals(arrow.left, row.right)
        assertTrue(row.width - add.right in 0..1, "the plus ends at ${add.right} in a row of ${row.width}")
        val wrapper = arrow.parent as ViewGroup
        val now = android.os.SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, now, action, arrow.left + 1f, arrow.y + arrow.height / 2f, 0)
            wrapper.dispatchTouchEvent(event)
            event.recycle()
        }
        pass(500)
        assertTrue(strip.isToolbarShowing)
        assertTrue(added.isEmpty() && sent.isEmpty())
    }

    @Test fun `a physical key delays the plus`() {
        ims.keyboardActionListener.onKeyDown(KeyEvent.KEYCODE_B, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_B))
        show("blorb", "blur")
        assertNull(plus, "still typing")
        pass(1100)
        assertEquals("+ blorb", plus!!.text.toString())
    }

    @Test fun `a long word leaves room for the only suggestion`() {
        type("blorpblorpblorpblorpblorpblorp", "blur")
        pass(1100)
        assertTrue(plus!!.width in 1..(row.width / 2 + 1), "the plus takes at most half the row")
    }

    @Test fun `the plus never replaces an accent`() {
        show("blorp", "blur")
        strip.setSuggestions(PhysicalKeyChoices(listOf("á", "à", "â")), false)
        pass(1100)
        assertNull(plus)
    }

    @Test fun `the dictionary dialog only sends on Save`() {
        ims.currentInputEditorInfo.privateImeOptions = "${ims.packageName}.editingDictionary"
        type("blorp", "blur")
        pass(1100)
        assertNull(plus, "Save adds the word")
        ims.sendNewWord("blorp")
        pass(1000)
        assertEquals(listOf("blorp"), sent)
    }

    @Test fun `an unknown word goes to the personal dictionary once`() {
        type("blorp", "blur")
        pass(1100)
        tapPlus()
        assertNull(plus)
        waitForAdded("blorp")
        assertTrue(facilitator.isValidSpellingWord("blorp"), "the keyboard accepts the word")
        pass(5000)
        assertEquals(listOf("blorp"), added)
        assertEquals(listOf("blorp"), sent)
    }

    @Test fun `the word is added without Only Whispers`() {
        installOnlyWhispers()
        type("blorp", "blur")
        pass(1100)
        tapPlus()
        val message = strip.rootView.findViewById<TextView>(R.id.fakeToast)
        assertEquals("blorp added", message.text.toString())
        assertEquals(View.VISIBLE, message.visibility)
        waitForAdded("blorp")
        pass(5000)
        assertEquals(listOf(), sent)
    }

    @Test fun `mixed case in a main dictionary prevents sending`() {
        ims.sendNewWord("iplonk")
        pass(1000)
        assertEquals(listOf(), sent)
    }

    @Test fun `an emoji dictionary alone cannot rule out common words`() {
        val emoji = dictionary()
        `when`(emoji.mDictType).thenReturn(Dictionary.TYPE_EMOJI)
        ReflectionHelpers.setField(facilitator, "dictionaryGroups",
            listOf(group(Locale.US, english), group(Locale.ITALY, emoji)))
        ims.sendNewWord("gattero")
        pass(1000)
        assertEquals(listOf(), sent)
    }

    @Test fun `a word that can be known is not sent`() {
        ims.sendNewWord("storp")
        ims.sendNewWord("STORP")
        ims.sendNewWord("gattero")
        loading(true)
        ims.sendNewWord("blorp")
        loading(false)
        `when`(english.isInitialized).thenReturn(false)
        ims.sendNewWord("blorp")
        `when`(english.isInitialized).thenReturn(true)
        ims.sendNewWord("Via Blorp 1")
        pass(1000)
        assertEquals(listOf(), sent)
        ims.sendNewWord("blorp")
        pass(1000)
        assertEquals(listOf("blorp"), sent)
    }

    @Test fun `a word the keyboard learns is not sent`() {
        ims.prefs().edit().putBoolean(Settings.PREF_ADD_TO_PERSONAL_DICTIONARY, true)
            .putInt(Settings.PREF_ADD_TO_PERSONAL_DICT_THRESHOLD, 3).commit()
        goTo()
        ReflectionHelpers.setField(facilitator, "sessionWordBoost", SessionWordBoost.getInstance(app))
        repeat(3) { facilitator.addToUserHistory("blorp", false, NgramContext.EMPTY_PREV_WORDS_INFO, 0, false) }
        waitForAdded("blorp")
        pass(1000)
        assertEquals(listOf(), sent)
    }

    @Test fun `a blocked word of a main dictionary only loses its block`() {
        facilitator.removeWord("storp")
        assertTrue(facilitator.isBlacklisted("storp"))
        type("storp")
        pass(1100)
        tapPlus()
        assertFalse(facilitator.isBlacklisted("storp"))
        Thread.sleep(200) // the personal dictionary is written in the background
        waitForAdded()
        assertEquals(listOf(), sent)
        show("storp")
        pass(1100)
        assertNull(plus)
    }

    @Test fun `a known word of any language has no plus`() {
        for (word in listOf("storp", "Storp", "STORP", "gattero")) {
            type(word, "other")
            pass(2000)
            assertNull(plus, word)
        }
        type("iplonk", "iPlonk")
        pass(2000)
        assertNull(plus, "the right spelling is in the row")
    }

    @Test fun `no plus while the dictionaries load`() {
        loading(true)
        type("blorp", "other")
        pass(2000)
        assertNull(plus)
    }

    @Test fun `no plus for numbers and addresses`() {
        for (word in listOf("12", "a@b", "b.c", "b")) {
            type(word, "other")
            pass(2000)
            assertNull(plus, word)
        }
    }

    @Test fun `no plus in private fields`() {
        fun hasPlus(): Boolean {
            type("blorp", "blur")
            pass(2000)
            sent.clear()
            ims.sendNewWord("blorp")
            pass(1000)
            assertEquals(plus != null, sent.isNotEmpty(), "sent only where the plus is")
            return plus != null
        }
        assertTrue(hasPlus())
        goTo(variation = InputType.TYPE_TEXT_VARIATION_PASSWORD)
        assertFalse(hasPlus(), "password")
        goTo(variation = InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        assertFalse(hasPlus(), "visible password")
        goTo(options = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        assertFalse(hasPlus(), "no learning")
        ims.prefs().edit().putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, true).commit()
        goTo()
        assertFalse(hasPlus(), "incognito")
    }

    @Test fun `a tap on a word never adds it`() {
        val picked = mutableListOf<String>()
        val added = mutableListOf<String>()
        val listener = object : SuggestionStripView.Listener by ims {
            override fun pickSuggestionManually(word: SuggestedWordInfo?) { picked += word!!.mWord }
            override fun addWord(word: String) { added += word }
        }
        ReflectionHelpers.setField(strip, "listener", listener)
        fun word(text: String) = row.children.filterIsInstance<TextView>().first { it.text.toString() == text }
        type("blorp", "blur", "bloom", "blob")
        pass(1100)
        word("blur").performClick()
        assertEquals(listOf("blur"), picked)
        plus!!.performClick()
        assertEquals(listOf(), added, "a tap for the word that was there")
        pass(700)
        plus!!.performClick()
        assertEquals(listOf("blorp"), added)
        assertEquals(listOf("blur"), picked)
    }

    @Test fun `a plus of the last word does nothing`() {
        type("blorp", "blur")
        pass(2000)
        val old = plus!!
        val codePoints = "snarf".codePoints().toArray()
        ims.inputLogic.wordComposer.setComposingWord(codePoints, ims.getCoordinatesForCurrentKeyboard(codePoints))
        old.performClick()
        Thread.sleep(200)
        waitForAdded()
    }

    @Test fun `the plus does not come under a finger`() {
        type("blorp", "blur", "bloom", "blob")
        val word = row.children.filterIsInstance<TextView>().first { it.text.toString() == "blob" }
        word.isPressed = true
        pass(1100)
        assertNull(plus)
        word.isPressed = false
        pass(1100)
        assertEquals("+ blorp", plus!!.text.toString())
    }
}
