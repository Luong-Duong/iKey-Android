package com.ikey.keyboard

import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.Button
import android.widget.PopupWindow
import android.widget.TextView
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.math.abs

class IosKeyboardService : InputMethodService() {

    private enum class ShiftState {
        OFF,
        SHIFT_ONCE,
        CAPS_LOCK
    }

    private enum class KeyboardPage {
        LETTERS,
        NUMBERS,
        SYMBOLS
    }

    companion object {
        private const val DOUBLE_TAP_SHIFT_THRESHOLD_MS = 350L
        private const val DOUBLE_TAP_SPACE_THRESHOLD_MS = 400L
        private const val BACKSPACE_INITIAL_DELAY_MS = 400L
        private const val BACKSPACE_REPEAT_INTERVAL_MS = 50L
        private const val SPACE_TRACKPAD_HOLD_MS = 300L
        private const val TRACKPAD_STEP_DP = 14f
    }

    private var shiftState: ShiftState = ShiftState.OFF
    private var currentPage: KeyboardPage = KeyboardPage.LETTERS
    private var isVietnameseMode: Boolean = true
    private var isHapticEnabled: Boolean = true
    private var isSoundEnabled: Boolean = true

    private var lastShiftClickTime: Long = 0L
    private var lastSpaceClickTime: Long = 0L
    private var currentNightMode: Int = Configuration.UI_MODE_NIGHT_UNDEFINED

    private val letterButtons = mutableListOf<Pair<Button, String>>()
    private var shiftButton: Button? = null
    private var modeSwitchButton: Button? = null
    private var langSwitchButton: Button? = null
    private var spaceButton: Button? = null
    private var layoutLetters: View? = null
    private var layoutNumbers: View? = null
    private var layoutSymbols: View? = null

    private var keyPopupWindow: PopupWindow? = null
    private var popupTextView: TextView? = null
    private var popupWidthPx: Int = 0
    private var popupHeightPx: Int = 0
    private var popupOffsetYPx: Int = 0

    private var soundPlayer: KeySoundPlayer? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    // Continuous Backspace state
    private var activeBackspaceView: View? = null
    private val backspaceRepeatRunnable = object : Runnable {
        override fun run() {
            performBackspaceDelete(activeBackspaceView)
            mainHandler.postDelayed(this, BACKSPACE_REPEAT_INTERVAL_MS)
        }
    }

    // Spacebar Trackpad state
    private var isTrackpadMode: Boolean = false
    private var lastSpaceX: Float = 0f
    private var trackpadAnchorX: Float = 0f
    private var trackpadStepPx: Int = 0
    private val spaceTrackpadRunnable = Runnable {
        isTrackpadMode = true
        trackpadAnchorX = lastSpaceX
        triggerHaptic(spaceButton)
        spaceButton?.text = "◀   ▶"
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        reloadPreferences()
    }

    override fun onCreate() {
        super.onCreate()
        reloadPreferences()
        KeyboardPrefs.getPrefs(this).registerOnSharedPreferenceChangeListener(prefsListener)
        soundPlayer = KeySoundPlayer(this)
    }

