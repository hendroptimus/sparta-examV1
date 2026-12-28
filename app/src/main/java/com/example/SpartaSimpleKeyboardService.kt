package com.example

import android.annotation.SuppressLint
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.util.Locale

/**
 * Keyboard ujian bawaan (Sparta Simple Keyboard).
 * Sengaja tidak menyediakan:
 * - menu pengaturan (settings)
 * - menu clipboard / papan klip (salin/tempel)
 * - sugesti kata / autofill / emoji / GIF / dikte suara
 * - tombol pindah keyboard (globe)
 */
class SpartaSimpleKeyboardService : InputMethodService() {

    private enum class KeyboardPage {
        LETTERS,
        SYMBOLS_1,
        SYMBOLS_2
    }

    private enum class ShiftState {
        OFF,
        ONCE,
        CAPS_LOCK
    }

    private var rowsContainer: LinearLayout? = null
    private var currentPage: KeyboardPage = KeyboardPage.LETTERS
    private var shiftState: ShiftState = ShiftState.OFF
    private var lastShiftTapMs: Long = 0L
    private var currentImeAction: Int = EditorInfo.IME_ACTION_NONE
    private var isMultiLineField: Boolean = false

    private val repeatHandler = Handler(Looper.getMainLooper())
    private var backspaceRepeatRunnable: Runnable? = null

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return true
    }

    override fun onCreateInputView(): View {
        val root = layoutInflater.inflate(R.layout.view_sparta_keyboard, null)
        rowsContainer = root.findViewById(R.id.keyboardRowsContainer)

        val baseBottomPad = dpToPx(8)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            view.setPadding(
                view.paddingLeft,
                view.paddingTop,
                view.paddingRight,
                baseBottomPad + navBottom
            )
            insets
        }

        rebuildKeyboard()
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        stopBackspaceRepeat()
        currentImeAction = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val inputType = info?.inputType ?: InputType.TYPE_CLASS_TEXT
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        isMultiLineField = (inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0

        currentPage = when (inputClass) {
            InputType.TYPE_CLASS_NUMBER,
            InputType.TYPE_CLASS_PHONE,
            InputType.TYPE_CLASS_DATETIME -> KeyboardPage.SYMBOLS_1
            else -> KeyboardPage.LETTERS
        }
        shiftState = ShiftState.OFF
        rebuildKeyboard()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        stopBackspaceRepeat()
        super.onFinishInputView(finishingInput)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // Blokir pintasan tempel / clipboard bila terhubung keyboard fisik
        if (event != null && event.isCtrlPressed &&
            (keyCode == KeyEvent.KEYCODE_V || keyCode == KeyEvent.KEYCODE_C || keyCode == KeyEvent.KEYCODE_X)
        ) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun rebuildKeyboard() {
        val container = rowsContainer ?: return
        container.removeAllViews()

        when (currentPage) {
            KeyboardPage.LETTERS -> {
                container.addView(buildCharRow(LETTER_ROW_1, sidePaddingDp = 0))
                container.addView(buildCharRow(LETTER_ROW_2, sidePaddingDp = 16))
                container.addView(buildLetterRow3())
                container.addView(buildBottomRow(modeLabel = "?123", targetMode = KeyboardPage.SYMBOLS_1))
            }
            KeyboardPage.SYMBOLS_1 -> {
                container.addView(buildCharRow(SYMBOL_ROW_1, sidePaddingDp = 0))
                container.addView(buildCharRow(SYMBOL_ROW_2, sidePaddingDp = 10))
                container.addView(buildSymbolRow3(SYMBOL_ROW_3, modeLabel = "=\\<", targetMode = KeyboardPage.SYMBOLS_2))
                container.addView(buildBottomRow(modeLabel = "ABC", targetMode = KeyboardPage.LETTERS))
            }
            KeyboardPage.SYMBOLS_2 -> {
                container.addView(buildCharRow(EXT_SYMBOL_ROW_1, sidePaddingDp = 0))
                container.addView(buildCharRow(EXT_SYMBOL_ROW_2, sidePaddingDp = 10))
                container.addView(buildSymbolRow3(EXT_SYMBOL_ROW_3, modeLabel = "?123", targetMode = KeyboardPage.SYMBOLS_1))
                container.addView(buildBottomRow(modeLabel = "ABC", targetMode = KeyboardPage.LETTERS))
            }
        }
    }

    private fun createRowLayout(sidePaddingDp: Int): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dpToPx(5)
            }
            val sidePx = dpToPx(sidePaddingDp)
            setPadding(sidePx, 0, sidePx, 0)
        }
    }

    private fun buildCharRow(chars: List<String>, sidePaddingDp: Int): LinearLayout {
        val row = createRowLayout(sidePaddingDp)
        for (rawChar in chars) {
            val display = formatCharForShift(rawChar)
            val key = createKeyView(
                label = display,
                weight = 1f,
                bgRes = R.drawable.bg_key_light,
                textColorRes = R.color.sparta_text_primary,
                textSizeSp = 19f
            ) {
                commitCharacter(display)
            }
            row.addView(key)
        }
        return row
    }

    private fun buildLetterRow3(): LinearLayout {
        val row = createRowLayout(0)

        val shiftLabel = when (shiftState) {
            ShiftState.OFF -> "⇧"
            ShiftState.ONCE -> "⬆"
            ShiftState.CAPS_LOCK -> "⇪"
        }
        val shiftBg = if (shiftState == ShiftState.OFF) {
            R.drawable.bg_key_special
        } else {
            R.drawable.bg_key_primary
        }
        val shiftTextColor = if (shiftState == ShiftState.OFF) {
            R.color.sparta_text_primary
        } else {
            R.color.white
        }
        row.addView(
            createKeyView(
                label = shiftLabel,
                weight = 1.45f,
                bgRes = shiftBg,
                textColorRes = shiftTextColor,
                textSizeSp = 19f,
                contentDesc = getString(R.string.sparta_keyboard_shift_desc)
            ) {
                handleShiftTap()
            }
        )

        for (rawChar in LETTER_ROW_3) {
            val display = formatCharForShift(rawChar)
            row.addView(
                createKeyView(
                    label = display,
                    weight = 1f,
                    bgRes = R.drawable.bg_key_light,
                    textColorRes = R.color.sparta_text_primary,
                    textSizeSp = 19f
                ) {
                    commitCharacter(display)
                }
            )
        }

        row.addView(createBackspaceKey(weight = 1.45f))
        return row
    }

    private fun buildSymbolRow3(
        chars: List<String>,
        modeLabel: String,
        targetMode: KeyboardPage
    ): LinearLayout {
        val row = createRowLayout(0)

        row.addView(
            createKeyView(
                label = modeLabel,
                weight = 1.45f,
                bgRes = R.drawable.bg_key_special,
                textColorRes = R.color.sparta_text_primary,
                textSizeSp = 14f,
                isBold = true
            ) {
                currentPage = targetMode
                rebuildKeyboard()
            }
        )

        for (symbol in chars) {
            row.addView(
                createKeyView(
                    label = symbol,
                    weight = 1f,
                    bgRes = R.drawable.bg_key_light,
                    textColorRes = R.color.sparta_text_primary,
                    textSizeSp = 19f
                ) {
                    commitCharacter(symbol)
                }
            )
        }

        row.addView(createBackspaceKey(weight = 1.45f))
        return row
    }

    private fun buildBottomRow(modeLabel: String, targetMode: KeyboardPage): LinearLayout {
        val row = createRowLayout(0)

        row.addView(
            createKeyView(
                label = modeLabel,
                weight = 1.5f,
                bgRes = R.drawable.bg_key_special,
                textColorRes = R.color.sparta_text_primary,
                textSizeSp = 14f,
                isBold = true
            ) {
                currentPage = targetMode
                rebuildKeyboard()
            }
        )

        row.addView(
            createKeyView(
                label = ",",
                weight = 0.9f,
                bgRes = R.drawable.bg_key_special,
                textColorRes = R.color.sparta_text_primary,
                textSizeSp = 20f
            ) {
                commitCharacter(",")
            }
        )

        row.addView(
            createKeyView(
                label = getString(R.string.sparta_keyboard_space),
                weight = 4.2f,
                bgRes = R.drawable.bg_key_light,
                textColorRes = R.color.sparta_text_secondary,
                textSizeSp = 13f
            ) {
                commitCharacter(" ")
            }
        )

        row.addView(
            createKeyView(
                label = ".",
                weight = 0.9f,
                bgRes = R.drawable.bg_key_special,
                textColorRes = R.color.sparta_text_primary,
                textSizeSp = 20f
            ) {
                commitCharacter(".")
            }
        )

        row.addView(
            createKeyView(
                label = resolveEnterLabel(),
                weight = 1.7f,
                bgRes = R.drawable.bg_key_primary,
                textColorRes = R.color.white,
                textSizeSp = 13.5f,
                isBold = true,
                contentDesc = getString(R.string.sparta_keyboard_enter_desc)
            ) {
                handleEnterKey()
            }
        )

        return row
    }

    private fun createKeyView(
        label: String,
        weight: Float,
        bgRes: Int,
        textColorRes: Int,
        textSizeSp: Float,
        isBold: Boolean = false,
        contentDesc: String? = null,
        onTap: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            contentDescription = contentDesc ?: label
            gravity = Gravity.CENTER
            isAllCaps = false
            isClickable = true
            isFocusable = false
            // Sengaja matikan long-click agar tidak muncul menu salin/tempel/simbol tersembunyi
            isLongClickable = false
            background = ContextCompat.getDrawable(context, bgRes)
            setTextColor(ContextCompat.getColor(context, textColorRes))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
            if (isBold) {
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            layoutParams = LinearLayout.LayoutParams(
                0,
                dpToPx(KEY_HEIGHT_DP),
                weight
            ).apply {
                val margin = dpToPx(2)
                setMargins(margin, 0, margin, 0)
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onTap()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createBackspaceKey(weight: Float): TextView {
        return createKeyView(
            label = "⌫",
            weight = weight,
            bgRes = R.drawable.bg_key_special,
            textColorRes = R.color.sparta_text_primary,
            textSizeSp = 19f,
            contentDesc = getString(R.string.sparta_keyboard_backspace_desc)
        ) {
            // Aksi utama ditangani onTouchListener agar tahan tombol menghapus berulang
        }.apply {
            setOnClickListener(null)
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        view.isPressed = true
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        deleteOneChar()
                        startBackspaceRepeat()
                        true
                    }
                    MotionEvent.ACTION_UP,
                    MotionEvent.ACTION_CANCEL -> {
                        view.isPressed = false
                        stopBackspaceRepeat()
                        true
                    }
                    else -> false
                }
            }
        }
    }

    private fun startBackspaceRepeat() {
        stopBackspaceRepeat()
        val runnable = object : Runnable {
            override fun run() {
                deleteOneChar()
                repeatHandler.postDelayed(this, BACKSPACE_REPEAT_MS)
            }
        }
        backspaceRepeatRunnable = runnable
        repeatHandler.postDelayed(runnable, BACKSPACE_INITIAL_DELAY_MS)
    }

    private fun stopBackspaceRepeat() {
        backspaceRepeatRunnable?.let { repeatHandler.removeCallbacks(it) }
        backspaceRepeatRunnable = null
    }

    private fun handleShiftTap() {
        val now = System.currentTimeMillis()
        shiftState = when (shiftState) {
            ShiftState.OFF -> ShiftState.ONCE
            ShiftState.ONCE -> if (now - lastShiftTapMs <= DOUBLE_TAP_MS) {
                ShiftState.CAPS_LOCK
            } else {
                ShiftState.OFF
            }
            ShiftState.CAPS_LOCK -> ShiftState.OFF
        }
        lastShiftTapMs = now
        rebuildKeyboard()
    }

    private fun formatCharForShift(raw: String): String {
        return if (currentPage == KeyboardPage.LETTERS && shiftState != ShiftState.OFF) {
            raw.uppercase(Locale.ROOT)
        } else {
            raw
        }
    }

    private fun commitCharacter(text: String) {
        val ic = currentInputConnection ?: return
        ic.commitText(text, 1)
        if (currentPage == KeyboardPage.LETTERS && shiftState == ShiftState.ONCE) {
            shiftState = ShiftState.OFF
            rebuildKeyboard()
        }
    }

    private fun deleteOneChar() {
        val ic = currentInputConnection ?: return
        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            ic.commitText("", 1)
        } else {
            ic.deleteSurroundingText(1, 0)
        }
    }

    private fun handleEnterKey() {
        val ic = currentInputConnection ?: return
        if (isMultiLineField) {
            ic.commitText("\n", 1)
            return
        }
        when (currentImeAction) {
            EditorInfo.IME_ACTION_GO,
            EditorInfo.IME_ACTION_SEARCH,
            EditorInfo.IME_ACTION_SEND,
            EditorInfo.IME_ACTION_NEXT,
            EditorInfo.IME_ACTION_DONE -> {
                if (!ic.performEditorAction(currentImeAction)) {
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                }
            }
            else -> {
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
            }
        }
    }

    private fun resolveEnterLabel(): String {
        if (isMultiLineField) return "↵"
        return when (currentImeAction) {
            EditorInfo.IME_ACTION_NEXT -> "Lanjut"
            EditorInfo.IME_ACTION_DONE -> "Selesai"
            EditorInfo.IME_ACTION_GO -> "Masuk"
            EditorInfo.IME_ACTION_SEARCH -> "Cari"
            EditorInfo.IME_ACTION_SEND -> "Kirim"
            else -> "↵"
        }
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    companion object {
        private const val KEY_HEIGHT_DP = 46
        private const val DOUBLE_TAP_MS = 380L
        private const val BACKSPACE_INITIAL_DELAY_MS = 420L
        private const val BACKSPACE_REPEAT_MS = 55L

        private val LETTER_ROW_1 = listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p")
        private val LETTER_ROW_2 = listOf("a", "s", "d", "f", "g", "h", "j", "k", "l")
        private val LETTER_ROW_3 = listOf("z", "x", "c", "v", "b", "n", "m")

        private val SYMBOL_ROW_1 = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
        private val SYMBOL_ROW_2 = listOf("@", "#", "$", "%", "&", "-", "+", "(", ")")
        private val SYMBOL_ROW_3 = listOf("*", "\"", "'", ":", ";", "!", "?")

        private val EXT_SYMBOL_ROW_1 = listOf("~", "`", "|", "^", "_", "=", "{", "}", "[", "]")
        private val EXT_SYMBOL_ROW_2 = listOf("\\", "<", ">", "/", "±", "×", "÷", "°", "²")
        private val EXT_SYMBOL_ROW_3 = listOf("√", "π", "€", "£", "¥", "§", "•")
    }
}
