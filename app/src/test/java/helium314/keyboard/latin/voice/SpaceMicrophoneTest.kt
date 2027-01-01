// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.voice

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import helium314.keyboard.accessibility.KeyboardAccessibilityDelegate
import helium314.keyboard.accessibility.KeyboardAccessibilityNodeProvider
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.Key
import helium314.keyboard.keyboard.KeyDetector
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowLayoutUtils
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.ShadowProximityInfo
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.KeyboardView
import helium314.keyboard.keyboard.MainKeyboardView
import helium314.keyboard.keyboard.internal.KeyDrawParams
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ScriptUtils
import helium314.keyboard.latin.utils.prefs
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the Space key shows. When it dictates is in [OnlyWhispersInputTest]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], shadows = [ShadowProximityInfo::class, ShadowLocaleManagerCompat::class, ShadowInputMethodManager2::class,
    ShadowLayoutUtils::class], qualifiers = "w411dp-h891dp-port-560dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpaceMicrophoneTest {
    private lateinit var ims: LatinIME
    private lateinit var voice: OnlyWhispersInput
    private val view get() = KeyboardSwitcher.getInstance().mainKeyboardView!!
    private val space get() = view.keyboard!!.getKey(Constants.CODE_SPACE)!!

    private class Seen(val incognito: Rect?, val text: Rect?, val microphone: Rect?)

    @Before fun setUp() {
        ims = Robolectric.setupService(LatinIME::class.java)
        Robolectric.buildActivity(Activity::class.java).setup().visible().get().setContentView(ims.onCreateInputView())
        voice = OnlyWhispersInput(ims)
        ReflectionHelpers.setField(ims, "onlyWhispersInput\$delegate", lazyOf(voice))
        dictates(true)
    }

    private fun dictates(ready: Boolean) = ReflectionHelpers.setField(voice, "spaceReady", ready)

    private fun load(text: String, incognito: Boolean, type: Int = InputType.TYPE_CLASS_TEXT) {
        ims.prefs().edit(commit = true) { putString(Settings.PREF_SPACE_BAR_TEXT, text) }
        val field = EditorInfo().apply {
            inputType = type
            if (incognito) imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        ReflectionHelpers.setField(ims, "mInputEditorInfo", field)
        ims.settings.loadSettings(ims, Locale.US, InputAttributes(field, false, "test"), ScriptUtils.SCRIPT_LATIN)
        KeyboardSwitcher.getInstance().loadKeyboard(field, ims.settings.current, 0, null, null)
    }

    /** Draws the key and returns where everything is on it. */
    private fun draw(text: String = "EN · IT · PT", incognito: Boolean = false): Seen {
        load(text, incognito)
        return drawSpace().also { seen ->
            val inOrder = listOfNotNull(seen.incognito, seen.text, seen.microphone)
            assertTrue(inOrder.first().left >= 0 && inOrder.last().right <= space.width, "outside the key: $inOrder in ${space.width}")
            inOrder.zipWithNext { left, right -> assertTrue(left.right <= right.left, "one covers another: $inOrder") }
            assertTrue(kotlin.math.abs(inOrder.first().left - (space.width - inOrder.last().right)) <= 3, "not centered: $inOrder in ${space.width}")
        }
    }

    private fun drawSpace(): Seen {
        val icons = listOf("mIncognitoIcon", "mMicrophoneIcon").map { ReflectionHelpers.getField<Drawable>(view, it).apply { setBounds(0, 0, 0, 0) } }
        var textRect: Rect? = null
        val canvas = object : Canvas(Bitmap.createBitmap(space.width, space.height, Bitmap.Config.ARGB_8888)) {
            override fun drawText(text: String, x: Float, y: Float, paint: Paint) {
                val half = paint.measureText(text) / 2
                if (textRect == null) textRect = Rect((x - half).toInt(), 0, (x + half).toInt(), space.height)
            }
        }
        ReflectionHelpers.callInstanceMethod<Any>(view, "onDrawKeyTopVisuals", ClassParameter.from(Key::class.java, space),
            ClassParameter.from(Canvas::class.java, canvas), ClassParameter.from(Paint::class.java, Paint()),
            ClassParameter.from(KeyDrawParams::class.java, KeyDrawParams()))
        val (hat, microphone) = icons.map { icon -> icon.bounds.takeIf { !it.isEmpty }?.let { Rect(it) } }
        return Seen(hat, textRect, microphone)
    }

    @Test fun `number fields have four equal columns and four even rows`() {
        load("", incognito = false, type = InputType.TYPE_CLASS_NUMBER)
        val keys = view.keyboard!!.sortedKeys.filterNot { it.isSpacer }
        val rows = keys.groupBy { it.y }.values
        assertEquals(4, rows.size)
        for (row in rows) {
            assertEquals(4, row.size)
            assertTrue(row.maxOf { it.width } - row.minOf { it.width } <= 1, "uneven widths: ${row.map { it.width }}")
            assertEquals(rows.first().map { it.x }, row.map { it.x })
            assertEquals(1, row.map { it.horizontalGap }.distinct().size)
        }
        assertTrue(keys.maxOf { it.height } - keys.minOf { it.height } <= 1)
        assertEquals(1, keys.map { it.verticalGap }.distinct().size)
        assertEquals("123-456 789".map { it.code } + KeyCode.DELETE + ",0.\n".map { it.code }, keys.map { it.code })
    }

    @Test fun `manual pad aligns zero with the center column and keeps its extra keys`() {
        load("", incognito = false)
        KeyboardSwitcher.getInstance().setNumpadKeyboard()
        val rows = view.keyboard!!.sortedKeys.filterNot { it.isSpacer }.groupBy { it.y }.values.toList()
        assertEquals(listOf(5, 5, 5, 7), rows.map { it.size })
        for (row in rows.take(3)) {
            assertTrue(row.maxOf { it.width } - row.minOf { it.width } <= 1)
            assertEquals(rows.first().map { it.x }, row.map { it.x })
        }
        val bottom = rows.last()
        assertEquals(rows.first()[2].x, bottom[3].x)
        assertEquals(rows.first()[2].width, bottom[3].width)
        assertEquals(listOf(KeyCode.ALPHA, ','.code, KeyCode.SYMBOL, '0'.code, '='.code, '.'.code, Constants.CODE_ENTER), bottom.map { it.code })
    }

    @Test fun `number layouts keep privacy without showing the hat on Space`() {
        val privateNumber = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        for (type in listOf(InputType.TYPE_CLASS_TEXT, privateNumber)) {
            load("EN", incognito = true, type = type)
            if (type == InputType.TYPE_CLASS_TEXT) KeyboardSwitcher.getInstance().setNumpadKeyboard()
            assertTrue(view.keyboard!!.mId.isNumberLayout)
            assertTrue(ims.settings.current.mIncognitoModeEnabled)
            val seen = drawSpace()
            assertNull(seen.incognito, "number Space must not show the hat")
            assertNull(seen.text)
            assertNull(seen.microphone)
            assertNotNull(space.getIcon(view.keyboard!!.mIconsSet, 255))
            assertTrue(!space.isAlignIconToBottom())
        }
    }

    @Test fun `the microphone stands after the language, also beside the incognito icon`() {
        val normal = draw()
        assertNotNull(normal.text)
        assertNotNull(normal.microphone)
        assertNull(normal.incognito)
        val incognito = draw(incognito = true)
        assertNotNull(incognito.incognito)
        assertEquals(normal.text!!.width().toFloat(), incognito.text!!.width().toFloat(), 1f, "the text must not get smaller")
        assertNotNull(incognito.microphone)
    }

    @Test fun `without room only the microphone is left out`() {
        val text = "English · Italiano"
        dictates(false)
        val before = draw(text, incognito = true)
        dictates(true)
        val seen = draw(text, incognito = true)
        assertNull(seen.microphone)
        assertEquals(before.incognito, seen.incognito)
        assertEquals(before.text, seen.text)
        assertTrue(view.startsDictation(space), "holding Space still works")
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi", fontScale = 1.6f)
    fun `on a narrow screen with large text the language stays as it is`() {
        for (incognito in listOf(false, true)) {
            dictates(false)
            val before = draw(incognito = incognito)
            dictates(true)
            val seen = draw(incognito = incognito)
            assertEquals(before.text!!.width().toFloat(), seen.text!!.width().toFloat(), 1f)
            assertEquals(incognito, seen.incognito != null)
        }
        assertNotNull(draw().microphone, "the usual field shows it")
    }

    @Test fun `no microphone where Space does not dictate`() {
        dictates(false)
        assertNull(draw().microphone)
        dictates(true)
        load("", false)
        val row = MainKeyboardView(ims, null).apply { setKeyboard(view.keyboard!!) }
        assertTrue(!row.startsDictation(space), "the row below emojis and clips")
    }

    @Test fun `a pressed key ends Undo, so the words come back`() {
        load("", false)
        val strip = KeyboardSwitcher.getInstance().suggestionStripView!!
        ReflectionHelpers.setField(strip, "isUndoing", true)
        ims.keyboardActionListener.onPressKey('a'.code, 0, true, HapticEvent.NO_HAPTICS)
        assertEquals(false, ReflectionHelpers.getField<Boolean>(strip, "isUndoing"))
    }

    @Test fun `a screen reader says that holding Space dictates`() {
        load("", false)
        val provider = KeyboardAccessibilityNodeProvider(view, KeyboardAccessibilityDelegate(view as KeyboardView, KeyDetector()))
        fun spoken() = ReflectionHelpers.callInstanceMethod<String>(provider, "getKeyDescription", ClassParameter.from(Key::class.java, space))
        assertEquals("Space, hold to dictate", spoken())
        dictates(false)
        assertEquals("Space", spoken())
    }
}
