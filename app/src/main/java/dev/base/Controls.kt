package dev.base

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.*

fun Context.dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.tile(fill: Int) = RippleDrawable(
    ColorStateList.valueOf(0x33ffffff), GradientDrawable().apply {
        cornerRadius = dp(12).toFloat()
        setColor(fill)
    }, null
)

fun Activity.control(label: String, primary: Boolean = false, click: () -> Unit) = Button(this).apply {
    text = label
    isAllCaps = false
    textSize = 14f
    typeface = Typeface.DEFAULT_BOLD
    minWidth = 0
    minimumWidth = 0
    minHeight = dp(44)
    minimumHeight = dp(44)
    setPadding(dp(6),0,dp(6),0)
    setTextColor(if (primary) 0xff08271f.toInt() else 0xffe6eefb.toInt())
    background = tile(if (primary) 0xff7be4bf.toInt() else 0xff213044.toInt())
    stateListAnimator = null
    setOnClickListener { click() }
}

fun LinearLayout.cell(view: View, weight: Float = 1f) {
    addView(view,LinearLayout.LayoutParams(0,-2,weight).apply {
        if (childCount > 0) marginStart = context.dp(5)
    })
}

class Actions(private val host: Activity, title: String, description: String) {
    private val dialog = Dialog(host,android.R.style.Theme_Material_Dialog_NoActionBar)
    private val column = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(host.dp(16),host.dp(12),host.dp(16),host.dp(14))
        setBackgroundColor(0xff111c2c.toInt())
    }
    private fun label(value:String, size:Float, color:Int) = TextView(host).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (size >= 16) typeface = Typeface.DEFAULT_BOLD
    }
    init {
        val head = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
        head.cell(label(title,21f,Color.WHITE))
        head.addView(host.control("Закрыть") { dialog.dismiss() })
        column.addView(head)
        column.addView(label(description,14f,0xffafc0d5.toInt()).apply { setPadding(0,host.dp(8),0,host.dp(8)) })
    }
    fun section(text: String) {
        column.addView(label(text,13f,0xff7be4bf.toInt()).apply { setPadding(0,host.dp(16),0,host.dp(3)) })
    }
    fun item(title: String, note: String, action: () -> Unit) {
        val row = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            background = host.tile(0xff203046.toInt())
            setPadding(host.dp(14),host.dp(11),host.dp(14),host.dp(11))
            isFocusable = true
            setOnClickListener { dialog.dismiss(); action() }
        }
        row.addView(label(title,16f,0xfff0f6ff.toInt()))
        row.addView(label(note,14f,0xffb7c9df.toInt()))
        column.addView(row,LinearLayout.LayoutParams(-1,-2).apply { topMargin = host.dp(6) })
    }
    fun show() {
        dialog.setContentView(ScrollView(host).apply { addView(column) })
        dialog.setCanceledOnTouchOutside(true)
        dialog.show()
        val width = (host.resources.displayMetrics.widthPixels - host.dp(20)).coerceAtMost(host.dp(540))
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(0xff111c2c.toInt()))
            setLayout(width,-2)
        }
    }
}
