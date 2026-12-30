// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.voice

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.os.SystemClock
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.Toast
import com.leanbitlab.leantype.gif.SigningCerts
import com.leanbitlab.leantype.voice.VoiceConstants
import com.raythurnvoid.onlywhispers.voice.IVoiceInput
import com.raythurnvoid.onlywhispers.voice.IVoiceInputCallback
import helium314.keyboard.compat.isDeviceLocked
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.cjk.CjkInputManager
import helium314.keyboard.latin.suggestions.VoiceVisualizerView
import helium314.keyboard.latin.utils.InputTypeUtils
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.prefs
import java.io.IOException
import java.io.OutputStream
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.log10

/**
 * Dictation with the Only Whispers app while this keyboard stays open. Only Whispers finds the computer and sends it
 * the sound. The microphone opens only after a computer has answered. All functions run on the main thread.
 */
class OnlyWhispersInput(private val ims: LatinIME) {
    internal enum class State {
        IDLE,
        /** Only Whispers looks for a computer, then the microphone opens. */
        STARTING,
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
        @Volatile var level = 0f
        @Volatile var stopped = false
        var computer: String? = null

        // these come on other threads
        override fun onListen(sound: ParcelFileDescriptor, computer: String) {
            main.post {
                if (take !== this || state != State.STARTING) return@post sound.close()
                this.computer = computer.takeIf { it.isNotBlank() }
                listen(this, sound)
                show()
            }
        }
        override fun onText(text: String) = answer { deliver(this, text) }
        override fun onNoComputer() = answer { problem(ims.getString(R.string.maranza_no_computer), true) }
        override fun onProblem(message: String, canSayAgain: Boolean) = answer { problem(message, canSayAgain) }

        fun answer(action: () -> Unit) {
            main.post { if (take === this) action() }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val signers: () -> Set<String> = { SigningCerts.sha256Digests(ims.packageManager, PACKAGE) }
    internal var state = State.IDLE
        private set
    /** Since then the strip has its buttons. */
    private var since = 0L
    private var take: Take? = null
    private var waitingText: String? = null
    private var message = ""
    private var canRetry = false
    private var offerSwitch = false
    /** A restart can mean another web field with the same ID and text. */
    private var fieldSession = 0
    private var shown = false

    private var bound = false
    private var service: IVoiceInput? = null
    private var picker: android.app.AlertDialog? = null
    private var openingPicker = false
    private var savingOrder = false
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = IVoiceInput.Stub.asInterface(binder)
            call { it.prepare() }
            if (openingPicker) loadComputers()
            take?.let { if (state == State.STARTING && !it.sent) send(it) }
        }

        override fun onServiceDisconnected(name: ComponentName) = lost()

        override fun onBindingDied(name: ComponentName) = lost()
        override fun onNullBinding(name: ComponentName) = lost()
    }

    /** Only another provider may fall through to LeanType's voice shortcut. */
    fun onMicrophoneKey(): Boolean {
        when (state) {
            State.STARTING, State.WRITING -> return true
            State.LISTENING -> {
                // a second tap on the key that started it is no Stop
                if (!isNewButton()) stop()
                return true
            }
            State.TEXT_WAITING -> {
                show()
                return true
            }
            State.IDLE, State.PROBLEM -> {}
        }
        if (!isChosen()) return false
        if (strip()?.isShown != true) {
            KeyboardSwitcher.getInstance().showToast(ims.getString(R.string.maranza_no_strip), false)
            return true
        }
        shown = true // turning the screen off and on does not close the keyboard
        start()
        return true
    }

    fun onStartInput(info: EditorInfo?, restarting: Boolean) {
        if (restarting) fieldSession++
        else changeField()
        if (info != null && isPassword(info)) leave()
    }

    fun onFinishInput() = changeField()

    fun onStartInputView(info: EditorInfo) {
        shown = true
        if ((state == State.TEXT_WAITING || state == State.PROBLEM) && isPassword(info)) strip()?.hideVoiceStatus()
        else if (state != State.IDLE) show()
        // the computers are checked before the user taps the microphone
        if (!isPassword(info) && isChosen() && bind()) call { it.prepare() }
    }

    /** The user closed the keyboard or turned the screen off. */
    fun onHidden() {
        closePicker()
        if (shown && state == State.PROBLEM) finish()
        shown = false
        leave()
        if (state != State.WRITING) unbind()
    }

