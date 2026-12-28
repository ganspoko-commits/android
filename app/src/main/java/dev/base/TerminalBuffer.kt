package dev.base

import android.os.Handler
import android.os.Looper
import android.widget.TextView

/** Coalesce bursts from cat, Python and WebView before touching the Android layout. */
class TerminalBuffer(private val output:TextView) {
    private val handler = Handler(Looper.getMainLooper())
    private val pending = StringBuilder()
    private val render = Runnable { flush() }
    private val limit = 192 * 1024
    private var start = 0

    @Synchronized fun append(value:String) {
        if (value.isEmpty()) return
        if (pending.isEmpty()) handler.postDelayed(render,40)
        pending.append(value.takeLast(limit))
        if (pending.length > limit) pending.delete(0,pending.length-limit*3/4)
    }

    @Synchronized private fun flush() {
        handler.removeCallbacks(render)
        if (pending.isEmpty()) return
        val n = output.length()+pending.length
        if (n > limit) {
            val drop = n-limit*3/4
            output.text = (output.text.toString()+pending.toString()).drop(drop)
            start = (start-drop).coerceAtLeast(0)
        } else output.append(pending.toString())
        pending.clear()
    }

    fun newProject() { flush(); start = output.length() }
    fun current():String { flush(); return output.text.substring(start) }
    @Synchronized fun clear() {
        handler.removeCallbacks(render)
        pending.clear()
        start = 0
        output.text = ""
    }
}
