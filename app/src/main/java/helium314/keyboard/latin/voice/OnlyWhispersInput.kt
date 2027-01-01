// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.voice

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.os.SystemClock
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.Toast
import androidx.core.view.isVisible
import com.leanbitlab.leantype.gif.SigningCerts
import com.leanbitlab.leantype.voice.VoiceConstants
import com.raythurnvoid.onlywhispers.voice.IVoiceInput
import com.raythurnvoid.onlywhispers.voice.IVoiceInputCallback
import helium314.keyboard.compat.refreshDeviceLocked
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.cjk.CjkInputManager
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.InputTypeUtils
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.OutputStream
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.log10

/**
 * Dictation with the Only Whispers app while this keyboard stays open. Only Whispers finds the computer and sends it
 * the sound. Google can take over only before recording starts. The screen runs on the main thread.
 */
class OnlyWhispersInput(private val ims: LatinIME) {
    internal enum class State {
        IDLE,
        /** Only Whispers looks for a computer, then the microphone opens. */
        STARTING,
        ALLOW_GOOGLE,
        LISTENING,
        WRITING,
        /** The text is there, but its field is not. The user puts it in with a button. */
        TEXT_WAITING,
        PROBLEM
    }

    /** One dictation. Late answers of an older one are ignored. */
    private inner class Take : IVoiceInputCallback.Stub() {
        val field = fieldSession
        var sent = false
        /** Only Whispers asked for sound. From then on Google never starts, the user would not know which words count. */
        var asked = false
        @Volatile var level = 0f
        @Volatile var stopped = false
        var computer: String? = null
        var google: GoogleSpeech? = null
        var recognition: Job? = null
        var consent: CompletableDeferred<Unit>? = null

        // these come on other threads
        override fun onListen(sound: ParcelFileDescriptor, computer: String) {
            main.post {
                if (take !== this || google != null || state != State.STARTING) return@post sound.close()
                asked = true
                this.computer = computer.takeIf { it.isNotBlank() }
                listen(this, sound)
                show()
            }
        }
        override fun onText(text: String) = answer {
            // Before onListen an empty answer means This phone could not start. Never try Google.
            if (!asked && text.isEmpty()) problem(ims.getString(R.string.maranza_phone_unavailable), false, edit = true)
            else deliver(this, text)
        }
        override fun onNoComputer() = answer { if (!useGoogle(this)) noComputer() }
        override fun onProblem(message: String, canSayAgain: Boolean) = answer {
            if (asked || !useGoogle(this)) problem(message, canSayAgain)
        }

        fun answer(action: () -> Unit) {
            main.post { if (take === this && google == null) action() }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val signers: () -> Set<String> = { SigningCerts.sha256Digests(ims.packageManager, PACKAGE) }
    private val googlePrefs by lazy { ims.getSharedPreferences("google_speech", Context.MODE_PRIVATE) }
    internal var state = State.IDLE
        private set
    /** Since then the screen has its buttons. */
    private var since = 0L
    private var take: Take? = null
    private var waitingText: String? = null
    private var message = ""
    private var canRetry = false
    private var offerEdit = false
    /** A restart can mean another web field with the same ID and text. */
    private var fieldSession = 0
    private var shown = false
    /** The user went back to the keys. Holding Space shows the screen again. */
    private var typing = false
    /** Space is set to dictate and Only Whispers can be used here. Asking the system is too slow for each drawing of the key. */
    private var spaceReady = false
    private val settingListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Settings.PREF_SPACE_LONG_PRESS || key == VoiceConstants.PREF_VOICE_PROVIDER || key == VoiceConstants.PREF_VOICE_THIRD_PARTY_APP)
            updateSpace()
    }

