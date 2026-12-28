package dev.base

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.*

class Home(private val host:Activity,private val specs:()->Unit) {
    private val mint = 0xff81e7c2.toInt()
    private val white = 0xffeef4ff.toInt()
    private val muted = 0xffb0bfd5.toInt()
    private val content = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        val inset = host.dp(16)
        setPadding(inset,inset,inset,inset)
    }
    val screen = ScrollView(host).apply {
        setBackgroundColor(0xff0d1521.toInt())
        addView(content)
        isFocusableInTouchMode = true
    }

    private fun label(value:String, size:Int, color:Int, bold:Boolean=false) = TextView(host).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    fun section(name:String) {
        content.addView(label(name,14,mint,true).apply { setPadding(0,host.dp(18),0,host.dp(3)) })
    }

    fun project(name:String, location:String, file:String, edit:()->Unit, run:()->Unit) {
        content.addView(LinearLayout(host).apply {
            gravity = Gravity.CENTER_VERTICAL
            cell(label("Base   /   2.1",23,white,true))
            addView(host.control("ТТХ для ИИ",false,specs).apply {
                setPadding(host.dp(16),0,host.dp(16),0)
                contentDescription = "Скопировать ТТХ для ИИ"
            })
        })
        val card = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            background = host.tile(0xff193337.toInt())
            val pad = host.dp(14)
            setPadding(pad,pad,pad,pad)
            addView(label(location,13,mint))
            addView(label(name,24,white,true))
            addView(label(file,14,muted).apply { setPadding(0,0,0,pad) })
            addView(LinearLayout(host).apply {
                cell(host.control("Редактор",true,edit))
                cell(host.control("▶ Проект",false,run))
            })
        }
        content.addView(card,LinearLayout.LayoutParams(-1,-2).apply { topMargin=host.dp(12) })
    }

    fun grid(vararg items:Triple<String,String,()->Unit>) {
        val cols = if (host.resources.configuration.screenWidthDp >= 620) 4 else 2
        items.toList().chunked(cols).forEach { group ->
            val row = LinearLayout(host).apply { isBaselineAligned = false }
            group.forEach { (title,note,click) ->
                val card = LinearLayout(host).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = host.tile(0xff1d2b40.toInt())
                    val pad = host.dp(12)
                    setPadding(pad,pad,pad,pad)
                    addView(label(title,16,white,true))
                    addView(label(note,13,muted))
                    isFocusable = true
                    setOnClickListener { click() }
                }
                row.addView(card,LinearLayout.LayoutParams(0,-1,1f).apply {
                    if (row.childCount > 0) marginStart = host.dp(8)
                })
            }
            content.addView(row,LinearLayout.LayoutParams(-1,-2).apply { topMargin = host.dp(8) })
        }
    }
}

fun Activity.blockInput(title:String, hint:String, initial:String, button:String, submit:(String)->Unit) {
    val field = EditText(this).apply {
        this.hint = hint
        typeface = Typeface.MONOSPACE
        textSize = 14f
        gravity = Gravity.TOP
        minLines = 4
        maxLines = 11
        setText(initial)
        enableTyping()
    }
    val dialog = AlertDialog.Builder(this).setTitle(title).setView(field)
        .setNegativeButton("Отмена",null).setNeutralButton("Вставить",null)
        .setPositiveButton(button,null).show()
    dialog.getButton(-3).setOnClickListener { field.pasteClipboard(false) }
    dialog.getButton(-1).setOnClickListener {
        if (field.text.isBlank()) field.error = "Введите текст"
        else { dialog.dismiss(); submit(field.text.toString()) }
    }
}

fun Activity.review(plan:Update, project:String, back:()->Unit, apply:()->Unit) {
    val diff = SpannableStringBuilder()
    fun line(value:String,color:Int) {
        val start = diff.length
        diff.append(value).append('\n')
        diff.setSpan(ForegroundColorSpan(color),start,diff.length,33)
    }
    plan.changes.forEach { c ->
        val kind = when { c.before == null -> "Создать"; c.after == null -> "Удалить"; else -> "Изменить" }
        line(kind + " · " + c.path,0xffffd087.toInt())
        var cursor = 0
        var number = 1
        for (block in c.blocks) {
            while (cursor < block.offset) if (c.before!![cursor++] == '\n') number++
            line("Строка $number",0xff9fbcdf.toInt())
            if (block.old.isNotEmpty()) line("− " + block.old.replace("\n","\n− "),0xffffa7a7.toInt())
            if (block.replacement.isNotEmpty()) line("+ " + block.replacement.replace("\n","\n+ "),0xff81e7c2.toInt())
        }
        diff.append('\n')
    }
    val view = TextView(this).apply {
        typeface = Typeface.MONOSPACE
        setBackgroundColor(0xff111c2c.toInt())
        setPadding(dp(14),dp(12),dp(14),dp(12))
        text = diff
        setTextIsSelectable(true)
    }
    val builder = AlertDialog.Builder(this).setTitle(project + " · файлов " + plan.changes.size)
        .setView(ScrollView(this).apply { addView(view) })
        .setNegativeButton("Отмена",null)
        .setPositiveButton(if (plan.undo == null) "Применить" else "Откатить") { _,_ -> apply() }
    if (plan.undo == null) builder.setNeutralButton("Изменить") { _,_ -> back() }
    builder.show()
}