    fun release() {
        closePicker()
        // the user chose another keyboard: there is no strip any more to say it
        lossMessage()?.let { Toast.makeText(ims, it, Toast.LENGTH_LONG).show() }
        leave()
        take = null
        unbind()
    }

    private fun changeField() {
        closePicker()
        fieldSession++
        leave()
    }

    /** The microphone must not stay open. Spoken words are kept: the computer still writes them. */
    private fun leave() {
        when (state) {
            State.STARTING -> cancel()
            State.LISTENING -> stop()
            else -> {}
        }
    }

    private fun start() {
        val info = ims.currentInputEditorInfo
        if (info == null || isPassword(info)) return problem(ims.getString(R.string.maranza_no_password), false)
        if (ims.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            if (isDeviceLocked(ims)) return problem(ims.getString(R.string.maranza_no_microphone), false)
            state = State.IDLE
            strip()?.hideVoiceStatus()
            return ims.startActivity(Intent(ims, MicrophonePermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        if (!bind()) return problem(ims.getString(R.string.maranza_unavailable), true)
        // A mic tap is also a retry after the user dismissed the error.
        if (canRetry && service != null) call { it.prepare() }
        canRetry = false
        val next = Take()
        take = next
        change(State.STARTING)
        if (service != null) send(next)
        if (!next.sent) main.postDelayed({ if (take === next && !next.sent) lost() }, CONNECT_MS)
    }

    private fun send(next: Take) {
        if (savingOrder) return
        next.sent = true
        if (!call { it.start(next) }) return lost()
        main.postDelayed({
            if (take === next && state == State.STARTING) {
                call { it.cancel() }
                problem(ims.getString(R.string.maranza_no_computer), true)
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
                        strip()?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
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
    }

    private fun cancel() {
        call { it.cancel() }
        finish()
    }

    private fun deliver(current: Take, text: String) {
        current.stopped = true
        if (current.field == fieldSession && write(text)) return finish()
        waitingText = text
        take = null
        change(State.TEXT_WAITING)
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

    private fun problem(text: String, retry: Boolean) {
        take?.stopped = true
        take = null
        message = text.replace('\n', ' ')
        canRetry = retry
        // After recording, keep the space for instructions on recovering the text.
        offerSwitch = state != State.LISTENING && state != State.WRITING
        change(State.PROBLEM)
        if (!shown) unbind()
    }

    private fun lost() {
        closePicker()
        unbind()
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
        change(State.IDLE)
        if (!shown) unbind()
    }

    private fun change(next: State) {
        if (state != next) since = SystemClock.elapsedRealtime()
        state = next
        show()
    }

    private fun isNewButton() = SystemClock.elapsedRealtime() - since < NEW_BUTTON_MS

    private fun strip() = KeyboardSwitcher.getInstance().suggestionStripView

    private fun show() {
        val strip = strip() ?: return
        // the user speaks and does not touch the screen
        strip.keepScreenOn = state == State.STARTING || state == State.LISTENING || state == State.WRITING
        val onCancel = Runnable { if (state != State.STARTING || !isNewButton()) cancel() }
        when (state) {
            State.IDLE -> strip.hideVoiceStatus()
            State.STARTING -> strip.showVoiceStatus(ims.getString(R.string.maranza_checking), false, null, onCancel,
                VoiceVisualizerView.Mode.CONNECTING, computer = take?.computer)
            State.LISTENING -> strip.showVoiceStatus(ims.getString(R.string.voice_status_listening), false,
                { if (!isNewButton()) stop() }, onCancel, VoiceVisualizerView.Mode.RECORDING, { take?.level ?: 0f },
                take?.computer, editComputer = { editComputers() })
            State.WRITING -> strip.showVoiceStatus(ims.getString(R.string.voice_status_processing), true, null, onCancel,
                computer = take?.computer, editComputer = { editComputers() })
            State.TEXT_WAITING -> strip.showVoiceErrorWithRetry(ims.getString(R.string.maranza_text_ready),
                { insertWaitingText() }, { finish() }, ims.getString(R.string.maranza_insert),
                // typing needs the strip: the microphone key shows the text again
                { strip.hideVoiceStatus() })
            State.PROBLEM -> strip.showVoiceErrorWithRetry(message,
                if (canRetry) Runnable { onMicrophoneKey() } else null, { finish() },
                onSwitchKeyboard = if (!offerSwitch || voiceKeyboard() == null) null else Runnable {
                    if (state != State.PROBLEM || !shown || isNewButton()) return@Runnable
                    val target = voiceKeyboard() ?: return@Runnable
                    finish()
                    RichInputMethodManager.getInstance().switchToShortcutIme(ims, target)
                })
        }
    }

    private fun closePicker() {
        openingPicker = false
        picker?.dismiss()
        picker = null
    }

    fun editComputers(): Boolean {
        if (!isChosen() || isDeviceLocked(ims) || ims.currentInputEditorInfo?.let(::isPassword) != false) return false
        if (savingOrder || openingPicker || picker?.isShowing == true) return true
        // Never leave the microphone recording behind a dialog.
        if (state == State.LISTENING) stop()
        if (!bind()) {
            Toast.makeText(ims, R.string.maranza_update, Toast.LENGTH_SHORT).show()
            return true
        }
        openingPicker = true
        if (service != null) loadComputers()
        return true
    }

    private fun loadComputers() {
        val remote = service ?: return
        val view = strip() ?: return closePicker()
        thread(name = "OnlyWhispersComputers") {
            // Older services implement only prepare, start and cancel.
            val menu = runCatching { remote.computers() }.getOrNull()
            main.post {
                if (!openingPicker || remote !== service) return@post
                openingPicker = false
                if (!shown || strip() !== view || !view.isShown || isDeviceLocked(ims)) return@post
                val names = menu?.getStringArray("names")
                val revision = menu?.getString("revision")
                if (names == null || revision == null) {
                    Toast.makeText(ims, R.string.maranza_update, Toast.LENGTH_SHORT).show()
                    return@post
                }
                picker = showComputerPicker(view, names, onSave = { order ->
                    savingOrder = true
                    thread(name = "OnlyWhispersOrder") {
                        val saved = runCatching { remote.setComputerOrder(revision, order) }.getOrDefault(false)
                        main.post {
                            savingOrder = false
                            val pending = take?.takeIf { state == State.STARTING && !it.sent }
                            if (saved) {
                                call { it.prepare() }
                                if (pending != null && service != null) send(pending)
                            } else if (pending != null) problem(ims.getString(R.string.maranza_order_failed), false)
                            else Toast.makeText(ims, R.string.maranza_order_failed, Toast.LENGTH_SHORT).show()
                        }
                    }
                }, onPair = {
                    if (CERTIFICATE in signers() && !isDeviceLocked(ims)) {
                        ims.startActivity(Intent("$PACKAGE.PAIR").setClassName(PACKAGE, "$PACKAGE.MainActivity")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                })
            }
        }
    }

    private fun voiceKeyboard() = RichInputMethodManager.getInstance().getTargetShortcut()?.takeIf {
        it.imi.packageName == PACKAGE && isChosen() && CERTIFICATE in signers() &&
            ims.currentInputEditorInfo?.let { info -> !isPassword(info) } == true && !isDeviceLocked(ims)
    }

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
        val intent = Intent().setClassName(PACKAGE, "$PACKAGE.VoiceService")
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
    }

    private fun call(action: (IVoiceInput) -> Unit): Boolean = try {
        service?.let(action) != null
    } catch (e: RemoteException) {
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "Only Whispers does not know this build")
        false
    }

    private companion object {
        const val TAG = "OnlyWhispersInput"
        const val PACKAGE = "com.raythurnvoid.onlywhispers"
        /** SHA-256 of the certificate that signs Only Whispers. */
        const val CERTIFICATE = "4f8d021269790d1c4e3e6587de1cd1605abb83c488244e5cffecaeb19b0627cf"
        const val CONNECT_MS = 3_000L
        const val START_MS = 30_000L
        const val NEW_BUTTON_MS = 600L
        /** 50 ms of sound */
        const val PART_BYTES = 1_600

        /** From 0 (a quiet room) to 1 (a very loud voice), in decibels, so a quiet voice shows too. */
        fun level(part: ByteArray, size: Int): Float {
            var sum = 0f
            for (i in 0 until size - 1 step 2) sum += abs((part[i + 1].toInt() shl 8) or (part[i].toInt() and 0xff))
            val average = sum / (size / 2) / 32_768
            return ((20 * log10(average) + 50) / 42).coerceIn(0f, 1f)
        }
    }
}
