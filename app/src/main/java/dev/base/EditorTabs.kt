package dev.base

import android.content.Context
import android.graphics.Typeface
import android.widget.*

class EditorTabs(context: Context, private val open: (String) -> Unit) : HorizontalScrollView(context) {
    private val row = LinearLayout(context)
    private val positions = linkedMapOf<String,Int>()
    private var folder = ""
    private var current = ""

    init {
        addView(row)
        isHorizontalScrollBarEnabled = false
    }

    fun select(project: String, path: String, cursor: Int): Int {
        if (folder != project) {
            positions.clear()
            folder = project
        } else if (current.isNotEmpty()) positions[current] = cursor.coerceAtLeast(0)
        current = path
        positions.putIfAbsent(path,0)
        refresh()
        return positions.getValue(path)
    }

    fun forget(path: String) {
        positions.keys.removeAll { it != current && (it == path || it.startsWith("$path/")) }
        refresh()
    }

    private fun refresh() {
        row.removeAllViews()
        for (path in positions.keys) {
            val active = current == path
            val tab = TextView(context).apply {
                text = path
                contentDescription = "tab:$path"
                typeface = Typeface.MONOSPACE
                textSize = 13f
                setPadding(22,16,22,16)
                setTextColor(if (active) 0xff81e7c2.toInt() else 0xffafc0d5.toInt())
                setBackgroundColor(if (active) 0xff223445.toInt() else 0xff101620.toInt())
                setOnClickListener { if (!active) open(path) }
            }
            row.addView(tab)
            if (active) post { scrollTo(tab.left,0) }
            else row.addView(TextView(context).apply {
                text = "×"
                textSize = 17f
                contentDescription = "Закрыть $path"
                setPadding(12,10,20,10)
                setOnClickListener { positions.remove(path); refresh() }
            })
        }
    }
}
