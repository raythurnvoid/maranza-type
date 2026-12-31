// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.spellcheck

import android.content.Context
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import android.view.textservice.SuggestionsInfo
import android.view.textservice.SuggestionsInfo.RESULT_ATTR_DONT_SHOW_UI_FOR_SUGGESTIONS
import android.view.textservice.SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO
import android.view.textservice.TextInfo
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.ShadowBinaryDictionaryUtils
import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.keyboard.KeyboardId
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.internal.KeyboardParams
import helium314.keyboard.latin.SuggestedWords.SuggestedWordInfo
import helium314.keyboard.latin.common.ComposedData
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.utils.SuggestionResults
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [ShadowBinaryDictionaryUtils::class])
class TelegramSpellingMenuTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val inputMethodManager = mock(InputMethodManager::class.java) { call ->
        if (call.method.name == "getCurrentInputMethodSubtype")
            InputMethodSubtype.InputMethodSubtypeBuilder().setSubtypeLocale("en_US").build()
        else null
    }
    private val context = mock(Context::class.java) { call ->
        if (call.method.name == "getSystemService") inputMethodManager else null
    }
    private val service = mock(AndroidSpellCheckerService::class.java) { call ->
        when (call.method.name) {
            "getContentResolver" -> app.contentResolver
            "getResources" -> app.resources
            "getPackageManager" -> app.packageManager
            "getApplicationContext" -> context
            "hasMainDictionaryForLocale" -> true
            "isValidWord" -> call.arguments[1] in listOf("good", "one", "two")
            "getRecommendedThreshold" -> 0f
            "getKeyboardForLocale" -> Keyboard(KeyboardParams().apply {
                mId = KeyboardLayoutSet.getFakeKeyboardId(KeyboardId.ELEMENT_ALPHABET)
                GRID_WIDTH = 1
                GRID_HEIGHT = 1
            })
            "getSuggestionResults" -> SuggestionResults(18, false, false).apply {
                if ((call.arguments[1] as ComposedData).mTypedWord == "tezt") add(SuggestedWordInfo("test", "", 1800000, SuggestedWordInfo.KIND_CORRECTION, Dictionary.DICTIONARY_HARDCODED, 0, 0))
            }
            else -> null
        }
    }
    private lateinit var session: AndroidSpellCheckerSession

    @BeforeTest fun start() {
        shadowOf(app.packageManager).setPackagesForUid(TELEGRAM, "org.telegram.messenger")
        shadowOf(app.packageManager).setPackagesForUid(OTHER, "org.telegram.messenger.other")
        session = AndroidSpellCheckerSession(service)
        session.onCreate()
    }

    @AfterTest fun end() = ShadowBinder.reset()

    /** what Android's text fields ask for */
    private fun check(uid: Int, text: String): List<SuggestionsInfo> {
        ShadowBinder.setCallingUid(uid)
        val sentence = session.onGetSentenceSuggestionsMultiple(arrayOf(TextInfo(text, 0, text.length, 1, 2)), 5)!!.single()!!
        return List(sentence.suggestionsCount) { sentence.getSuggestionsInfoAt(it) }
    }

    private fun SuggestionsInfo.isTypo() = suggestionsAttributes and RESULT_ATTR_LOOKS_LIKE_TYPO != 0
    private fun SuggestionsInfo.hidesMenu() = suggestionsAttributes and RESULT_ATTR_DONT_SHOW_UI_FOR_SUGGESTIONS != 0
    private fun SuggestionsInfo.words() = if (suggestionsCount < 0) null else List(suggestionsCount) { getSuggestionAt(it) }
    private fun timesLookedUp() = mockingDetails(service).invocations.count { it.method.name == "getSuggestionResults" }

    @Test fun `a wrong word in Telegram keeps its red line without a tap or Replace menu`() {
        // a normal typo, one without corrections, two words without a space, no real word, and the first typo again from the cache
        val infos = check(TELEGRAM, "tezt qxzq one.two 4z5 tezt")
        assertEquals(List(5) { emptyList<String>() }, infos.map { it.words() })
        for (info in infos) {
            assertEquals(true to true, info.isTypo() to info.hidesMenu())
            assertEquals(1 to 2, info.cookie to info.sequence)
        }
    }

    @Test fun `a good word in Telegram is not marked`() {
        val info = check(TELEGRAM, "good").single()
        assertEquals(SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY, info.suggestionsAttributes)
    }

    @Test fun `the menu still opens in other apps`() {
        val infos = check(OTHER, "tezt qxzq one.two 4z5 tezt")
        assertEquals(listOf(listOf("test"), null, listOf("one two"), emptyList(), listOf("test")), infos.map { it.words() })
        assertEquals(List(5) { true to false }, infos.map { it.isTypo() to it.hidesMenu() })
    }

    @Test fun `a remembered word follows the app that asks now`() {
        for (uids in listOf(listOf(TELEGRAM, OTHER, TELEGRAM), listOf(OTHER, TELEGRAM, OTHER))) {
            start()
            val before = timesLookedUp()
            for (uid in uids) {
                val info = check(uid, "tezt").single()
                assertEquals(true to (uid == TELEGRAM), info.isTypo() to info.hidesMenu())
                assertEquals(if (uid == TELEGRAM) emptyList() else listOf("test"), info.words())
            }
            assertEquals(1, timesLookedUp() - before) // the others came from the cache
        }
    }

    @Test @Config(sdk = [30]) fun `Android 11 gets the same result as before`() {
        val info = check(TELEGRAM, "tezt").single()
        assertEquals(listOf("test"), info.words())
        assertEquals(check(OTHER, "tezt").single().suggestionsAttributes, info.suggestionsAttributes)
        assertEquals(true to false, info.isTypo() to info.hidesMenu())
    }

    private companion object {
        const val TELEGRAM = 10101
        const val OTHER = 10102
    }
}
