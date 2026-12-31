package com.saturnstudio.tinykey

import android.content.ClipboardManager
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.os.Build
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import com.saturnstudio.tinykey.KeyboardFace.Companion.isNight
import java.text.BreakIterator

/**
 * The keyboard. Records, recognizes and types. The microphone is on only while the button is held, unless the user wants it
 * kept open for as long as the keyboard is there.
 */
class KeyboardService : InputMethodService(), KeyboardActions {
    private var face: KeyboardFace? = null
    private lateinit var talk: Talk
    private val field = Field()
    private val typer = Typer(field).apply { capitals = false }
    private var info = EditorInfo()
    private var editor = 0                    // one per field: what was said into one never lands in another
    private var talkedInto = 0
    private var talkedSecret = false          // that field was a secret one
    private var cursor = -1                   // as the app last reported it ...
    private var anchor = -1                   // ... and the other end of the selection
    private var letters = false
    private var secret = false                // a password, or a field that asks not to be remembered
    private var offsets = emptyMap<Char, Pt>()
    private var panel = KeyboardFace.Panel.KEYS
    private var lastDigits = false
    private var suggestionsDismissed = false
    private var chainedSuggestions = emptyList<Suggestion>()
    private var typedInEditor = false
    private var clipboardManager: ClipboardManager? = null
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { syncClipboard() }

    override fun onCreate() {
        super.onCreate()
        clipboardManager = getSystemService(ClipboardManager::class.java)
        clipboardManager?.addPrimaryClipChangedListener(clipListener)
        syncClipboard()
        talk = Talk(this)
        talk.onChange = { refresh() }
        talk.onText = ::said
        talk.onFeel = { feel(it) }
        talk.onNoPermission = {
            startActivity(Intent(this, PermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }
    }

    override fun onDestroy() {
        clipboardManager?.removePrimaryClipChangedListener(clipListener)
        talk.leave()
        talk.hold(false)
        super.onDestroy()
    }

    // lifecycle

    override fun onCreateInputView(): View {
        val f = KeyboardFace(this, this)
        face = f
        // The keyboard stays where it is when the screen goes off; the microphone must not.
        f.onScreenOff = { talk.leave(); talk.hold(false) }
        // From Android 15 on the keyboard reaches behind the navigation bar.
        f.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 35) f.bottomInset = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).bottom
            insets
        }
        window.window?.let { w ->
            val palette = Palette.of(resources.configuration.isNight)
            @Suppress("DEPRECATION")
            w.navigationBarColor = palette.board
            if (Build.VERSION.SDK_INT >= 29) w.isNavigationBarContrastEnforced = false
            val light = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            if (Build.VERSION.SDK_INT >= 30) w.insetsController?.setSystemBarsAppearance(if (palette.dark) 0 else light, light)
            else @Suppress("DEPRECATION") f.setSystemUiVisibility(if (palette.dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)
        }
        refresh()
        return f
    }

    override fun onComputeInsets(out: Insets) {
        super.onComputeInsets(out)
        if (!isInputViewShown) return
        out.contentTopInsets += face?.headroom ?: 0
        out.visibleTopInsets = out.contentTopInsets
        out.touchableInsets = Insets.TOUCHABLE_INSETS_CONTENT
    }

    /** Never the full-screen editor that hides the app when the phone lies sideways. */
    override fun onEvaluateFullscreenMode() = false

