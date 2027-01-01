// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.voice

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.content.ServiceConnection
import android.media.AudioFormat
import android.media.AudioRecord
import android.os.Binder
import android.os.Bundle
import android.os.Looper
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.speech.RecognitionService
import android.speech.RecognitionSupport
import android.speech.SpeechRecognizer
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodInfo
import android.view.inputmethod.InputMethodSubtype
import android.widget.TextView
import com.leanbitlab.leantype.voice.VoiceConstants
import com.raythurnvoid.onlywhispers.voice.IVoiceInput
import com.raythurnvoid.onlywhispers.voice.IVoiceInputCallback
import helium314.keyboard.compat.refreshDeviceLocked
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.PointerTracker
import helium314.keyboard.keyboard.internal.PointerTrackerQueue
import helium314.keyboard.latin.BuildConfig
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.Shortcut
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.voice.OnlyWhispersInput.State
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.shadows.ShadowSpeechRecognizer
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.Duration
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OnlyWhispersInputTest {
    private val app = RuntimeEnvironment.getApplication()
    private val clock = shadowOf(Looper.getMainLooper())
    private val certificate = "4f8d021269790d1c4e3e6587de1cd1605abb83c488244e5cffecaeb19b0627cf"
    private lateinit var ims: LatinIME
    private lateinit var voice: OnlyWhispersInput
    private lateinit var page: View
    private val screen get() = page.findViewById<View>(R.id.dictation_screen)
    private val asked = mutableListOf<String>()
    private lateinit var answer: IVoiceInputCallback
    private val service = object : IVoiceInput.Stub() {
        override fun prepare() { asked += "prepare" }
        override fun start(callback: IVoiceInputCallback) { asked += "start"; answer = callback }
        override fun cancel() { asked += "cancel" }
        override fun computers() = throw android.os.RemoteException("Older service")
        override fun setComputerOrder(revision: String, order: IntArray) = false
        override fun addWord(word: String) = false.also { asked += "addWord $word" }
    }
    private val notes = EditorInfo().apply { packageName = "notes"; fieldId = 1; inputType = InputType.TYPE_CLASS_TEXT }
    private val password = EditorInfo().apply {
        packageName = "notes"; fieldId = 2
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }
    private val keyboards = listOf(Shortcut(InputMethodInfo("com.raythurnvoid.onlywhispers", "DictationKeyboard", "Only Whispers", null),
        InputMethodSubtype.InputMethodSubtypeBuilder().setSubtypeMode("voice").build()))
    private val inserted = mutableListOf<String>()
    private var fieldText = "Dear Anna"
    /** How many parts of 50 ms the microphone gave. */
    @Volatile private var recorded = 0

    @Before fun setUp() {
        shadowOf(app).grantPermissions(
            Manifest.permission.RECORD_AUDIO, "${BuildConfig.APPLICATION_ID}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName("com.raythurnvoid.onlywhispers", "com.raythurnvoid.onlywhispers.VoiceService"), service)
        ShadowAudioRecord.setSourceProvider {
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInByteArray(data: ByteArray, offset: Int, size: Int, blocking: Boolean): Int {
                    if (recorded % 20 == 0) Thread.sleep(1) // on Windows this can take 15 ms
                    recorded++
                    return size // silence
                }
            }
        }
        ims = Robolectric.setupService(LatinIME::class.java)
        page = ims.onCreateInputView()
        Robolectric.buildActivity(Activity::class.java).setup().visible().get().setContentView(page)
        val name = "com.raythurnvoid.onlywhispers"
        ims.prefs().edit().putString(VoiceConstants.PREF_VOICE_PROVIDER, VoiceConstants.VOICE_PROVIDER_THIRD_PARTY)
            .putString(VoiceConstants.PREF_VOICE_THIRD_PARTY_APP, name).commit()
        RichInputMethodManager.getInstance().setShortcutsForTesting(keyboards)
        voice = OnlyWhispersInput(ims)
        signedBy(certificate)
        goTo(notes)
    }

    @After fun tearDown() {
        voice.release()
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(false)
        refreshDeviceLocked(app) // the last answer stays for the next test
        ShadowAudioRecord.clearSource()
    }

    private fun signedBy(certificate: String) {
        val signers: () -> Set<String> = { setOf(certificate) }
        ReflectionHelpers.setField(voice, "signers", signers)
    }


    private fun goTo(field: EditorInfo, restarting: Boolean = false) {
        ReflectionHelpers.setField(ims, "mInputEditorInfo", field)
        ReflectionHelpers.setField(ims, "mStartedInputConnection", object : BaseInputConnection(View(app), true) {
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean = inserted.add("${field.fieldId}: $text")
            override fun getTextBeforeCursor(length: Int, flags: Int): CharSequence = fieldText
            override fun getTextAfterCursor(length: Int, flags: Int): CharSequence = ""
        })
        if (!restarting) voice.onFinishInput()
        voice.onStartInput(field, restarting)
        voice.onStartInputView(field)
        clock.idle()
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val until = System.nanoTime() + 10_000_000_000
        while (!done() && System.nanoTime() < until) {
            clock.idle()
            Thread.sleep(2)
        }
        assertTrue(done(), "$what, state ${voice.state}, $asked")
    }

    /** Only Whispers never answers. */
    private fun waitForTheLimit() = clock.idleFor(Duration.ofSeconds(31))

    private fun tapMicrophone(): Boolean = voice.onMicrophoneKey().also { clock.idle() }

    /** Lets a computer answer. Returns the file that gets the sound. */
    private fun listen(computer: String = "Studio"): File {
        val file = File.createTempFile("sound", null)
        assertTrue(tapMicrophone())
        assertEquals(State.STARTING, voice.state)
        answer.onListen(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_WRITE_ONLY), computer)
        waitFor("listening") { voice.state == State.LISTENING }
        clock.idleFor(Duration.ofMillis(700))
        return file
    }

    private fun stop() {
        tap("Send")
        assertEquals(State.WRITING, voice.state)
        microphoneEnds()
    }

    private fun microphoneEnds() {
        fun open() = Thread.getAllStackTraces().keys.any { it.name == "OnlyWhispersSound" && it.isAlive }
        waitFor("microphone closed") { !open() }
    }

    private fun texts(view: View = screen): List<TextView> = when (view) {
        is TextView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun tap(label: String) {
        clock.idleFor(Duration.ofMillis(700)) // a new button ignores a tap that was meant for the last one
        val view = texts().single { it.text.toString() == label }
        assertTrue(view.isShown && view.isEnabled)
        (if (view.isClickable) view else view.parent as View).performClick()
        clock.idle()
    }

    private fun toast() = page.findViewById<TextView>(R.id.fakeToast).takeIf { it.isShown }?.text?.toString()

    private fun cancelAfter(millis: Long) {
        clock.idleFor(Duration.ofMillis(millis))
        dismiss()
    }

    private fun showsText(text: String) = texts().any { it.isShown && it.text.toString() == text }

    @Test fun `Edit opens the computers in Only Whispers and keeps the spoken words`() {
        listen()
        tap("Edit")
        val opened = shadowOf(app).nextStartedActivity
        assertEquals("com.raythurnvoid.onlywhispers.COMPUTERS", opened.action)
        assertEquals("com.raythurnvoid.onlywhispers", opened.`package`)
        assertEquals(State.WRITING, voice.state, "no microphone behind another app")
        microphoneEnds()
        answer.onText("Already recorded.")
        clock.idle()
        assertEquals(listOf("1: Already recorded."), inserted)
    }

    @Test fun `Edit with an older Only Whispers says so and goes on recording`() {
        shadowOf(app).checkActivities(true)
        listen()
        tap("Edit")
        assertEquals("Update Only Whispers to edit computers.", toast())
        assertEquals(State.LISTENING, voice.state)
        shadowOf(app).checkActivities(false)
        signedBy("00".repeat(32))
        tap("Edit")
        assertNull(shadowOf(app).nextStartedActivity, "another app can have the same name")
    }

    @Test fun `the screen has the size of the strip and the keys`() {
        val frame = page.findViewById<View>(R.id.main_keyboard_frame)
        val height = frame.height
        assertTrue(height > page.findViewById<View>(R.id.strip_container).height + 100)
        fun check(state: State) {
            assertEquals(state, voice.state)
            assertEquals(height, frame.height, "the keyboard keeps its height")
            assertEquals(height, screen.height, "the screen covers the strip and the keys")
            assertTrue(screen.isShown)
            assertEquals(screen.width, screen.findViewById<View>(R.id.dictation_cancel).right)
        }
        assertTrue(tapMicrophone())
        check(State.STARTING)
        waitForTheLimit()
        check(State.PROBLEM)
        dismiss()
        listen()
        check(State.LISTENING)
        stop()
        check(State.WRITING)
        goTo(notes)
        answer.onText("text")
        clock.idle()
        check(State.TEXT_WAITING)
        tap("Insert")
        assertFalse(screen.isShown, "the keys come back")
        assertEquals(height, frame.height)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a small floating keyboard keeps all buttons`() {
        val density = app.resources.displayMetrics.density
        val edge = (220 * density).toInt() to (120 * density).toInt() // the smallest one
        fun check(what: String) {
            screen.measure(View.MeasureSpec.makeMeasureSpec(edge.first, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(edge.second, View.MeasureSpec.EXACTLY))
            screen.layout(0, 0, edge.first, edge.second)
            val button = screen.findViewById<View>(if (what == "Edit") R.id.dictation_chip else R.id.dictation_other)
            val chip = screen.findViewById<View>(R.id.dictation_row)
            assertTrue(button.width >= 48 * density && chip.left >= 0 && chip.right <= edge.first, "$what: ${chip.left}..${chip.right}")
            assertTrue(screen.findViewById<View>(R.id.dictation_main).bottom <= edge.second, what)
            assertTrue(edge.first - chip.right >= 40 * density, "$what: the cross stays free")
        }
        listen("A computer with a long name")
        check("Edit")
        stop()
        goTo(notes)
        check("Keep typing")
        answer.onText("text")
        clock.idle()
        check("Keep typing")
    }

    @Test fun `the time goes on when the phone turns`() {
        listen()
        clock.idleFor(Duration.ofSeconds(5))
        val time = screen.findViewById<TextView>(R.id.dictation_time).text.toString()
        assertTrue(time >= "0:05", time)
        page = ims.onCreateInputView()
        Robolectric.buildActivity(Activity::class.java).setup().visible().get().setContentView(page)
        voice.onStartInputView(ims.currentInputEditorInfo)
        clock.idle()
        assertTrue(screen.isShown)
        assertTrue(screen.findViewById<TextView>(R.id.dictation_time).text.toString() >= time)
    }

    @Test fun `another finger on a key does not press it behind the screen`() {
        val finger = PointerTracker.getPointerTracker(1)
        ReflectionHelpers.setField(finger, "mIsTrackingForActionDisabled", false)
        ReflectionHelpers.getStaticField<PointerTrackerQueue>(PointerTracker::class.java, "sPointerTrackerQueue").add(finger)
        assertTrue(finger.isInOperation)
        assertTrue(voice.onSpaceHeld())
        assertTrue(screen.isShown)
        assertFalse(finger.isInOperation, "it could press Send of the chat")
    }

    @Test fun `Send works only while the microphone is open, and once`() {
        val send = screen.findViewById<View>(R.id.dictation_main)
        assertTrue(tapMicrophone())
        assertTrue(send.isShown)
        assertFalse(send.isEnabled, "nothing is recorded yet")
        cancelAfter(700)
        listen()
        assertTrue(send.isEnabled)
        send.performClick()
        assertEquals(State.WRITING, voice.state)
        assertFalse(send.isEnabled)
        microphoneEnds()
        answer.onText("Hello")
        clock.idle()
        assertEquals(listOf("1: Hello"), inserted)
        assertFalse(screen.isShown)
    }

    @Test fun `Cancel works at every stage and throws the take away`() {
        assertTrue(tapMicrophone())
        dismiss()
        assertEquals(State.STARTING, voice.state, "the second tap of a double tap")
        cancelAfter(350)
        assertEquals(State.IDLE, voice.state, "soon after the screen opens")
        val stages = listOf<() -> Unit>({ assertTrue(tapMicrophone()) }, { listen() }, { listen(); stop() })
        stages.forEach { stage ->
            stage()
            val old = answer
            asked.clear()
            cancelAfter(700)
            assertEquals(listOf("cancel"), asked)
            old.onText("late")
            clock.idle()
            assertEquals(State.IDLE, voice.state)
            assertFalse(screen.isShown)
            microphoneEnds()
        }
        assertEquals(emptyList(), inserted)
    }

    @Test fun `the user can type first and get the waiting text later`() {
        listen()
        stop()
        goTo(notes)
        assertTrue(showsText("Keep typing"), "in a changed field the text will wait")
        tap("Keep typing")
        assertFalse(screen.isShown)
        answer.onText("later")
        clock.idle()
        assertEquals(State.TEXT_WAITING, voice.state)
        assertFalse(screen.isShown, "nothing covers the keys while the user types")
        assertEquals("Your text is ready. Hold Space to insert it.", toast())
        goTo(notes, restarting = true)
        assertFalse(screen.isShown)
        assertTrue(tapMicrophone())
        assertTrue(showsText("Your text is ready"))
        tap("Keep typing")
        assertFalse(screen.isShown)
        assertTrue(voice.onSpaceHeld())
        tap("Insert")
        assertEquals(listOf("1: later"), inserted)
    }

    private fun textIsWaiting() {
        listen()
        stop()
        goTo(notes)
        answer.onText("later")
        clock.idle()
        clock.idleFor(Duration.ofMillis(700))
        tap("Keep typing")
        assertFalse(screen.isShown)
    }

    @Test fun `Space brings the waiting text back without Only Whispers`() {
        textIsWaiting()
        assertTrue(voice.dictatesOnSpace)
        signedBy("00".repeat(32))
        ReflectionHelpers.callInstanceMethod<Any>(voice, "lost") // it was removed
        assertFalse(voice.dictatesOnSpace, "at once, in the same field")
        assertFalse(screen.isShown)
        assertTrue(voice.onSpaceHeld())
        assertTrue(showsText("Your text is ready"))
        clock.idleFor(Duration.ofMillis(700))
        tap("Insert")
        assertEquals(listOf("1: later"), inserted)
    }

    @Test fun `Space brings the waiting text back with another voice app`() {
        textIsWaiting()
        ims.prefs().edit().putString(VoiceConstants.PREF_VOICE_THIRD_PARTY_APP, "another.app").commit()
        assertTrue(voice.onSpaceHeld())
        assertTrue(showsText("Your text is ready"))
    }

    @Test fun `Space shows a microphone only where it starts a dictation`() {
        assertTrue(voice.dictatesOnSpace)
        goTo(password)
        assertFalse(voice.dictatesOnSpace, "password")
        goTo(notes)
        assertTrue(voice.dictatesOnSpace)
        for (choice in listOf("input_method_picker", "switch_language", "none")) {
            ims.prefs().edit().putString(Settings.PREF_SPACE_LONG_PRESS, choice).commit()
            assertFalse(voice.dictatesOnSpace, choice)
        }
        ims.prefs().edit().putString(Settings.PREF_SPACE_LONG_PRESS, "dictate").commit()
        assertTrue(voice.dictatesOnSpace, "at once, in the same field")
        ims.prefs().edit().putString(VoiceConstants.PREF_VOICE_THIRD_PARTY_APP, "another.app").commit()
        assertFalse(voice.dictatesOnSpace, "another voice app")
        ims.prefs().edit().putString(VoiceConstants.PREF_VOICE_THIRD_PARTY_APP, "com.raythurnvoid.onlywhispers").commit()
        assertTrue(voice.dictatesOnSpace)
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(true)
        goTo(notes)
        assertFalse(voice.dictatesOnSpace, "locked phone")
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(false)
        voice.onHidden()
        signedBy("00".repeat(32))
        goTo(notes)
        assertFalse(voice.dictatesOnSpace, "no Only Whispers")
    }

    @Test fun `the microphone on Space needs no check of Only Whispers for each drawing`() {
        var checks = 0
        voice.onHidden()
        val signers: () -> Set<String> = { checks++; setOf(certificate) }
        ReflectionHelpers.setField(voice, "signers", signers)
        goTo(notes)
        checks = 0
        repeat(100) { assertTrue(voice.dictatesOnSpace) }
        assertEquals(0, checks)
    }

    @Test fun `the button that throws the waiting text away says so`() {
        listen()
        assertTrue(showsText("Cancel"))
        stop()
        goTo(notes)
        answer.onText("not needed")
        clock.idle()
        assertFalse(showsText("Cancel"), "it looks like only closing the screen")
        tap("Discard")
        assertEquals(State.IDLE, voice.state)
        assertFalse(screen.isShown)
        assertTrue(tapMicrophone())
        assertEquals(State.STARTING, voice.state, "the text is gone")
        assertEquals(emptyList(), inserted)
    }

    @Test fun `the keys stay free in a password field`() {
        listen()
        stop()
        goTo(password)
        assertFalse(screen.isShown, "a password can be typed while the text is written")
        answer.onText("secret plan")
        clock.idle()
        assertFalse(screen.isShown)
        assertFalse(voice.editComputers())
        goTo(notes)
        assertTrue(showsText("Your text is ready"))
    }

    @Test fun `holding Space records`() {
        assertTrue(voice.onSpaceHeld())
        clock.idle()
        assertEquals(State.STARTING, voice.state)
        assertTrue(screen.isShown)
        assertTrue("start" in asked)
    }

    @Test fun `holding Space opens the list of keyboards when Only Whispers cannot record`() {
        ims.prefs().edit().putString(VoiceConstants.PREF_VOICE_PROVIDER, VoiceConstants.VOICE_PROVIDER_OFFLINE).commit()
        assertFalse(voice.onSpaceHeld(), "another voice provider")
        goTo(password)
        assertTrue(voice.onSpaceHeld(), "also then no list in a password field")
        goTo(notes)
        ims.prefs().edit().putString(VoiceConstants.PREF_VOICE_PROVIDER, VoiceConstants.VOICE_PROVIDER_THIRD_PARTY).commit()
        voice.onHidden()
        signedBy("00".repeat(32))
        assertFalse(voice.onSpaceHeld(), "no usable Only Whispers")
        assertEquals(State.IDLE, voice.state)
        assertFalse("start" in asked)
    }

    @Test fun `holding Space does nothing in a password field and on a locked phone`() {
        goTo(password)
        assertTrue(voice.onSpaceHeld(), "no list of keyboards")
        assertEquals(State.IDLE, voice.state)
        goTo(notes)
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(true)
        assertTrue(voice.onSpaceHeld(), "no list of keyboards")
        assertTrue(tapMicrophone())
        assertEquals(State.IDLE, voice.state)
        assertFalse(screen.isShown)
        assertFalse("start" in asked)
        assertEquals(0, recorded)
    }

    @Test fun `only the current computer shows while listening and writing`() {
        listen()
        assertTrue(showsText("Studio"), "show the connected computer while listening")
        stop()
        assertTrue(showsText("Studio"), "keep the name while writing")
        val old = answer
        answer.onProblem("Disconnected", true)
        clock.idle()
        assertFalse(showsText("Studio"))
        tap("Retry")
        assertFalse(showsText("Studio"))
        val file = File.createTempFile("retry", null)
        old.onListen(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_WRITE_ONLY), "Studio")
        answer.onListen(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_WRITE_ONLY), "Office")
        waitFor("retry") { voice.state == State.LISTENING }
        assertTrue(showsText("Office"))
        assertFalse(showsText("Studio"))
        clock.idleFor(Duration.ofMillis(700))
        stop()
        answer.onText("Hello")
        clock.idle()
        assertFalse(showsText("Office"))
        listen("   ")
        assertFalse(showsText("Office"))
        assertFalse(showsText("   "))
        stop()
    }

    @Test fun `the microphone opens only after a computer answered`() {
        assertEquals(listOf("prepare"), asked, "the check starts when the keyboard opens")
        assertTrue(tapMicrophone())
        clock.idleFor(Duration.ofSeconds(20))
        assertEquals(State.STARTING, voice.state)
        assertEquals(0, recorded, "no sound without a computer")
        clock.idleFor(Duration.ofSeconds(11))
        assertEquals(State.PROBLEM, voice.state)
        assertTrue(showsText("No computer ready"))
        assertFalse(showsText("Switch keyboard"))
        assertEquals(0, recorded)
        val old = answer
        tap("Retry")
        assertEquals(listOf("prepare", "start", "cancel", "prepare", "start"), asked)
        old.onNoComputer()
        clock.idle()
        assertEquals(State.STARTING, voice.state, "an old failure cannot interrupt a retry")
    }

    @Test fun `Only Whispers can be selected again without its own keyboard`() {
        val pkg = "com.raythurnvoid.onlywhispers"
        val old = "$pkg/.DictationKeyboard"
        val apps = mutableMapOf("other/.Voice" to "Other")
        addOnlyWhispers(apps, "other/.Voice", setOf(certificate))
        assertEquals("Only Whispers", apps[pkg])
        apps[old] = "Old keyboard"
        addOnlyWhispers(apps, old, setOf(certificate))
        assertEquals(mapOf("other/.Voice" to "Other", old to "Only Whispers"), apps)
        addOnlyWhispers(apps, pkg, setOf(certificate))
        assertEquals(mapOf("other/.Voice" to "Other", pkg to "Only Whispers"), apps)
        addOnlyWhispers(apps, pkg, setOf("untrusted"))
        assertEquals(mapOf("other/.Voice" to "Other"), apps)
    }

    @Test fun `a restored Only Whispers choice works before Android lists its keyboard`() {
        ims.prefs().edit().putString(VoiceConstants.PREF_VOICE_THIRD_PARTY_APP,
            "com.raythurnvoid.onlywhispers/.DictationKeyboard").commit()
        RichInputMethodManager.getInstance().setShortcutsForTesting(emptyList())
        assertTrue(tapMicrophone(), "do not fall through to the system keyboard")
        answer.onNoComputer()
        clock.idle()
        assertTrue(showsText("Retry"))
        assertFalse(showsText("Switch keyboard"))
    }

    @Test fun `a disabled provider does not route the mic to Only Whispers`() {
        ims.prefs().edit().putString(VoiceConstants.PREF_VOICE_THIRD_PARTY_APP, "other/.Voice").commit()
        assertFalse(tapMicrophone())
        assertFalse("start" in asked)
        assertNull(RichInputMethodManager.getInstance().getTargetShortcut(), "do not switch to a different voice app")
    }

    @Test fun `the next microphone tap rechecks after dismissing an error`() {
        assertTrue(tapMicrophone())
        waitForTheLimit()
        dismiss()
        assertEquals(State.IDLE, voice.state)
        asked.clear()
        assertTrue(tapMicrophone())
        assertEquals(listOf("prepare", "start"), asked, "check again after dismissing an error")
    }

    @Test fun `it needs the keys and not the strip`() {
        KeyboardSwitcher.getInstance().stripContainer!!.visibility = View.GONE
        assertTrue(tapMicrophone())
        assertTrue("start" in asked)
        cancelAfter(700)
        asked.clear()
        KeyboardSwitcher.getInstance().wrapperView!!.visibility = View.GONE
        assertTrue(tapMicrophone())
        assertEquals("Show the keys to dictate.", toast())
        assertFalse("start" in asked)
    }

    @Test fun `a service that stops responding leaves Retry and ignores late answers`() {
        assertTrue(tapMicrophone())
        clock.idleFor(Duration.ofSeconds(31))
        assertTrue(showsText("Retry"))
        assertEquals("cancel", asked.last())
        answer.onText("late")
        clock.idle()
        assertTrue(inserted.isEmpty())
        assertEquals(State.PROBLEM, voice.state)
    }

    @Test fun `service loss while starting stays in the keyboard`() {
        assertTrue(tapMicrophone())
        val connection = ReflectionHelpers.getField<ServiceConnection>(voice, "connection")
        connection.onServiceDisconnected(ComponentName("com.raythurnvoid.onlywhispers", "VoiceService"))
        assertTrue(showsText("Retry"))
        assertFalse(showsText("Switch keyboard"))
        assertEquals(0, recorded)
    }

    @Test fun `a late callback cannot replace text waiting for insertion`() {
        listen()
        stop()
        goTo(notes)
        answer.onText("first")
        answer.onNoComputer()
        clock.idle()
        assertEquals(State.TEXT_WAITING, voice.state)
        tap("Insert")
        assertEquals(listOf("1: first"), inserted)
    }

    @Test fun `phone unavailable before listening offers Edit without Google`() {
        googleService(true)
        val text = selectedWord()
        tapMicrophone()
        // Force the generated one-way proxy to send a parcel to the real callback.
        val remote = object : android.os.IBinder by answer.asBinder() {
            override fun queryLocalInterface(descriptor: String): android.os.IInterface? = null
        }
        val previous = IVoiceInputCallback.Stub.asInterface(remote)
        previous.onText("")
        clock.idle()
        val result = voice.state
        waitForTheLimit()
        assertEquals(result, voice.state)
        assertTrue(inserted.isEmpty())
        assertEquals(0, recorded)
        assertNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        assertEquals("Keep this word", text.toString())
        assertEquals(5, android.text.Selection.getSelectionStart(text))
        assertEquals(9, android.text.Selection.getSelectionEnd(text))
        assertEquals(State.PROBLEM, result)
        assertTrue(showsText("Phone model unavailable"))
        tap("Edit")
        assertEquals("com.raythurnvoid.onlywhispers.COMPUTERS", shadowOf(app).nextStartedActivity.action)
        cancelAfter(700)
        tapMicrophone()
        previous.onText("")
        clock.idle()
        assertEquals(State.STARTING, voice.state)
        cancelAfter(700)
        answer.onText("")
        clock.idle()
        assertEquals(State.IDLE, voice.state)
        assertTrue(inserted.isEmpty())
    }

    @Test fun `an empty result leaves the field empty`() {
        listen()
        stop()
        answer.onText("")
        clock.idle()
        assertTrue(inserted.isEmpty(), "silence must not commit text")
        assertEquals(State.IDLE, voice.state)
        assertFalse(screen.isShown)
    }

    private fun selectedWord(): android.text.Editable {
        val field = object : BaseInputConnection(View(app), true) {
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                inserted.add(text.toString())
                return super.commitText(text, newCursorPosition)
            }
        }
        val text = checkNotNull(field.editable)
        text.append("Keep this word")
        field.setSelection(5, 9)
        ReflectionHelpers.setField(ims, "mStartedInputConnection", field)
        return text
    }

    @Test fun `a whitespace result keeps the selected text`() {
        val text = selectedWord()
        listen()
        stop()
        answer.onText(" \t\n")
        clock.idle()
        assertEquals("Keep this word", text.toString())
        assertEquals(5, android.text.Selection.getSelectionStart(text))
        assertEquals(9, android.text.Selection.getSelectionEnd(text))
        assertTrue(inserted.isEmpty())
        assertEquals(State.IDLE, voice.state)
        assertFalse(screen.isShown)
    }

    @Test fun `a long silence does not stop it and the text goes in once and unchanged`() {
        val sound = listen()
        waitFor("a minute of silence") { recorded > 1_200 }
        assertEquals(State.LISTENING, voice.state)
        stop()
        assertEquals(recorded * 1_600L, sound.length(), "all sound reached Only Whispers")
        clock.idleFor(Duration.ofSeconds(119)) // the computer may need this long
        assertEquals(State.WRITING, voice.state)
        answer.onText(" first line\nSECOND,line ")
        answer.onText("again")
        clock.idle()
        assertEquals(listOf("1:  first line\nSECOND,line "), inserted)
        assertEquals(State.IDLE, voice.state)
    }

    @Test fun `text for a field that is gone waits for a tap`() {
        listen()
        stop()
        goTo(EditorInfo().apply { packageName = "bank"; fieldId = 7; inputType = InputType.TYPE_CLASS_TEXT })
        answer.onText("secret plan")
        clock.idle()
        assertEquals(emptyList(), inserted, "nothing goes into another field by itself")
        assertTrue(showsText("Your text is ready"))
        goTo(password)
        assertTrue(tapMicrophone())
        assertFalse(showsText("Your text is ready"), "never into a password field")
        goTo(notes)
        assertTrue(showsText("Your text is ready"), "the text is not lost")
        tap("Insert")
        assertEquals(listOf("1: secret plan"), inserted)
        assertEquals(State.IDLE, voice.state)
    }

    @Test fun `a field change while listening closes the microphone`() {
        listen()
        goTo(password)
        assertEquals(State.WRITING, voice.state)
        microphoneEnds()
        val before = recorded
        Thread.sleep(50)
        assertEquals(before, recorded)
        assertFalse("cancel" in asked, "the spoken words are kept")
    }

    @Test fun `nothing is recorded in a password field`() {
        goTo(password)
        assertTrue(tapMicrophone())
        assertEquals(State.IDLE, voice.state)
        assertEquals("Not in password fields.", toast())
        assertFalse("start" in asked)
        assertEquals(0, recorded)
    }

    @Test fun `two web fields can have the same ID and text after a restart`() {
        listen()
        stop()
        goTo(notes, restarting = true)
        answer.onText("private")
        clock.idle()
        assertTrue(inserted.isEmpty(), "a restart is not proof of the same field")
        assertTrue(showsText("Insert"))
        tap("Insert")
        assertEquals(listOf("1: private"), inserted)
        listen()
        stop()
        fieldText = "Card number"
        goTo(notes, restarting = true)
        answer.onText("other field")
        clock.idle()
        assertEquals(1, inserted.size)
        assertEquals(State.TEXT_WAITING, voice.state)
    }

    @Test fun `another field of the same window with the same text gets nothing`() {
        listen()
        stop()
        goTo(EditorInfo().apply { packageName = "notes"; fieldId = 5; inputType = InputType.TYPE_CLASS_TEXT }, restarting = true)
        answer.onText("for the first field")
        clock.idle()
        assertEquals(emptyList(), inserted)
        assertEquals(State.TEXT_WAITING, voice.state)
    }

    @Test fun `a problem while the keyboard is closed is shown later`() {
        listen()
        voice.onHidden()
        microphoneEnds()
        answer.onProblem("Connection lost.", true)
        clock.idle()
        voice.onHidden() // the screen turns off
        goTo(notes)
        assertTrue(showsText("Connection lost"))
        voice.onHidden()
        goTo(notes)
        assertFalse(showsText("Connection lost"), "the user has seen it")
    }

    @Test fun `another keyboard in the middle of a dictation tells what happens to the words`() {
        listen()
        voice.release()
        assertEquals("The dictation stopped.\nSay it again.", ShadowToast.getTextOfLatestToast())
    }

    private fun dismiss() {
        screen.findViewById<View>(R.id.dictation_cancel).performClick()
        clock.idle()
    }

    @Test fun `cancel discards and ignores a late text`() {
        listen()
        val old = answer
        dismiss()
        assertEquals("cancel", asked.last())
        old.onText("late")
        clock.idle()
        assertEquals(emptyList(), inserted)
        assertEquals(State.IDLE, voice.state)
        microphoneEnds()
    }

    @Test fun `closing the keyboard keeps the spoken words`() {
        listen()
        voice.onHidden()
        microphoneEnds()
        assertEquals(State.WRITING, voice.state)
        answer.onText("spoken before")
        clock.idle()
        assertEquals(listOf("1: spoken before"), inserted)
    }

    @Test fun `it works after the screen was off with the keyboard open`() {
        voice.onHidden()
        clock.idle() // Robolectric reports a disconnect after an unbind
        assertTrue(tapMicrophone())
        waitForTheLimit()
        assertTrue(showsText("Retry"))
        listen()
        stop()
        answer.onText("after the pause")
        clock.idle()
        assertEquals(listOf("1: after the pause"), inserted)
    }

    @Test fun `a line break does not run a command in a terminal`() {
        goTo(EditorInfo().apply { packageName = "terminal"; fieldId = 3; inputType = InputType.TYPE_NULL })
        listen()
        stop()
        answer.onText("ls\nrm x")
        clock.idle()
        assertEquals(listOf("3: ls rm x"), inserted)
    }

    @Test fun `a double tap neither cancels nor stops`() {
        assertTrue(tapMicrophone())
        assertTrue(tapMicrophone())
        answer.onListen(ParcelFileDescriptor.open(File.createTempFile("sound", null), ParcelFileDescriptor.MODE_WRITE_ONLY), "Studio")
        waitFor("listening") { voice.state == State.LISTENING }
        assertTrue(tapMicrophone())
        assertEquals(State.LISTENING, voice.state)
        assertEquals(1, asked.count { it == "start" })
    }

    @Test fun `problems are shown`() {
        listen()
        stop()
        answer.onProblem("Connection lost.\nYour text is on Studio, on Home.", false)
        clock.idle()
        assertTrue(showsText("Connection lost"))
        assertTrue(showsText("Your text is on Studio, on Home."))
        assertFalse(showsText("Retry"))
        assertFalse(showsText("Switch keyboard"))
    }

    @Suppress("DEPRECATION")
    private fun googleService(local: Boolean, system: Boolean = true) {
        val service = ServiceInfo().apply {
            packageName = if (local) "com.google.android.as" else "com.google.android.tts"
            name = if (local) "com.google.android.apps.miphone.aiai.app.AiAiSpeechRecognitionService"
                else "com.google.android.apps.speech.tts.googletts.service.GoogleTTSRecognitionService"
            exported = true
            applicationInfo = ApplicationInfo().also {
                it.packageName = packageName
                it.flags = ApplicationInfo.FLAG_INSTALLED
                if (system) it.flags = it.flags or ApplicationInfo.FLAG_SYSTEM
            }
        }
        if (local) ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        shadowOf(app.packageManager).addResolveInfoForIntentNoDefaults(Intent(RecognitionService.SERVICE_INTERFACE),
            ResolveInfo().apply { serviceInfo = service })
    }

    private fun fallback(local: Boolean = true): ShadowSpeechRecognizer {
        assertTrue(voice.onSpaceHeld())
        clock.idle()
        answer.onNoComputer()
        clock.idle()
        assertTrue(screen.isShown && showsText("Google"))
        val google = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        val language = Locale.getDefault().stripExtensions().toLanguageTag()
        val support = RecognitionSupport.Builder()
        if (local) support.addInstalledOnDeviceLanguage(language) else support.addOnlineLanguage(language)
        google.triggerSupportResult(support.build())
        clock.idle()
        return google
    }

    private fun result(text: String) = Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
    }

    @Test fun `Google stays in this keyboard and sends the result only once`() {
        RichInputMethodManager.getInstance().setShortcutsForTesting(emptyList())
        googleService(true)
        val google = fallback()
        google.triggerOnReadyForSpeech(Bundle())
        answer.onNoComputer()
        answer.onListen(ParcelFileDescriptor.open(File.createTempFile("sound", null), ParcelFileDescriptor.MODE_WRITE_ONLY), "late")
        clock.idle()
        assertTrue(showsText("Google") && showsText("Listening"))
        assertFalse(showsText("Edit"))
        assertEquals(0, recorded)
        tap("Send")
        assertEquals(State.WRITING, voice.state)
        google.triggerOnResults(result("blue flowers"))
        clock.idle()
        assertEquals(listOf("1: blue flowers"), inserted)
        assertTrue(google.isDestroyed)
        assertEquals(State.IDLE, voice.state)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a small floating keyboard shows the whole online audio warning`() {
        googleService(false)
        fallback(false)
        val density = app.resources.displayMetrics.density
        val width = (220 * density).toInt()
        val height = (120 * density).toInt()
        screen.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        screen.layout(0, 0, width, height)
        val warning = screen.findViewById<TextView>(R.id.dictation_status)
        assertTrue(warning.text.contains("online"))
        assertTrue(warning.layout.height <= warning.height, "warning needs ${warning.layout.height}, has ${warning.height}")
        assertEquals(0, warning.layout.getEllipsisCount(warning.lineCount - 1))
    }

    @Test fun `regular Google waits for consent and Cancel never grants it`() {
        RichInputMethodManager.getInstance().setShortcutsForTesting(emptyList())
        googleService(false)
        val first = fallback(false)
        assertTrue(showsText("Allow Google"))
        assertNull(first.lastRecognizerIntent)
        tap("Cancel")
        assertTrue(first.isDestroyed)
        val second = fallback(false)
        assertNull(second.lastRecognizerIntent)
        tap("Allow Google")
        assertTrue(second.lastRecognizerIntent != null)
        second.triggerOnReadyForSpeech(Bundle())
        tap("Send")
        second.triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        clock.idle()
        assertTrue(inserted.isEmpty())
        assertEquals(State.IDLE, voice.state)
        assertTrue(fallback(false).lastRecognizerIntent != null)
    }

    @Test fun `no device language asks before listening online`() {
        googleService(true)
        googleService(false)
        assertTrue(tapMicrophone())
        answer.onNoComputer()
        clock.idle()
        val local = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        local.triggerSupportResult(RecognitionSupport.Builder().build())
        clock.idle()
        assertTrue(local.isDestroyed)
        assertNull(local.lastRecognizerIntent)
        val regular = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        regular.triggerSupportError(SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT)
        clock.idle()
        assertTrue(showsText("Allow Google"))
        assertNull(regular.lastRecognizerIntent)
        voice.onHidden()
        assertTrue(regular.isDestroyed)
        assertEquals(State.IDLE, voice.state)
    }

    @Test fun `an app with the Google service name cannot record`() {
        googleService(true, system = false)
        assertTrue(tapMicrophone())
        answer.onNoComputer()
        clock.idle()
        assertNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        assertTrue(showsText("Google speech unavailable"))
    }

    @Test fun `a Google error after ready never switches services`() {
        googleService(true)
        googleService(false)
        val google = fallback()
        google.triggerOnReadyForSpeech(Bundle())
        google.triggerOnError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        clock.idle()
        assertEquals(State.PROBLEM, voice.state)
        assertTrue(google.isDestroyed)
        assertTrue(showsText("Retry"))
        assertTrue(inserted.isEmpty())
    }

    @Test fun `Google keeps a partial result with a warning`() {
        googleService(true)
        val google = fallback()
        google.triggerOnReadyForSpeech(Bundle())
        google.triggerOnPartialResults(result("blue"))
        google.triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
        clock.idle()
        assertEquals(listOf("1: blue"), inserted)
        assertEquals("Google heard only part of this", toast())
    }

    @Test fun `Google is cancelled on a field change or Cancel`() {
        googleService(true)
        val google = fallback()
        google.triggerOnReadyForSpeech(Bundle())
        goTo(notes, restarting = true)
        assertTrue(google.isDestroyed)
        val next = fallback()
        next.triggerOnReadyForSpeech(Bundle())
        tap("Cancel")
        assertTrue(next.isDestroyed)
        assertEquals(State.IDLE, voice.state)
        assertTrue(inserted.isEmpty())
    }

    @Test fun `a refusal before recording tries Google but cannot use a missing service`() {
        assertTrue(tapMicrophone())
        answer.onProblem("Studio refused.", true)
        clock.idle()
        assertTrue(showsText("Google speech unavailable"))
        assertTrue(showsText("Retry"))
        assertEquals(0, recorded)
        tap("Edit")
        assertEquals("com.raythurnvoid.onlywhispers.COMPUTERS", shadowOf(app).nextStartedActivity.action)
    }

    @Test fun `no microphone permission opens only the permission screen`() {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        assertTrue(voice.onSpaceHeld())
        assertEquals(MicrophonePermissionActivity::class.java.name, shadowOf(app).nextStartedActivity.component!!.className)
        assertEquals(State.IDLE, voice.state)
        assertFalse("start" in asked)
        assertNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
    }

    @Test fun `a problem after the recording never opens Google`() {
        listen()
        stop()
        answer.onProblem("Connection lost.", true)
        clock.idle()
        assertNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        assertTrue(showsText("Connection lost"))
    }

    @Test fun `Google never starts once Only Whispers asked for sound`() {
        assertTrue(tapMicrophone())
        answer.onListen(ParcelFileDescriptor.open(File.createTempFile("sound", null), ParcelFileDescriptor.MODE_WRITE_ONLY), "Studio")
        answer.onProblem("Connection lost.", true)
        clock.idle()
        microphoneEnds()
        assertNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        assertTrue(showsText("Connection lost"))
    }

    @Test fun `Google does not write into another field`() {
        assertTrue(tapMicrophone())
        goTo(notes, restarting = true)
        answer.onNoComputer()
        clock.idle()
        assertNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        assertTrue(showsText("No computer ready"))
        tap("Retry")
        goTo(notes, restarting = true)
        answer.onProblem("Studio refused.", true)
        clock.idle()
        assertNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        assertTrue(showsText("Studio refused"))
    }

    @Test fun `Google does not start after Cancel`() {
        assertTrue(tapMicrophone())
        cancelAfter(700)
        answer.onNoComputer()
        answer.onProblem("Studio refused.", true)
        clock.idle()
        assertNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        assertEquals(State.IDLE, voice.state)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) // measures the real texts
    fun `Edit stays on the screen even on small keyboards`() {
        assertTrue(tapMicrophone())
        waitForTheLimit()
        val density = app.resources.displayMetrics.density
        fun check(width: Int, height: Int) {
            val edge = (width * density).toInt() to (height * density).toInt()
            screen.measure(View.MeasureSpec.makeMeasureSpec(edge.first, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(edge.second, View.MeasureSpec.EXACTLY))
            screen.layout(0, 0, edge.first, edge.second)
            val edit = screen.findViewById<View>(R.id.dictation_edit)
            assertTrue(edit.width > 0 && edit.right <= (edit.parent as View).width, "$width x $height: Edit")
            val row = screen.findViewById<View>(R.id.dictation_row)
            assertTrue(row.left >= 0 && row.right <= edge.first, "$width x $height: ${row.left}..${row.right}")
        }
        check(411, 300)
        check(800, 200)
        check(220, 120)
        tap("Edit")
        assertEquals("com.raythurnvoid.onlywhispers.COMPUTERS", shadowOf(app).nextStartedActivity.action)
    }

    @Test fun `an added word is sent once, also when Only Whispers says no`() {
        asked.clear()
        voice.addWord("blorp")
        clock.idleFor(Duration.ofMinutes(1))
        assertEquals(listOf("addWord blorp"), asked)
        assertNull(ShadowToast.getLatestToast())
        assertEquals(State.IDLE, voice.state)
    }

    @Test fun `an added word waits for the connection, also when the keyboard closes`() {
        voice.onHidden()
        clock.idle()
        asked.clear()
        voice.addWord("blorp")
        voice.onHidden()
        clock.idle()
        assertEquals(listOf("prepare", "addWord blorp"), asked)
        assertNull(ReflectionHelpers.getField<IVoiceInput?>(voice, "service"), "not connected without need")
    }

    @Test fun `an older Only Whispers does not know addWord`() {
        voice.onHidden()
        clock.idle()
        val older = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int) =
                if (code == FIRST_CALL_TRANSACTION + 5) false.also { asked += "unknown" } else service.onTransact(code, data, reply, flags)
        }
        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName("com.raythurnvoid.onlywhispers", "com.raythurnvoid.onlywhispers.VoiceService"), older)
        asked.clear()
        voice.addWord("blorp")
        clock.idle()
        assertEquals(listOf("prepare", "unknown"), asked)
        assertNull(ShadowToast.getLatestToast())
    }

    @Test fun `no word goes to another app with the same name`() {
        voice.onHidden()
        clock.idle()
        signedBy("00".repeat(32))
        asked.clear()
        voice.addWord("blorp")
        clock.idle()
        assertEquals(emptyList(), asked)
    }

    @Test fun `only the real Only Whispers is used`() {
        voice.onHidden()
        signedBy("00".repeat(32))
        asked.clear()
        goTo(notes)
        assertTrue(tapMicrophone(), "never fall through to an untrusted app")
        assertFalse(showsText("Switch keyboard"))
        assertEquals(emptyList(), asked)
        assertNull(ReflectionHelpers.getField<IVoiceInput?>(voice, "service"))
    }
}
