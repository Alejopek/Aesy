package dev.aesy

import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.text.InputType

class TouchpadKeyboard(
    private val view: View,
    private val sendText: (String) -> Unit,
    private val sendSpecial: (Int, Int) -> Unit,
) {
    fun configure(out: EditorInfo): InputConnection {
        out.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        out.imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        return Connection(view, sendText, sendSpecial)
    }

    private class Connection(
        view: View,
        private val sendText: (String) -> Unit,
        private val sendSpecial: (Int, Int) -> Unit,
    ) : BaseInputConnection(view, true) {
        /** Lo que el teclado todavía está armando: se manda recién cuando lo da por escrito. */
        private var composing = ""

        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
            composing = text?.toString().orEmpty()
            return true
        }

        override fun finishComposingText(): Boolean {
            val text = composing
            composing = ""
            write(text)
            return true
        }

        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            composing = ""
            write(text?.toString().orEmpty())
            return true
        }

        override fun performEditorAction(actionCode: Int): Boolean {
            finishComposingText()
            sendSpecial(ENTER, 0)
            return true
        }

        private fun write(text: String) {
            text.split('\n').forEachIndexed { i, line ->
                if (i > 0) sendSpecial(ENTER, 0)
                for (chunk in confirmedTextChunks(line)) sendText(chunk)
            }
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            repeat(beforeLength.coerceIn(0, 64)) { sendSpecial(1, 0) }
            repeat(afterLength.coerceIn(0, 64)) { sendSpecial(13, 0) }
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action != KeyEvent.ACTION_DOWN) return true
            val code = keyCode(event.keyCode)
            if (code != null) sendSpecial(code, event.metaState)
            else if (event.unicodeChar != 0) sendText(String(Character.toChars(event.unicodeChar)))
            return true
        }

        private fun keyCode(key: Int): Int? = when (key) {
            KeyEvent.KEYCODE_DEL -> 1
            KeyEvent.KEYCODE_TAB -> 2
            KeyEvent.KEYCODE_DPAD_LEFT -> 4
            KeyEvent.KEYCODE_DPAD_UP -> 5
            KeyEvent.KEYCODE_DPAD_RIGHT -> 6
            KeyEvent.KEYCODE_DPAD_DOWN -> 7
            KeyEvent.KEYCODE_PAGE_UP -> 8
            KeyEvent.KEYCODE_PAGE_DOWN -> 9
            KeyEvent.KEYCODE_MOVE_HOME -> 10
            KeyEvent.KEYCODE_MOVE_END -> 11
            KeyEvent.KEYCODE_ENTER -> ENTER
            KeyEvent.KEYCODE_FORWARD_DEL -> 13
            KeyEvent.KEYCODE_ESCAPE -> 14
            in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> 21 + key - KeyEvent.KEYCODE_F1
            else -> null
        }
    }

    private companion object { const val ENTER = 12 }
}