    override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        info = attribute
        if (!restarting) editor++
        anchor = attribute.initialSelStart
        cursor = attribute.initialSelEnd
        val kind = attribute.inputType and InputType.TYPE_MASK_CLASS
        val variation = attribute.inputType and InputType.TYPE_MASK_VARIATION
        val password = if (kind == InputType.TYPE_CLASS_NUMBER) variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else kind == InputType.TYPE_CLASS_TEXT && variation in PASSWORDS
        secret = password || attribute.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
        // Addresses, passwords, and fields that only take key presses (terminals) begin with the English letters.
        val latin = password || kind == InputType.TYPE_NULL || kind == InputType.TYPE_CLASS_TEXT && variation in ADDRESSES
        typer.hangul = Store.hangul && !latin
        typer.learning = Store.fitKeys && !secret
        typer.capitals = false
        typer.fit = Store.touchFit
        typer.reset()
        typedInEditor = false
        suggestionsDismissed = false
        chainedSuggestions = emptyList()
        letters = Store.letters || password || kind in DIGITS
    }

    override fun onStartInputView(attribute: EditorInfo, restarting: Boolean) {
        super.onStartInputView(attribute, restarting)
        syncClipboard()
        talk.hold(Store.keepMic)
        val digits = attribute.inputType and InputType.TYPE_MASK_CLASS in DIGITS
        if (!restarting) {
            panel = KeyboardFace.Panel.KEYS
            suggestionsDismissed = false
            chainedSuggestions = emptyList()
            offsets = if (Store.fitKeys) Store.touchFit.offsets() else emptyMap()    // the keys only move between two appearances
        }
        if (!restarting || digits != lastDigits) {
            lastDigits = digits
            face?.open(if (digits) KeyLayout.Page.NUMPAD else KeyLayout.Page.LETTERS)
        }
        refresh()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        val before = if (typedInEditor && !secret) field.before else null
        talk.leave()
        typer.finish()
        if (!before.isNullOrBlank()) Store.learnBefore(before)
        typedInEditor = false
        typer.takeFit()?.let { Store.touchFit = it }
    }

    /** Not when the input view finishes: that one comes and goes with every field. */
    override fun onWindowHidden() {
        super.onWindowHidden()
        talk.hold(false)
    }

    override fun onUpdateSelection(oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int, composeStart: Int, composeEnd: Int) {
        super.onUpdateSelection(oldStart, oldEnd, newStart, newEnd, composeStart, composeEnd)
        anchor = newStart
        cursor = newEnd
        // The user put the cursor somewhere else: the open syllable stays behind as it is.
        if (typer.composing && composeEnd >= 0 && (newStart != composeEnd || newEnd != composeEnd)) typer.finish()
        if (!typer.composing) typer.updateCapitals()
        refresh()
    }

    private fun currentSuggestions(): List<Suggestion> {
        if (!letters || panel != KeyboardFace.Panel.KEYS || secret || suggestionsDismissed || talk.state.phase != Talk.Phase.IDLE) return emptyList()
        if (chainedSuggestions.isNotEmpty()) return chainedSuggestions
        val before = field.before ?: return emptyList()
        return Store.suggestionsFor(before)
    }

    private fun refresh() {
        face?.show(KeyboardFace.Look(talk.state, Store.lang, letters, typer.hangul, typer.shift, returnLabel(),
                                     shouldOfferSwitchingToNextInputMethod(), secret, offsets, panel, Store.clips, Store.memos, currentSuggestions()))
    }

    // talking

    override fun press() {
        typer.finish()
        // While the last recording is still being recognized, it keeps the field it was spoken into.
        if (!talk.press()) return
        talkedInto = editor
        talkedSecret = secret
        if (talk.state.phase == Talk.Phase.STARTING) feel(Talk.Feel.TICK)
    }

    override fun arm(cancel: Boolean) = talk.arm(cancel)

    override fun release(cancelled: Boolean) = talk.release(cancelled)

    private fun said(item: Dictation) {
        // Another field, or none, by now: only the history gets it.
        val here = isInputViewShown && editor == talkedInto
        if (here) {
            typer.finish()
            val last = field.before?.lastOrNull()
            field.insert(if (last != null && !last.isWhitespace()) " " + item.text else item.text)
            typer.updateCapitals()
        }
        Store.add(item, byKeyboard = here, secret = talkedSecret || here && secret)
        refresh()
    }

    private fun feel(f: Talk.Feel) {
        face?.performHapticFeedback(when {
            f == Talk.Feel.TICK -> HapticFeedbackConstants.KEYBOARD_TAP
            Build.VERSION.SDK_INT < 30 -> HapticFeedbackConstants.VIRTUAL_KEY
            f == Talk.Feel.START -> HapticFeedbackConstants.CONFIRM
            else -> HapticFeedbackConstants.REJECT
        })
    }

    // typing

    override fun key(key: Key, at: Pt?) {
        feel(Talk.Feel.TICK)
        getSystemService(AudioManager::class.java).playSoundEffect(when (key) {      // if the user has touch sounds on
            is Key.Delete -> AudioManager.FX_KEYPRESS_DELETE
            is Key.Enter -> AudioManager.FX_KEYPRESS_RETURN
            is Key.Space -> AudioManager.FX_KEYPRESS_SPACEBAR
            else -> AudioManager.FX_KEYPRESS_STANDARD
        })
        when (key) {
            is Key.Char -> {
                suggestionsDismissed = false
                chainedSuggestions = emptyList()
                typedInEditor = true
                if (key.c in 'a'..'z') typer.letter(key.c, at) else typer.symbol(key.c.toString())
            }
            is Key.Space -> {
                val before = if (!secret) field.before else null
                suggestionsDismissed = false
                chainedSuggestions = emptyList()
                typer.space()
                if (!before.isNullOrBlank()) Store.learnBefore(before)
                typedInEditor = false
            }
            is Key.Period -> {
                suggestionsDismissed = false
                chainedSuggestions = emptyList()
                typedInEditor = true
                typer.symbol(".")
            }
            is Key.Enter -> {
                val before = if (typedInEditor && !secret) field.before else null
                if (!before.isNullOrBlank()) Store.learnBefore(before)
                typedInEditor = false
                suggestionsDismissed = true
                chainedSuggestions = emptyList()
                enter()
            }
            is Key.Delete -> {
                suggestionsDismissed = false
                chainedSuggestions = emptyList()
                typer.backspace()
            }
            is Key.Shift -> typer.tapShift()
            is Key.Hangul -> { typer.switchLanguage(); Store.hangul = typer.hangul }
            is Key.Globe -> nextKeyboard()
            is Key.Page -> {}
        }
        refresh()
    }

    override fun lockShift() {
        feel(Talk.Feel.TICK)
        typer.lockShift()
        refresh()
    }

    override fun deleteRepeat(word: Boolean) {
        feel(Talk.Feel.TICK)
        getSystemService(AudioManager::class.java).playSoundEffect(AudioManager.FX_KEYPRESS_DELETE)
        suggestionsDismissed = false
        chainedSuggestions = emptyList()
        if (word) typer.backspaceWord() else typer.backspaceChar()
        refresh()
    }

    private val action get() = if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) EditorInfo.IME_ACTION_NONE
                               else info.imeOptions and EditorInfo.IME_MASK_ACTION

    private fun enter() {
        when {
            action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED -> {
                typer.done()
                currentInputConnection?.performEditorAction(action)
            }
            info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0 -> typer.symbol("\n")
            else -> { typer.done(); sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER) }
        }
    }

    private fun returnLabel() = when (action) {
        EditorInfo.IME_ACTION_GO -> "이동"
        EditorInfo.IME_ACTION_SEARCH -> "검색"
        EditorInfo.IME_ACTION_SEND -> "보내기"
        EditorInfo.IME_ACTION_NEXT -> "다음"
        EditorInfo.IME_ACTION_DONE -> "완료"
        EditorInfo.IME_ACTION_PREVIOUS -> "이전"
        else -> null
    }

    override fun moveCursor(steps: Int) {
        typer.finish()
        val c = currentInputConnection ?: return
        // Not with arrow keys: at the end of the text those walk on into the next field.
        val text = (if (steps < 0) c.getTextBeforeCursor(-2 * steps, 0) else c.getTextAfterCursor(2 * steps, 0))?.toString().orEmpty()
        val points = text.codePointCount(0, text.length)
        val to = if (steps < 0) text.offsetByCodePoints(text.length, -minOf(-steps, points)) - text.length
                 else text.offsetByCodePoints(0, minOf(steps, points))
        if (to == 0 || cursor < 0) return
        cursor += to
        anchor = cursor
        c.setSelection(cursor, cursor)
        face?.performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE)
    }

    // the other keys

    override fun nextLanguage() {
        Store.lang = Store.lang.next
        feel(Talk.Feel.TICK)
        refresh()
    }

    override fun showLetters(on: Boolean) {
        letters = on
        Store.letters = on
        if (!on) panel = KeyboardFace.Panel.KEYS
        feel(Talk.Feel.TICK)
        refresh()
    }

    // clipboard & saved memos

    private fun syncClipboard() {
        val clip = runCatching { clipboardManager?.primaryClip }.getOrNull() ?: return
        val text = ClipboardHistory.extractText(clip, this) ?: return
        val sig = ClipboardHistory.signature(clip, text)
        if (Store.recordClip(text, sig)) refresh()
    }

    override fun togglePanel(panel: KeyboardFace.Panel) {
        if (panel == KeyboardFace.Panel.CLIPBOARD) syncClipboard()
        chainedSuggestions = emptyList()
        this.panel = if (this.panel == panel) KeyboardFace.Panel.KEYS else panel
        feel(Talk.Feel.TICK)
        refresh()
    }

    override fun pasteText(text: String) {
        feel(Talk.Feel.TICK)
        getSystemService(AudioManager::class.java).playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD)
        typer.finish()
        field.insert(text)
        typer.updateCapitals()
        refresh()
    }

    override fun saveClipAsMemo(item: ClipItem) {
        feel(Talk.Feel.TICK)
        Store.addMemo(item.text)
        refresh()
    }

    override fun deleteClip(item: ClipItem) {
        feel(Talk.Feel.TICK)
        Store.deleteClip(item.id)
        refresh()
    }

    override fun clearClips() {
        feel(Talk.Feel.TICK)
        Store.clearClips()
        refresh()
    }

    override fun openMemoManager() {
        feel(Talk.Feel.TICK)
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_PAGE, MainActivity.PAGE_MEMOS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
    }

    override fun acceptSuggestion(s: Suggestion) {
        feel(Talk.Feel.TICK)
        getSystemService(AudioManager::class.java).playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD)
        val before = field.before.orEmpty()
        val cut = s.replaceLength.coerceAtMost(before.length)
        val remaining = if (cut > 0) before.dropLast(cut) else before
        val prevWord = WordMemory.previousWord(remaining)
        val addSpace = s.prependSpace && remaining.isNotEmpty() && !remaining.last().isWhitespace()
        val insertion = if (addSpace) " " + s.text else s.text
        typer.finish()
        currentInputConnection?.let { c ->
            c.beginBatchEdit()
            if (cut > 0) c.deleteSurroundingText(cut, 0)
            c.commitText(insertion, 1)
            c.endBatchEdit()
        }
        if (!secret) Store.learnAccepted(prevWord, s.text)
        typedInEditor = false
        val chained = Store.nextSuggestionsAfter(s.text)
        chainedSuggestions = chained
        suggestionsDismissed = chained.isEmpty()
        typer.updateCapitals()
        refresh()
    }

    override fun forgetSuggestion(s: Suggestion) {
        if (s.fromMemo) return
        feel(Talk.Feel.TICK)
        Store.forgetWord(s.text)
        if (chainedSuggestions.isNotEmpty()) chainedSuggestions = chainedSuggestions.filterNot { it.text == s.text }
        refresh()
    }

    override fun dismissSuggestions() {
        feel(Talk.Feel.TICK)
        chainedSuggestions = emptyList()
        suggestionsDismissed = true
        refresh()
    }

    override fun nextKeyboard() {
        feel(Talk.Feel.TICK)
        if (!switchToNextInputMethod(false)) chooseKeyboard()
    }

    override fun chooseKeyboard() = getSystemService(InputMethodManager::class.java).showInputMethodPicker()

    /** The text field in the app being typed into. */
    private inner class Field : TypingTarget {
        override val before get() = currentInputConnection?.getTextBeforeCursor(64, 0)?.toString()
        override val hasSelection get() = info.inputType == InputType.TYPE_NULL || anchor != cursor
        override fun insert(text: String) { currentInputConnection?.commitText(text, 1) }
        override fun compose(done: String, open: String) {
            val c = currentInputConnection ?: return
            c.beginBatchEdit()
            if (done.isNotEmpty()) c.commitText(done, 1)
            c.setComposingText(open, 1)
            if (open.isEmpty()) c.finishComposingText()
            c.endBatchEdit()
        }
        override fun finishComposing() { currentInputConnection?.finishComposingText() }
        override fun replaceLastComposing(open: String) {
            val c = currentInputConnection ?: return
            c.beginBatchEdit()
            c.deleteSurroundingText(1, 0)
            c.setComposingText(open, 1)
            c.endBatchEdit()
        }
        /** Not with a key press where it can be helped: that takes another way to the app, and may arrive after the next letter. */
        override fun deleteBackward() {
            val text = if (hasSelection) null else before
            if (text.isNullOrEmpty()) { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL); return }
            val whole = BreakIterator.getCharacterInstance().apply { setText(text); last() }     // an emoji can be many characters
            currentInputConnection?.deleteSurroundingText(text.length - whole.previous(), 0)
        }
        override fun deleteWord() {
            val text = if (hasSelection) null else before
            if (text.isNullOrEmpty()) { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL); return }
            val count = Typer.wordDeleteCount(text)
            if (count <= 0) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            else currentInputConnection?.deleteSurroundingText(count, 0)
        }
        override fun replaceLast(text: String) {
            val c = currentInputConnection ?: return
            c.beginBatchEdit()
            c.deleteSurroundingText(1, 0)
            c.commitText(text, 1)
            c.endBatchEdit()
        }
    }

    private companion object {
        val PASSWORDS = setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
        val ADDRESSES = setOf(InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)
        val DIGITS = setOf(InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME)
    }
}
