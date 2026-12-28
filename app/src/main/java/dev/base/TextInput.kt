package dev.base

import android.content.ClipboardManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.Toast

/** Ask for the IME only on a user gesture. Leave selection handles and long-press to TextView. */
fun EditText.enableTyping() {
    isFocusableInTouchMode = true
    isLongClickable = true
    showSoftInputOnFocus = true
    imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
    setOnClickListener { showKeyboard() }
}

fun EditText.showKeyboard() {
    if (!requestFocus()) return
    post {
        if (hasWindowFocus() && hasFocus() && isShown)
            context.getSystemService(InputMethodManager::class.java).showSoftInput(this, 0)
    }
}

/** Plain text only, on explicit request. Never dispatch the pasted command. */
fun EditText.pasteClipboard(singleLine: Boolean) {
    val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
    val value = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
    if (value.isNullOrEmpty()) {
        Toast.makeText(context,"В буфере обмена нет текста",Toast.LENGTH_SHORT).show()
        return
    }
    val start = selectionStart
    val end = selectionEnd
    val insert = if (singleLine) value.replace(Regex("[\\r\\n]+")," ") else value
    showKeyboard()
    beginBatchEdit()
    try {
        clearComposingText()
        val left = if (start < 0 || end < 0) length() else minOf(start,end)
        val right = maxOf(left,start,end)
        text.replace(left,right,insert)
        setSelection((left + insert.length).coerceAtMost(length()))
    } finally { endBatchEdit() }
}
