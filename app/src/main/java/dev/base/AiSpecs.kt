package dev.base

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.webkit.WebView
import android.widget.*

fun Activity.aiSpecs(commands:String) {
    val profile = assets.open("BASE-AI.md").bufferedReader().use { it.readText() }
    val info = ActivityManager.MemoryInfo()
    getSystemService(ActivityManager::class.java).getMemoryInfo(info)
    val version = runCatching { WebView.getCurrentWebViewPackage()?.versionName }.getOrNull()
    val text = buildString {
        appendLine(profile)
        appendLine("## Устройство")
        appendLine("Android " + Build.VERSION.RELEASE + " · API " + Build.VERSION.SDK_INT +
            " · ABI " + Build.SUPPORTED_ABIS.joinToString() + " · WebView " + (version ?: "не определён"))
        appendLine("ОЗУ устройства " + sizeText(info.totalMem) + " · предел кучи JVM Base " +
            sizeText(Runtime.getRuntime().maxMemory()) + ". У WebView свои ограничения.")
        appendLine()
        appendLine("## Команды терминала Base")
        appendLine("Вводи по одной команде. Точка посередине разделяет варианты. NAME, PATH и N замени значениями.")
        appendLine(commands)
    }
    fun copy() {
        runCatching { getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("Base · ТТХ для ИИ",text)) }
            .onSuccess { Toast.makeText(this,"ТТХ скопированы. Вставьте в чат с ИИ.",Toast.LENGTH_SHORT).show() }
            .onFailure { Toast.makeText(this,"Не удалось скопировать. Используйте «Поделиться».",Toast.LENGTH_LONG).show() }
    }
    copy()
    val document = TextView(this).apply {
        setPadding(dp(18),dp(10),dp(18),dp(12))
        this.text = text
        setTextIsSelectable(true)
        textSize = 15f
    }
    val dialog = AlertDialog.Builder(this).setTitle("ТТХ Base для ИИ")
        .setView(ScrollView(this).apply { addView(document) })
        .setNeutralButton("Копировать",null).setNegativeButton("Закрыть",null)
        .setPositiveButton("Поделиться",null).show()
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { copy() }
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT,text)
        },"Отправить ТТХ Base"))
    }
}