    override fun onCreateInputView(): View {
        dismissKeyPopup()
        stopBackspaceRepeat()
        cancelSpaceTrackpad()

        currentNightMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        trackpadStepPx = dpToPx(TRACKPAD_STEP_DP).coerceAtLeast(1)

        val keyboardView = layoutInflater.inflate(R.layout.keyboard_view, null)
        setupKeyPopup()

        layoutLetters = keyboardView.findViewById(R.id.layout_letters)
        layoutNumbers = keyboardView.findViewById(R.id.layout_numbers)
        layoutSymbols = keyboardView.findViewById(R.id.layout_symbols)
        modeSwitchButton = keyboardView.findViewById(R.id.key_mode_switch)
        langSwitchButton = keyboardView.findViewById(R.id.key_lang_switch)
        spaceButton = keyboardView.findViewById(R.id.key_space)

        letterButtons.clear()
        val letterKeyMap = listOf(
            R.id.key_q to "q", R.id.key_w to "w", R.id.key_e to "e", R.id.key_r to "r",
            R.id.key_t to "t", R.id.key_y to "y", R.id.key_u to "u", R.id.key_i to "i",
            R.id.key_o to "o", R.id.key_p to "p",
            R.id.key_a to "a", R.id.key_s to "s", R.id.key_d to "d", R.id.key_f to "f",
            R.id.key_g to "g", R.id.key_h to "h", R.id.key_j to "j", R.id.key_k to "k",
            R.id.key_l to "l",
            R.id.key_z to "z", R.id.key_x to "x", R.id.key_c to "c", R.id.key_v to "v",
            R.id.key_b to "b", R.id.key_n to "n", R.id.key_m to "m"
        )

        for ((buttonId, baseChar) in letterKeyMap) {
            val button = keyboardView.findViewById<Button>(buttonId)
            letterButtons.add(button to baseChar)
            attachPopupKey(
                button = button,
                labelProvider = {
                    if (shiftState == ShiftState.OFF) baseChar else baseChar.uppercase(Locale.US)
                },
                onCommit = {
                    onLetterClicked(baseChar)
                }
            )
        }

        val numberKeyMap = listOf(
            R.id.key_num_1 to "1", R.id.key_num_2 to "2", R.id.key_num_3 to "3",
            R.id.key_num_4 to "4", R.id.key_num_5 to "5", R.id.key_num_6 to "6",
            R.id.key_num_7 to "7", R.id.key_num_8 to "8", R.id.key_num_9 to "9",
            R.id.key_num_0 to "0",
            R.id.key_num_dash to "-", R.id.key_num_slash to "/", R.id.key_num_colon to ":",
            R.id.key_num_semicolon to ";", R.id.key_num_lparen to "(", R.id.key_num_rparen to ")",
            R.id.key_num_dollar to "$", R.id.key_num_amp to "&", R.id.key_num_at to "@",
            R.id.key_num_quote to "\"",
            R.id.key_num_dot to ".", R.id.key_num_comma to ",", R.id.key_num_question to "?",
            R.id.key_num_excl to "!", R.id.key_num_apostrophe to "'"
        )

        for ((buttonId, symbol) in numberKeyMap) {
            val button = keyboardView.findViewById<Button>(buttonId)
            attachPopupKey(
                button = button,
                labelProvider = { symbol },
                onCommit = { onSymbolClicked(symbol) }
            )
        }

        val symbolKeyMap = listOf(
            R.id.key_sym_lbracket to "[", R.id.key_sym_rbracket to "]", R.id.key_sym_lbrace to "{",
            R.id.key_sym_rbrace to "}", R.id.key_sym_hash to "#", R.id.key_sym_percent to "%",
            R.id.key_sym_caret to "^", R.id.key_sym_asterisk to "*", R.id.key_sym_plus to "+",
            R.id.key_sym_equals to "=",
            R.id.key_sym_underscore to "_", R.id.key_sym_backslash to "\\", R.id.key_sym_pipe to "|",
            R.id.key_sym_tilde to "~", R.id.key_sym_lt to "<", R.id.key_sym_gt to ">",
            R.id.key_sym_euro to "€", R.id.key_sym_pound to "£", R.id.key_sym_yen to "¥",
            R.id.key_sym_bullet to "•",
            R.id.key_sym_dot to ".", R.id.key_sym_comma to ",", R.id.key_sym_question to "?",
            R.id.key_sym_excl to "!", R.id.key_sym_apostrophe to "'"
        )

        for ((buttonId, symbol) in symbolKeyMap) {
            val button = keyboardView.findViewById<Button>(buttonId)
            attachPopupKey(
                button = button,
                labelProvider = { symbol },
                onCommit = { onSymbolClicked(symbol) }
            )
        }

        shiftButton = keyboardView.findViewById<Button>(R.id.key_shift).apply {
            setOnClickListener {
                triggerKeyFeedback(this, KeySoundPlayer.SoundType.STANDARD)
                onShiftClicked()
            }
        }

        attachBackspaceKey(keyboardView.findViewById(R.id.key_backspace_letters))
        attachBackspaceKey(keyboardView.findViewById(R.id.key_backspace_numbers))
        attachBackspaceKey(keyboardView.findViewById(R.id.key_backspace_symbols))

        keyboardView.findViewById<Button>(R.id.key_to_symbols).setOnClickListener {
            triggerKeyFeedback(it, KeySoundPlayer.SoundType.STANDARD)
            lastSpaceClickTime = 0L
            switchPage(KeyboardPage.SYMBOLS)
        }
        keyboardView.findViewById<Button>(R.id.key_to_numbers).setOnClickListener {
            triggerKeyFeedback(it, KeySoundPlayer.SoundType.STANDARD)
            lastSpaceClickTime = 0L
            switchPage(KeyboardPage.NUMBERS)
        }

        modeSwitchButton?.setOnClickListener {
            triggerKeyFeedback(it, KeySoundPlayer.SoundType.STANDARD)
            lastSpaceClickTime = 0L
            if (currentPage == KeyboardPage.LETTERS) {
                switchPage(KeyboardPage.NUMBERS)
            } else {
                switchPage(KeyboardPage.LETTERS)
            }
        }

        langSwitchButton?.setOnClickListener {
            triggerKeyFeedback(it, KeySoundPlayer.SoundType.STANDARD)
            lastSpaceClickTime = 0L
            isVietnameseMode = !isVietnameseMode
            updateLanguageUi()
        }

        spaceButton?.let { attachSpaceTrackpadKey(it) }

        keyboardView.findViewById<Button>(R.id.key_enter).setOnClickListener {
            triggerKeyFeedback(it, KeySoundPlayer.SoundType.SPACE)
            onEnterClicked()
        }

        switchPage(currentPage)
        updateLanguageUi()
        updateKeyLabels()
        return keyboardView
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        reloadPreferences()
        lastSpaceClickTime = 0L
        if (!restarting) {
            switchPage(KeyboardPage.LETTERS)
            if (shiftState != ShiftState.CAPS_LOCK) {
                shiftState = ShiftState.OFF
            }
        }
        applyAutoCapitalization()
        updateKeyLabels()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        dismissKeyPopup()
        stopBackspaceRepeat()
        cancelSpaceTrackpad()
        super.onFinishInputView(finishingInput)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val newNightMode = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (newNightMode != currentNightMode) {
            currentNightMode = newNightMode
            setInputView(onCreateInputView())
        }
    }