    private var bound = false
    private var service: IVoiceInput? = null
    /** Words the user added before Only Whispers was connected. */
    private val newWords = mutableListOf<String>()
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = IVoiceInput.Stub.asInterface(binder)
            call { it.prepare() }
            take?.let { if (state == State.STARTING && !it.sent) send(it) }
            newWords.forEach { word -> call { it.addWord(word) } }
            newWords.clear()
            if (!shown && state != State.WRITING) unbind()
        }

        override fun onServiceDisconnected(name: ComponentName) = lost()

        override fun onBindingDied(name: ComponentName) = lost()
        override fun onNullBinding(name: ComponentName) = lost()
    }

    init {
        ims.prefs().registerOnSharedPreferenceChangeListener(settingListener)
    }

    /** The keys write into a search or into a saved clip, but the dictated text goes to the app. */
    private fun isOtherText() = KeyboardSwitcher.getInstance().run { isGifPickerShowing || clipboardHistoryView?.inEditMode == true }

    /** Whether holding Space starts a dictation now. The key shows a microphone then. */
    val dictatesOnSpace get() = spaceReady && !isOtherText()

    private fun updateSpace() {
        spaceReady = shown && Settings.readSpaceLongPress(ims.prefs()) == "dictate" && isChosen() && blocked() == null && bind()
        KeyboardSwitcher.getInstance().mainKeyboardView?.invalidateAllKeys()
    }

    /** Returns false when Only Whispers cannot record, for the list of keyboards. */
    fun onSpaceHeld(): Boolean {
        if (isOtherText()) return false
        if (sayBlocked()) return true
        // the only way back to a finished text, also when Only Whispers is gone or another voice app is chosen by now
        if (state == State.WRITING || state == State.TEXT_WAITING) {
            showAgain()
            return true
        }
        return isChosen() && bind() && onMicrophoneKey()
    }

    private fun showAgain() {
        typing = false
        since = SystemClock.elapsedRealtime()
        show()
    }

    /** Space, Retry, or a microphone key that the user put somewhere. Only another provider may fall through to LeanType's voice shortcut. */
    fun onMicrophoneKey(): Boolean {
        if (!isChosen()) return false
        if (sayBlocked()) return true
        when (state) {
            State.STARTING, State.ALLOW_GOOGLE -> return true
            State.LISTENING -> {
                // a second tap on what started it is no Stop
                if (!isNewButton()) stop()
                return true
            }
            State.WRITING, State.TEXT_WAITING -> {
                showAgain()
                return true
            }
            State.IDLE, State.PROBLEM -> {}
        }
        if (KeyboardSwitcher.getInstance().wrapperView?.isShown != true) {
            // with a physical keyboard there can be only the strip, and this screen needs the height of the keys
            toast(ims.getString(R.string.maranza_no_keys))
            return true
        }
        shown = true // turning the screen off and on does not close the keyboard
        start()
        return true
    }

    fun onStartInput(info: EditorInfo?, restarting: Boolean) {
        if (restarting && take?.google == null) fieldSession++
        else changeField()
        if (info != null && isPassword(info)) leave()
    }

    fun onFinishInput() = changeField()

    fun onStartInputView(info: EditorInfo) {
        shown = true
        show()
        // the computers are checked before the user holds Space
        if (!isPassword(info) && isChosen() && bind()) call { it.prepare() }
        updateSpace()
    }

    /** The user closed the keyboard or turned the screen off. */
    fun onHidden() {
        typing = false
        if (shown && state == State.PROBLEM) finish()
        shown = false
        leave()
        if (state != State.WRITING && newWords.isEmpty()) unbind()
    }

    /** One try, and the user sees no error: the word is in the dictionary of this phone. Only Whispers waits for the computers. */
    fun addWord(word: String) {
        if (!bind()) return
        if (service != null) call { it.addWord(word) } else newWords += word
    }

    fun release() {
        ims.prefs().unregisterOnSharedPreferenceChangeListener(settingListener)
        // the user chose another keyboard: there is no screen any more to say it
        if (take?.google == null) lossMessage()?.let { Toast.makeText(ims, it, Toast.LENGTH_LONG).show() }
        leave()
        take = null
        unbind()
    }

    private fun changeField() {
        fieldSession++
        leave()
    }

    /** The microphone must not stay open. Spoken words are kept: the computer still writes them. */
    private fun leave() {
        if (take?.google != null) return cancel()
        when (state) {
            State.STARTING -> cancel()
            State.LISTENING -> stop()
            else -> {}
        }
    }

    private fun start() {
        if (ims.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            change(State.IDLE)
            return ims.startActivity(Intent(ims, MicrophonePermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        if (!bind()) return problem(ims.getString(R.string.maranza_unavailable), true)
        // Holding Space is also a retry after the user dismissed the error.
        if (canRetry && service != null) call { it.prepare() }
        canRetry = false
        val next = Take()
        take = next
        change(State.STARTING)
        if (service != null) send(next)
        if (!next.sent) main.postDelayed({ if (take === next && !next.sent) lost() }, CONNECT_MS)
    }

    private fun send(next: Take) {
        next.sent = true
        if (!call { it.start(next) }) return lost()
        main.postDelayed({
            if (take === next && next.google == null && state == State.STARTING) {
                call { it.cancel() }
                noComputer()
            }
        }, START_MS)
    }

    private fun listen(current: Take, sound: ParcelFileDescriptor) {
        thread(name = "OnlyWhispersSound") {
            val heard = try {
                ParcelFileDescriptor.AutoCloseOutputStream(sound).use { record(current, it) }
            } catch (e: IOException) {
                true // Only Whispers took enough sound or stopped listening, its answer follows
            } catch (e: Exception) {
                Log.w(TAG, "microphone failed", e)
                false
            }
            current.answer {
                if (!heard && state == State.STARTING) {
                    call { it.cancel() }
                    problem(ims.getString(R.string.maranza_microphone_failed), true)
                } else if (state == State.STARTING || state == State.LISTENING) change(State.WRITING)
            }
        }
    }

    /** Returns false when no sound came. */
    private fun record(current: Take, out: OutputStream): Boolean {
        var heard = false
        VoiceMicrophone().use { microphone ->
            microphone.start()
            val part = ByteArray(PART_BYTES)
            while (!current.stopped) {
                val size = microphone.read(part)
                if (size <= 0) break
                if (!heard) current.answer {
                    if (state == State.STARTING) {
                        change(State.LISTENING)
                        screen()?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    }
                }
                heard = true
                current.level = level(part, size)
                out.write(part, 0, size)
            }
        }
        return heard
    }

    /** The end of the sound tells the computer to write. */
    private fun stop() {
        take?.stopped = true
        change(State.WRITING)
        take?.google?.stop()
    }

    private fun cancel() {
        if (take?.google != null) take?.recognition?.cancel() else call { it.cancel() }
        finish()
    }

    private fun deliver(current: Take, text: String) {
        if (text.isBlank()) return finish()
        current.stopped = true
        if (current.field == fieldSession && write(text)) return finish()
        waitingText = text
        take = null
        change(State.TEXT_WAITING)
        if (shown && screen()?.isVisible != true) toast(ims.getString(R.string.maranza_text_later))
        if (!shown) unbind()
    }

    private fun insertWaitingText() {
        if (waitingText?.let { write(it) } == true) finish()
    }

    /** Writes nothing and returns false in a password field or when no field has the focus. */
    private fun write(text: String): Boolean {
        val info = ims.currentInputEditorInfo ?: return false
        val field = field() ?: return false
        if (isPassword(info)) return false
        finishTypedWord(field)
        // in a terminal, a field without a class, a line break is the Enter key and would run each line
        val hasClass = info.inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_NULL
        return field.commitText(if (hasClass) text else text.replace('\n', ' '), 1)
    }

    /** A word still being typed is the composing text of the field: the dictated text would replace it. */
    private fun finishTypedWord(field: InputConnection) {
        val cjkManager = CjkInputManager.getInstance(ims)
        if (cjkManager.isComposing) cjkManager.clearComposition(field)
        if (!ims.inputLogic.wordComposer.isComposingWord()) return
        ims.mHandler.cancelUpdateSuggestionStrip()
        ims.inputLogic.finishInput()
        ims.setNeutralSuggestionStrip()
    }

    /** Android gives a keyboard a connection to nowhere when no field has the focus. */
    private fun field(): InputConnection? =
        ims.currentInputConnection?.takeIf { it !== ims.currentInputBinding?.connection }

    private fun isPassword(info: EditorInfo) = InputTypeUtils.isAnyPasswordInputType(info.inputType)

    /** Only Whispers has finished its search without asking for sound. */
    private fun useGoogle(current: Take): Boolean {
        if (current.asked || state != State.STARTING || current.field != fieldSession || !shown || blocked() != null) return false
        val google = GoogleSpeech(ims)
        current.google = google
        current.computer = ims.getString(R.string.maranza_google)
        show()
        current.recognition = CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                val text = google.recognize(
                    allowOnline = {
                        if (!googlePrefs.getBoolean(ALLOW_ONLINE, false)) {
                            val consent = CompletableDeferred<Unit>()
                            current.consent = consent
                            change(State.ALLOW_GOOGLE)
                            consent.await()
                            current.consent = null
                        }
                    },
                    starting = {
                        if (blocked() != null) throw CancellationException()
                        change(State.STARTING)
                    },
                    ready = { change(State.LISTENING) },
                    level = { current.level = it },
                    ended = { change(State.WRITING) }
                )
                if (take !== current) return@launch
                if (blocked() != null) return@launch finish()
                deliver(current, text)
                if (google.isPart) toast(ims.getString(R.string.maranza_google_part))
            } catch (_: CancellationException) {
                if (take === current) finish()
            } catch (error: Exception) {
                val message = (error as? SpeechProblem)?.messageId ?: R.string.maranza_google_failed
                if (take === current) problem(ims.getString(message), true, edit = true)
            }
        }
        return true
    }

    private fun noComputer() = problem(ims.getString(R.string.maranza_no_computer), true, edit = true)

    private fun problem(text: String, retry: Boolean, edit: Boolean = false) {
        take?.stopped = true
        take = null
        message = text
        canRetry = retry
        offerEdit = edit
        change(State.PROBLEM)
        if (shown && screen()?.isVisible != true) toast(text)
        if (typing) finish()
        if (!shown) unbind()
    }

    private fun lost() {
        unbind()
        if (CERTIFICATE !in signers()) updateSpace() // it was removed
        if (take?.google != null) return
        when (state) {
            State.STARTING -> problem(ims.getString(R.string.maranza_unavailable), true)
            State.LISTENING, State.WRITING -> problem(ims.getString(lossMessage()!!), true)
            else -> {}
        }
    }

    /** The computer keeps a dictation only after the end of its sound. */
    private fun lossMessage() = when (state) {
        State.LISTENING -> R.string.maranza_say_again
        State.WRITING, State.TEXT_WAITING -> R.string.maranza_stopped
        else -> null
    }

    private fun finish() {
        take?.stopped = true
        take = null
        waitingText = null
        typing = false
        change(State.IDLE)
        if (!shown) unbind()
    }

    private fun change(next: State) {
        if (state != next) since = SystemClock.elapsedRealtime()
        state = next
        show()
    }

    private fun isNewButton(time: Long = NEW_BUTTON_MS) = SystemClock.elapsedRealtime() - since < time

    private fun screen(): DictationScreen? = KeyboardSwitcher.getInstance().wrapperView?.rootView?.findViewById(R.id.dictation_screen)

    private fun toast(text: String) = KeyboardSwitcher.getInstance().showToast(text, false)

    private fun show() {
        val screen = screen() ?: return
        // the user must be able to type a password while an earlier text is still written
        if (state == State.IDLE || typing || ims.currentInputEditorInfo?.let(::isPassword) == true) return screen.hide()
        // another finger can still hold a key, like Enter, and would press it when it goes up
        if (!screen.isVisible) KeyboardSwitcher.getInstance().mainKeyboardView?.cancelAllOngoingEvents()
        /** A tap that was meant for the button before does nothing. */
        fun action(label: Int, run: () -> Unit) = DictationScreen.Action(label) { if (!isNewButton()) run() }
        // it can lie under Retry: the second tap of a double tap is no Cancel
        val cancel = DictationScreen.Action(android.R.string.cancel) {
            if (state != State.STARTING || !isNewButton(ViewConfiguration.getDoubleTapTimeout().toLong())) cancel()
        }
        val keepTyping = action(R.string.maranza_keep_typing) {
            typing = true
            show()
            if (state == State.TEXT_WAITING) toast(ims.getString(R.string.maranza_text_later))
        }
        val notYet = DictationScreen.Action(R.string.maranza_send, null)
        val google = take?.google != null
        val edit: (() -> Unit)? = if (google || take?.field != fieldSession) null else ({ editComputers() })
        when (state) {
            State.IDLE -> {}
            State.ALLOW_GOOGLE -> screen.show(ims.getString(R.string.maranza_google_prompt), cancel = cancel,
                computer = take?.computer, main = action(R.string.maranza_google_allow) {
                    val consent = take?.consent ?: return@action
                    if (blocked() != null) return@action cancel()
                    googlePrefs.edit().putBoolean(ALLOW_ONLINE, true).apply()
                    consent.complete(Unit)
                })
            State.STARTING -> screen.show(ims.getString(if (google) R.string.maranza_google_checking else R.string.maranza_checking),
                cancel = cancel, main = notYet, computer = take?.computer, onEdit = edit.takeIf { take?.computer != null }, hasWave = true)
            State.LISTENING -> screen.show(ims.getString(R.string.maranza_listening), cancel = cancel,
                main = action(R.string.maranza_send) { stop() }, computer = take?.computer, onEdit = edit,
                hasWave = true, since = since, level = { take?.level ?: 0f })
            State.WRITING -> screen.show(ims.getString(R.string.maranza_writing), cancel = cancel, main = notYet,
                // in another field the text will wait, so the user can go on there
                other = keepTyping.takeIf { take?.field != fieldSession }, computer = take?.computer?.takeIf { take?.field == fieldSession },
                onEdit = edit, hasWave = true, writing = true)
            State.TEXT_WAITING -> screen.show(ims.getString(R.string.maranza_text_ready),
                cancel = DictationScreen.Action(R.string.maranza_discard) { finish() },
                main = action(R.string.maranza_insert) { insertWaitingText() }, other = keepTyping)
            State.PROBLEM -> screen.show(message.substringBefore('\n').removeSuffix("."), message.substringAfter('\n', ""),
                cancel = DictationScreen.Action(R.string.maranza_close) { finish() },
                main = if (canRetry) action(R.string.voice_retry_button) { onMicrophoneKey() } else null,
                computer = if (offerEdit) ims.getString(R.string.maranza_computers) else null,
                onEdit = if (offerEdit) ({ editComputers() }) else null)
        }
    }

    /** Opens the list of computers in Only Whispers. */
    fun editComputers(): Boolean {
        if (!isChosen() || blocked() != null || !shown) return false
        try {
            if (CERTIFICATE !in signers()) throw ActivityNotFoundException()
            ims.startActivity(Intent("$PACKAGE.COMPUTERS").setPackage(PACKAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            toast(ims.getString(R.string.maranza_update))
            return true
        }
        // Never leave the microphone recording behind another app.
        if (state == State.LISTENING) stop()
        return true
    }

    /** Why this field or phone gets no dictation. */
    private fun blocked(): Int? = when {
        ims.currentInputEditorInfo?.let(::isPassword) != false -> R.string.maranza_no_password
        refreshDeviceLocked(ims) -> R.string.maranza_locked
        else -> null
    }

    private fun sayBlocked() = blocked()?.let { toast(ims.getString(it)) } != null

    /** A restored choice can be a component ID. Android may still be loading the shortcuts. */
    private fun isChosen(): Boolean {
        val richImm = RichInputMethodManager.getInstance()
        if (richImm.currentVoiceProvider != VoiceConstants.VOICE_PROVIDER_THIRD_PARTY) return false
        val app = ims.prefs().getString(VoiceConstants.PREF_VOICE_THIRD_PARTY_APP, null)
        return if (app.isNullOrEmpty() || app == VoiceConstants.VOICE_APP_SYSTEM_DEFAULT)
            richImm.getTargetShortcut()?.imi?.packageName == PACKAGE
        else app.substringBefore('/') == PACKAGE
    }

    private fun bind(): Boolean {
        if (bound) return true
        // another app could have the same name
        if (CERTIFICATE !in signers()) return false
        val intent = serviceIntent()
        bound = try {
            ims.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            Log.w(TAG, "Cannot bind Only Whispers", e)
            return false
        }
        if (!bound) ims.unbindService(connection) // an older Only Whispers has no such service
        return bound
    }

    private fun unbind() {
        if (bound) ims.unbindService(connection)
        bound = false
        service = null
        newWords.clear()
    }

    private fun call(action: (IVoiceInput) -> Unit): Boolean = try {
        service?.let(action) != null
    } catch (e: RemoteException) {
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "Only Whispers does not know this build")
        false
    }

    internal companion object {
        fun serviceIntent() = Intent().setClassName(PACKAGE, "$PACKAGE.VoiceService")

        private const val TAG = "OnlyWhispersInput"
        private const val ALLOW_ONLINE = "allow_online"
        const val PACKAGE = "com.raythurnvoid.onlywhispers"
        /** SHA-256 of the certificate that signs Only Whispers. */
        const val CERTIFICATE = "4f8d021269790d1c4e3e6587de1cd1605abb83c488244e5cffecaeb19b0627cf"
        private const val CONNECT_MS = 3_000L
        private const val START_MS = 30_000L
        private const val NEW_BUTTON_MS = 600L
        /** 50 ms of sound */
        private const val PART_BYTES = 1_600

        /** From 0 (a quiet room) to 1 (a very loud voice), in decibels, so a quiet voice shows too. */
        private fun level(part: ByteArray, size: Int): Float {
            var sum = 0f
            for (i in 0 until size - 1 step 2) sum += abs((part[i + 1].toInt() shl 8) or (part[i].toInt() and 0xff))
            val average = sum / (size / 2) / 32_768
            return ((20 * log10(average) + 50) / 42).coerceIn(0f, 1f)
        }
    }
}
