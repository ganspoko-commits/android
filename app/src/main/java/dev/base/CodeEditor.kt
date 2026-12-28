package dev.base

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.*
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.widget.EditText
import java.util.concurrent.Executors

class CodeEditor(context: Context) : EditText(context), TextWatcher {
    private val syntax by lazy { Syntax() }
    private class SyntaxColor(rgb: Int) : ForegroundColorSpan(rgb)
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var revision = 0L
    private var language = ""
    private val gutter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xff8ca4bc.toInt()
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
    }
    private val render = Runnable { highlight() }

    init {
        contentDescription = "Code"
        hint = "Вставьте код"
        typeface = Typeface.MONOSPACE
        textSize = 15f
        gutter.textSize = textSize * 0.8f
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setSingleLine(false)
        gravity = Gravity.TOP
        setHorizontallyScrolling(true)
        setBackgroundColor(0xff192331.toInt())
        setTextColor(0xffe6edf7.toInt())
        setPadding((gutter.measureText("00000")).toInt(),18,20,18)
        addTextChangedListener(this)
        setOnScrollChangeListener { _, _, _, _, _ -> schedule() }
    }

    fun languageFor(path: String) {
        language = when (path.substringAfterLast('.').lowercase()) {
            "py" -> "python"
            "js","mjs" -> "javascript"
            "html","htm","xml" -> "markup"
            "kt","kts" -> "kotlin"
            "json" -> "json"
            "css" -> "css"
            else -> ""
        }
        schedule()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val lines = layout ?: return
        val first = lines.getLineForVertical(scrollY)
        val last = lines.getLineForVertical(scrollY + height)
        canvas.save()
        val edge = (scrollX + paddingLeft).toFloat()
        gutter.color = 0xff14212f.toInt()
        canvas.drawRect(scrollX.toFloat(),scrollY.toFloat(),edge,(scrollY + height).toFloat(),gutter)
        gutter.color = 0xff8ca4bc.toInt()
        for (i in first..last) {
            canvas.drawText((i+1).toString(),edge - 10f,(totalPaddingTop + lines.getLineBaseline(i)).toFloat(),gutter)
        }
        canvas.restore()
    }

    private fun schedule() {
        revision++
        removeCallbacks(render)
        if (!suspended && !worker.isShutdown) postDelayed(render,120)
    }

    private var suspended = false

    fun pauseAnalysis(value:Boolean) {
        suspended = value
        if (value) {
            revision++
            removeCallbacks(render)
            hideSuggestions()
        } else schedule()
    }

    private fun highlight() {
        if (suspended) return
        val lines = layout ?: return
        val start = lines.getLineStart(lines.getLineForVertical(scrollY))
        val end = lines.getLineEnd(lines.getLineForVertical(scrollY + height))
        if (start !in 0..text.length || end !in start..text.length) return
        val snapshot = text.substring(start,end)
        val stamp = revision
        val mode = language
        worker.execute {
            if (stamp != revision) return@execute
            val colors = runCatching { if (mode.isBlank()) emptyList() else syntax.colors(snapshot, mode) }
                .getOrDefault(emptyList())
            post {
                if (stamp != revision) return@post
                val content = text
                content.getSpans(0,content.length,SyntaxColor::class.java).forEach(content::removeSpan)
                for ((from,to,rgb) in colors) {
                    if (from >= 0 && to <= snapshot.length && to > from)
                        content.setSpan(SyntaxColor(rgb),start+from,start+to,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }
    }

    fun findNext(query: String): Boolean {
        if (query.isEmpty()) return false
        val start = text.indexOf(query,selectionEnd.coerceAtLeast(0)).takeIf { it >= 0 }
            ?: text.indexOf(query)
        if (start < 0) return false
        requestFocus()
        setSelection(start,start+query.length)
        return true
    }

    fun goTo(line: Int): Boolean {
        val lines = layout ?: return false
        if (line !in 1..lines.lineCount) return false
        requestFocus()
        setSelection(lines.getLineStart(line - 1))
        return true
    }

    fun dispose() {
        hideSuggestions()
        revision++
        removeCallbacks(render)
        worker.shutdownNow()
    }

    var suggest: ((List<String>, (String) -> Unit) -> Unit)? = null
    @Volatile private var editId = 0
    private val complete = Runnable {
        val end = selectionEnd
        if (suspended || !hasFocus() || !isShown || selectionStart != end || end <= 0 || worker.isShutdown) return@Runnable
        var start = end
        while (start > 0 && end-start <= 256 && (text[start-1].isLetterOrDigit() || text[start-1] in "_$")) start--
        if (end-start !in 2..256) return@Runnable
        val prefix = text.substring(start,end)
        val stamp = editId
        val mode = language
        val code = text.substring((start-16384).coerceAtLeast(0),(end+16384).coerceAtMost(text.length))
        worker.execute {
            if (stamp != editId) return@execute
            val items = proposals(code,mode,prefix).take(12)
            post {
                if (stamp == editId && selectionEnd == end && hasFocus() && isShown)
                    suggest?.invoke(items) { value ->
                        if (stamp == editId && selectionEnd == end) {
                            text.replace(start,end,value)
                            setSelection(start+value.length)
                            hideSuggestions()
                        }
                    }
            }
        }
    }

    fun hideSuggestions() {
        editId++
        removeCallbacks(complete)
        suggest?.invoke(emptyList()) {}
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart,selEnd)
        if (suggest != null) { hideSuggestions(); if (hasFocus()) postDelayed(complete,220) }
    }

    override fun afterTextChanged(s: Editable?) {
        schedule()
        hideSuggestions()
        if (hasFocus()) postDelayed(complete,220)
    }

    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
}