    override fun onDestroy() {
        dismissKeyPopup()
        stopBackspaceRepeat()
        cancelSpaceTrackpad()
        KeyboardPrefs.getPrefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        soundPlayer?.release()
        soundPlayer = null
        super.onDestroy()
    }

    private fun reloadPreferences() {
        isHapticEnabled = KeyboardPrefs.isHapticEnabled(this)
        isSoundEnabled = KeyboardPrefs.isSoundEnabled(this)
    }

    private fun triggerHaptic(view: View?) {
        if (!isHapticEnabled) return
        view?.performHapticFeedback(
            HapticFeedbackConstants.KEYBOARD_TAP,
            HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
        )
    }

    private fun playKeySound(type: KeySoundPlayer.SoundType) {
        if (!isSoundEnabled) return
        soundPlayer?.play(type)
    }

    private fun triggerKeyFeedback(view: View?, soundType: KeySoundPlayer.SoundType) {
        triggerHaptic(view)
        playKeySound(soundType)
    }

    private fun setupKeyPopup() {
        val popupView = layoutInflater.inflate(R.layout.key_popup, null)
        popupTextView = popupView.findViewById(R.id.tvPopupChar)
        popupWidthPx = dpToPx(54f)
        popupHeightPx = dpToPx(60f)
        popupOffsetYPx = dpToPx(6f)

        keyPopupWindow = PopupWindow(popupView, popupWidthPx, popupHeightPx, false).apply {
            isTouchable = false
            isClippingEnabled = false
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachPopupKey(
        button: Button,
        labelProvider: () -> String,
        onCommit: () -> Unit
    ) {
        button.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    triggerKeyFeedback(view, KeySoundPlayer.SoundType.STANDARD)
                    showKeyPopup(view, labelProvider())
                    true
                }
                MotionEvent.ACTION_UP -> {
                    view.isPressed = false
                    dismissKeyPopup()
                    onCommit()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    dismissKeyPopup()
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachBackspaceKey(button: Button) {
        button.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    activeBackspaceView = view
                    performBackspaceDelete(view)
                    mainHandler.removeCallbacks(backspaceRepeatRunnable)
                    mainHandler.postDelayed(backspaceRepeatRunnable, BACKSPACE_INITIAL_DELAY_MS)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    stopBackspaceRepeat()
                    true
                }
                else -> false
            }
        }
    }

