package dev.base

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.graphics.Typeface
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.*

fun Activity.jsonInput(project:String, initial:String, pick:()->Unit,
                       fromUri:(Uri)->Unit, submit:(String)->Unit) {
    // The threshold switches presentation only. Never truncate the source.
    val inlineSize = 32768
    val body = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14),dp(6),dp(14),dp(6))
    }
    val status = TextView(this).apply {
        setPadding(0,dp(8),0,dp(8))
        setTextColor(0xff81e7c2.toInt())
    }
    val field = EditText(this).apply {
        hint = """{"file":"main.js","edits":[{"old":"x = 1","new":"x = 2"}]}"""
        typeface = Typeface.MONOSPACE
        textSize = 14f
        gravity = Gravity.TOP
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        filters = emptyArray()
        minLines = 3
        maxLines = 8
        enableTyping()
    }
    var large:StringBuilder? = null
    fun count() {
        val n = large?.length ?: field.length()
        status.text = "Символов · $n" + if (large == null) "" else
            "\nБольшой текст принят. Можно добавить ещё часть или проверить весь JSON."
    }
    field.addTextChangedListener(object:TextWatcher {
        override fun afterTextChanged(value:Editable?) = count()
        override fun beforeTextChanged(s:CharSequence?,start:Int,before:Int,after:Int) {}
        override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) {}
    })
    fun append(value:CharSequence) {
        if (large != null) large!!.append(value)
        else {
            val start = field.selectionStart.takeIf { it >= 0 } ?: field.length()
            val end = field.selectionEnd.takeIf { it >= 0 } ?: field.length()
            val left = minOf(start,end)
            val right = maxOf(start,end)
            if (field.length().toLong()+value.length <= inlineSize) {
                field.text.replace(left,right,value.toString())
                field.setSelection(left+value.length)
            } else {
                large = StringBuilder().append(field.text,0,left).append(value).append(field.text,right,field.length())
                field.visibility = View.GONE
                field.setText("")
            }
        }
        count()
    }
    append(initial)
    lateinit var dialog:AlertDialog
    fun toast(message:String) = Toast.makeText(this,message,Toast.LENGTH_LONG).show()
    fun paste() {
        val item = runCatching {
            getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
        }.getOrNull()
        val value = item?.text
        val uri = item?.uri
        when {
            !value.isNullOrEmpty() -> append(value)
            uri?.scheme == "content" && field.length() == 0 && large == null -> {
                dialog.dismiss()
                fromUri(uri)
            }
            else -> toast("В буфере нет доступного текста. Нажмите «Из файла».")
        }
    }
    body.addView(LinearLayout(this).apply {
        cell(control("Вставить") { paste() })
        cell(control("Из файла",true) { dialog.dismiss(); pick() })
    })
    body.addView(status)
    body.addView(field)
    body.addView(TextView(this).apply {
        text = "Здесь применяются правки Base. Для обычных данных .json используйте «Импорт» на главной."
        textSize = 13f
        setPadding(0,dp(6),0,0)
    })
    dialog = AlertDialog.Builder(this).setTitle("Правки JSON · $project")
        .setView(ScrollView(this).apply { addView(body) })
        .setNegativeButton("Отмена",null).setNeutralButton("Очистить",null)
        .setPositiveButton("Проверить",null).show()
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
        large = null
        field.setText("")
        field.visibility = View.VISIBLE
        count()
    }
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val raw = large?.toString() ?: field.text.toString()
        if (raw.isBlank()) toast("Вставьте JSON или выберите файл")
        else { dialog.dismiss(); submit(raw) }
    }
}
