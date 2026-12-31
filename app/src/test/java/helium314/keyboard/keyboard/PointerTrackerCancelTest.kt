// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import helium314.keyboard.keyboard.internal.GestureStrokeDrawingParams
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.settings.Settings
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.assertFalse

@RunWith(RobolectricTestRunner::class)
class PointerTrackerCancelTest {
    private fun field(name: String) = PointerTracker::class.java.getDeclaredField(name).apply { isAccessible = true }

    @Test fun `a cancelled space swipe of another finger ends, so the next glide works`() {
        val listener = mock(KeyboardActionListener::class.java)
        PointerTracker.setKeyboardActionListener(listener)
        field("sGestureStrokeDrawingParams").set(null, mock(GestureStrokeDrawingParams::class.java))
        val cancelled = PointerTracker.getPointerTracker(0)
        val swiping = PointerTracker.getPointerTracker(1)
        field("mKeySwipeAllowed").setBoolean(swiping, true)
        field("mInHorizontalSwipe").setBoolean(swiping, true)
        field("sInKeySwipe").setBoolean(null, true)

        PointerTracker::class.java.getDeclaredMethod("onCancelEvent", Int::class.java, Int::class.java, Long::class.java)
            .apply { isAccessible = true }.invoke(cancelled, 0, 0, 0L)

        assertFalse(field("sInKeySwipe").getBoolean(null))
        assertFalse(field("mKeySwipeAllowed").getBoolean(swiping))
        verify(listener).onEndSpaceSwipe()
    }

    @Test fun `holding Space asks for the dictation, and lifting the finger types nothing`() {
        Settings.getInstance().loadSettings(RuntimeEnvironment.getApplication())
        val listener = mock(KeyboardActionListener::class.java)
        `when`(listener.onCustomRequest(Constants.CUSTOM_CODE_DICTATE)).thenReturn(true)
        PointerTracker.setKeyboardActionListener(listener)
        val finger = PointerTracker.getPointerTracker(0)
        field("mCurrentKey").set(finger, Key(null, null, Constants.CODE_SPACE, null, null, 0, Key.BACKGROUND_TYPE_SPACEBAR, 0, 0, 300, 100, 0, 0))
        field("mIsTrackingForActionDisabled").setBoolean(finger, false)

        finger.onLongPressed()
        PointerTracker::class.java.getDeclaredMethod("onUpEvent", Int::class.java, Int::class.java, Long::class.java)
            .apply { isAccessible = true }.invoke(finger, 150, 50, 0L)

        verify(listener).onCustomRequest(Constants.CUSTOM_CODE_DICTATE)
        verify(listener, never()).onCodeInput(anyInt(), anyInt(), anyInt(), anyBoolean())
    }
}