    private fun stopBackspaceRepeat() {
        mainHandler.removeCallbacks(backspaceRepeatRunnable)
        activeBackspaceView = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachSpaceTrackpadKey(button: Button) {
        button.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    isTrackpadMode = false
                    lastSpaceX = event.x
                    mainHandler.removeCallbacks(spaceTrackpadRunnable)
                    mainHandler.postDelayed(spaceTrackpadRunnable, SPACE_TRACKPAD_HOLD_MS)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lastSpaceX = event.x
                    if (isTrackpadMode) {
                        val deltaX = event.x - trackpadAnchorX
                        val steps = (deltaX / trackpadStepPx).toInt()
                        if (steps != 0) {
                            val keyCode = if (steps > 0) {
                                KeyEvent.KEYCODE_DPAD_RIGHT
                            } else {
                                KeyEvent.KEYCODE_DPAD_LEFT
                            }
                            repeat(abs(steps)) {
                                sendCursorKeyEvent(keyCode)
                            }
                            trackpadAnchorX += steps * trackpadStepPx
                            triggerHaptic(view)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    view.isPressed = false
                    mainHandler.removeCallbacks(spaceTrackpadRunnable)
                    if (isTrackpadMode) {
                        isTrackpadMode = false
                        updateLanguageUi()
                    } else {
                        triggerKeyFeedback(view, KeySoundPlayer.SoundType.SPACE)
                        onSpaceClicked()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    cancelSpaceTrackpad()
                    true
                }
                else -> false
            }
        }
    }

    private fun cancelSpaceTrackpad() {
        mainHandler.removeCallbacks(spaceTrackpadRunnable)
        if (isTrackpadMode) {
            isTrackpadMode = false
            updateLanguageUi()
        }
    }

    private fun sendCursorKeyEvent(keyCode: Int) {
        val ic = currentInputConnection ?: return
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private fun showKeyPopup(anchorView: View, text: String) {
        val popup = keyPopupWindow ?: return
        popupTextView?.text = text

        val location = IntArray(2)
        anchorView.getLocationInWindow(location)
        val x = location[0] + (anchorView.width - popupWidthPx) / 2
        val y = location[1] - popupHeightPx - popupOffsetYPx

        if (popup.isShowing) {
            popup.update(x, y, popupWidthPx, popupHeightPx)
        } else if (anchorView.windowToken != null) {
            popup.showAtLocation(anchorView, Gravity.NO_GRAVITY, x, y)
        }
    }

    private fun dismissKeyPopup() {
        keyPopupWindow?.let { popup ->
            if (popup.isShowing) {
                popup.dismiss()
            }
        }
    }

    private fun switchPage(page: KeyboardPage) {
        currentPage = page
        layoutLetters?.visibility = if (page == KeyboardPage.LETTERS) View.VISIBLE else View.GONE
        layoutNumbers?.visibility = if (page == KeyboardPage.NUMBERS) View.VISIBLE else View.GONE
        layoutSymbols?.visibility = if (page == KeyboardPage.SYMBOLS) View.VISIBLE else View.GONE
        modeSwitchButton?.text = if (page == KeyboardPage.LETTERS) "123" else "ABC"
    }

    private fun updateLanguageUi() {
        langSwitchButton?.text = if (isVietnameseMode) "🌐 VI" else "🌐 EN"
        if (!isTrackpadMode) {
            spaceButton?.text = if (isVietnameseMode) "dấu cách" else "space"
        }
    }

    private fun onLetterClicked(baseChar: String) {
        lastSpaceClickTime = 0L
        val outputChar = if (shiftState == ShiftState.OFF) {
            baseChar[0]
        } else {
            baseChar[0].uppercaseChar()
        }

        val ic = currentInputConnection
        if (ic != null) {
            val hasSelection = !ic.getSelectedText(0).isNullOrEmpty()
            if (isVietnameseMode && !hasSelection) {
                val currentWord = extractCurrentWord(ic)
                val transformed = TelexEngine.process(currentWord, outputChar)
                if (transformed != currentWord + outputChar) {
                    ic.beginBatchEdit()
                    if (currentWord.isNotEmpty()) {
                        ic.deleteSurroundingText(currentWord.length, 0)
                    }
                    ic.commitText(transformed, 1)
                    ic.endBatchEdit()
                } else {
                    ic.commitText(outputChar.toString(), 1)
                }
            } else {
                ic.commitText(outputChar.toString(), 1)
            }
        }

        if (shiftState == ShiftState.SHIFT_ONCE) {
            shiftState = ShiftState.OFF
            updateKeyLabels()
        }
    }

    private fun extractCurrentWord(ic: InputConnection): String {
        val textBefore = ic.getTextBeforeCursor(50, 0)?.toString().orEmpty()
        if (textBefore.isEmpty()) return ""
        var start = textBefore.length
        while (start > 0 && textBefore[start - 1].isLetter()) {
            start--
        }
        return textBefore.substring(start)
    }

    private fun onSymbolClicked(symbol: String) {
        lastSpaceClickTime = 0L
        currentInputConnection?.commitText(symbol, 1)
    }

    private fun onShiftClicked() {
        lastSpaceClickTime = 0L
        val now = SystemClock.uptimeMillis()
        shiftState = when (shiftState) {
            ShiftState.OFF -> ShiftState.SHIFT_ONCE
            ShiftState.SHIFT_ONCE -> {
                if (now - lastShiftClickTime <= DOUBLE_TAP_SHIFT_THRESHOLD_MS) {
                    ShiftState.CAPS_LOCK
                } else {
                    ShiftState.OFF
                }
            }
            ShiftState.CAPS_LOCK -> ShiftState.OFF
        }
        lastShiftClickTime = now
        updateKeyLabels()
    }

    private fun performBackspaceDelete(view: View?) {
        lastSpaceClickTime = 0L
        val ic = currentInputConnection ?: return
        triggerKeyFeedback(view, KeySoundPlayer.SoundType.DELETE)

        val selectedText = ic.getSelectedText(0)
        if (!selectedText.isNullOrEmpty()) {
            ic.commitText("", 1)
        } else {
            ic.deleteSurroundingText(1, 0)
        }
        applyAutoCapitalization()
        updateKeyLabels()
    }

    private fun onSpaceClicked() {
        val ic = currentInputConnection ?: return
        val now = SystemClock.uptimeMillis()

        if (now - lastSpaceClickTime <= DOUBLE_TAP_SPACE_THRESHOLD_MS) {
            val before = ic.getTextBeforeCursor(2, 0)?.toString().orEmpty()
            if (before.length == 2 && before[1] == ' ' && before[0].isLetterOrDigit()) {
                ic.deleteSurroundingText(1, 0)
                ic.commitText(". ", 1)
                lastSpaceClickTime = 0L
                applyAutoCapitalization()
                updateKeyLabels()
                return
            }
        }

        ic.commitText(" ", 1)
        lastSpaceClickTime = now
        applyAutoCapitalization()
        updateKeyLabels()
    }

    private fun onEnterClicked() {
        lastSpaceClickTime = 0L
        val ic = currentInputConnection ?: return
        val editorInfo = currentInputEditorInfo
        val imeAction = editorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION)
            ?: EditorInfo.IME_ACTION_NONE
        val isMultiLine =
            ((editorInfo?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0

        if (!isMultiLine &&
            imeAction != EditorInfo.IME_ACTION_NONE &&
            imeAction != EditorInfo.IME_ACTION_UNSPECIFIED
        ) {
            ic.performEditorAction(imeAction)
        } else {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
            applyAutoCapitalization()
            updateKeyLabels()
        }
    }

    private fun applyAutoCapitalization() {
        if (shiftState == ShiftState.CAPS_LOCK) return
        if (!supportsAutoCapitalization()) return

        val textBefore = currentInputConnection?.getTextBeforeCursor(100, 0)?.toString().orEmpty()
        val shouldCap = textBefore.isEmpty() ||
            textBefore.endsWith(". ") ||
            textBefore.endsWith("! ") ||
            textBefore.endsWith("? ") ||
            textBefore.endsWith("\n")

        if (shouldCap) {
            shiftState = ShiftState.SHIFT_ONCE
        }
    }

    private fun supportsAutoCapitalization(): Boolean {
        val inputType = currentInputEditorInfo?.inputType ?: return true
        if (inputType == InputType.TYPE_NULL) return false
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        if (inputClass != InputType.TYPE_CLASS_TEXT) return false

        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return variation != InputType.TYPE_TEXT_VARIATION_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS &&
            variation != InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS &&
            variation != InputType.TYPE_TEXT_VARIATION_URI
    }

    private fun updateKeyLabels() {
        val isUpper = shiftState != ShiftState.OFF
        for ((button, baseChar) in letterButtons) {
            button.text = if (isUpper) baseChar.uppercase(Locale.US) else baseChar
        }

        shiftButton?.let { btn ->
            when (shiftState) {
                ShiftState.OFF -> {
                    btn.text = "⇧"
                    btn.setBackgroundResource(R.drawable.bg_key_special)
                    btn.setTextColor(ContextCompat.getColor(this, R.color.key_special_text))
                }
                ShiftState.SHIFT_ONCE -> {
                    btn.text = "⬆"
                    btn.setBackgroundResource(R.drawable.bg_key_shift_active)
                    btn.setTextColor(ContextCompat.getColor(this, R.color.key_shift_active_text))
                }
                ShiftState.CAPS_LOCK -> {
                    btn.text = "⇪"
                    btn.setBackgroundResource(R.drawable.bg_key_shift_active)
                    btn.setTextColor(ContextCompat.getColor(this, R.color.key_shift_active_text))
                }
            }
        }
    }

    private fun dpToPx(dp: Float): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp,
            resources.displayMetrics
        ).toInt()
    }
}
