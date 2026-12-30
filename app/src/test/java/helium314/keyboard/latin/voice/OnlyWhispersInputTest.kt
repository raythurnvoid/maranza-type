// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.voice

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.ServiceConnection
import android.media.AudioFormat
import android.media.AudioRecord
import android.os.Looper
import android.os.ParcelFileDescriptor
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
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.BuildConfig
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.Shortcut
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
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.Duration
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
    private val asked = mutableListOf<String>()
    private lateinit var answer: IVoiceInputCallback
    private val service = object : IVoiceInput.Stub() {
        override fun prepare() { asked += "prepare" }
        override fun start(callback: IVoiceInputCallback) { asked += "start"; answer = callback }
        override fun cancel() { asked += "cancel" }
        override fun computers() = throw android.os.RemoteException("Older service")
        override fun setComputerOrder(revision: String, order: IntArray) = false
    }
    private val notes = EditorInfo().apply { packageName = "notes"; fieldId = 1; inputType = InputType.TYPE_CLASS_TEXT }
    private val password = EditorInfo().apply {
        packageName = "notes"; fieldId = 2
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }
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
        val view = ims.onCreateInputView()
        Robolectric.buildActivity(Activity::class.java).setup().visible().get().setContentView(view)
        val name = "com.raythurnvoid.onlywhispers"
        ims.prefs().edit().putString(VoiceConstants.PREF_VOICE_PROVIDER, VoiceConstants.VOICE_PROVIDER_THIRD_PARTY)
            .putString(VoiceConstants.PREF_VOICE_THIRD_PARTY_APP, name).commit()
        RichInputMethodManager.getInstance().setShortcutsForTesting(listOf(Shortcut(InputMethodInfo(name, "DictationKeyboard", name, null),
            InputMethodSubtype.InputMethodSubtypeBuilder().setSubtypeMode("voice").build())))
        voice = OnlyWhispersInput(ims)
        signedBy(certificate)
        goTo(notes)
    }

    @After fun tearDown() {
        voice.release()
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
        assertTrue(tapMicrophone())
        assertEquals(State.WRITING, voice.state)
        microphoneEnds()
    }

    private fun microphoneEnds() {
        fun open() = Thread.getAllStackTraces().keys.any { it.name == "OnlyWhispersSound" && it.isAlive }
        waitFor("microphone closed") { !open() }
    }

    private fun texts(view: View = KeyboardSwitcher.getInstance().suggestionStripView!!): List<TextView> = when (view) {
        is TextView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun tap(label: String) {
        texts().single { it.text.toString() == label }.performClick()
        clock.idle()
    }

    private fun showsText(text: String) = texts().any { it.isShown && it.text.toString() == text }

    @Test fun `a tap while saving waits for the new computer order`() {
        ReflectionHelpers.setField(voice, "savingOrder", true)
        assertTrue(tapMicrophone())
        assertEquals(State.STARTING, voice.state)
        assertFalse("start" in asked, "started with the previous computer order")
    }

    @Test fun `editing on an older service ends capture without losing the dictation`() {
        listen()
        val label = texts().single { it.text == "Studio" }
        assertTrue(label.isClickable)
        assertTrue(label.layoutParams.width == android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        label.performClick()
        assertEquals(State.WRITING, voice.state)
        microphoneEnds()
        answer.onText("Already recorded.")
        clock.idle()
        assertEquals(listOf("1: Already recorded."), inserted)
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
        answer.onNoComputer()
        clock.idle()
        assertEquals(State.PROBLEM, voice.state, "no computer keeps the error in this keyboard")
        assertTrue(showsText("No computer ready."))
        assertTrue(showsText("Switch keyboard"))
        assertEquals(0, recorded)
        val old = answer
        tap("Retry")
        assertEquals(listOf("prepare", "start", "prepare", "start"), asked)
        old.onNoComputer()
        clock.idle()
        assertEquals(State.STARTING, voice.state, "an old failure cannot interrupt a retry")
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
        answer.onNoComputer()
        clock.idle()
        dismiss()
        assertEquals(State.IDLE, voice.state)
        asked.clear()
        assertTrue(tapMicrophone())
        assertEquals(listOf("prepare", "start"), asked, "check again after dismissing an error")
    }

    @Test fun `a hidden strip does not switch keyboards or record`() {
        KeyboardSwitcher.getInstance().suggestionStripView!!.visibility = View.GONE
        assertTrue(tapMicrophone())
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
        assertTrue(showsText("Switch keyboard"))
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
        assertTrue(showsText("Your text is ready."))
        goTo(password)
        assertFalse(showsText("Your text is ready."))
        assertTrue(tapMicrophone())
        tap("Insert")
        assertEquals(emptyList(), inserted, "never into a password field")
        goTo(notes)
        assertTrue(showsText("Your text is ready."), "the text is not lost")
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
        assertEquals(State.PROBLEM, voice.state)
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
        assertTrue(showsText("Connection lost."))
        voice.onHidden()
        goTo(notes)
        assertFalse(showsText("Connection lost."), "the user has seen it")
    }

    @Test fun `another keyboard in the middle of a dictation tells what happens to the words`() {
        listen()
        voice.release()
        assertEquals("The dictation stopped. Say it again.", ShadowToast.getTextOfLatestToast())
    }

    private fun dismiss() {
        val strip = KeyboardSwitcher.getInstance().suggestionStripView!!
        val buttons = ArrayList<View>()
        strip.findViewsWithText(buttons, app.getString(android.R.string.cancel), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
        buttons.single().performClick()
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
        answer.onNoComputer()
        clock.idle()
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
        assertTrue(showsText("Connection lost. Your text is on Studio, on Home."))
        assertFalse(showsText("Retry"))
        assertFalse(showsText("Switch keyboard"))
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
