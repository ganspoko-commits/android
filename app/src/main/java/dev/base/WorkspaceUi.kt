package dev.base

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.media.MediaPlayer
import android.view.View
import android.widget.*
import java.io.File

fun Activity.projectTree(root: File, open: (File) -> Unit, folder: (File) -> Unit, search: () -> Unit) {
    val entries = mutableListOf<File>()
    val expanded = mutableSetOf(root)
    val rows = ArrayAdapter<String>(this,android.R.layout.simple_list_item_1)
    val list = ListView(this).apply { adapter = rows }
    fun display() {
        entries.clear()
        rows.setNotifyOnChange(false)
        rows.clear()
        fun show(dir: File, indent: String) {
            for (file in dir.visibleChildren()) {
                entries.add(file)
                val arrow = if (!file.isDirectory) "    " else if (file in expanded) "▾  " else "▸  "
                rows.add(indent + arrow + file.name)
                if (file in expanded) show(file,indent+"    ")
            }
        }
        show(root,"")
        rows.notifyDataSetChanged()
    }
    display()
    val dialog = AlertDialog.Builder(this).setTitle(root.name + " · удерживайте для действий")
        .setView(list).setPositiveButton("Корень") { _,_ -> folder(root) }
        .setNeutralButton("По проекту") { _,_ -> search() }
        .setNegativeButton("Закрыть",null).show()
    list.setOnItemClickListener { _,_,i,_ ->
        val file = entries[i]
        if (file.isDirectory) {
            if (!expanded.add(file)) expanded.remove(file)
            display()
        } else {
            dialog.dismiss()
            open(file)
        }
    }
    list.setOnItemLongClickListener { _,_,i,_ ->
        val file = entries[i]
        dialog.dismiss()
        folder(if (file.isDirectory) file else file.parentFile!!)
        true
    }
}

fun Activity.assetInfo(root: File, file: File) {
    val path = file.relativeTo(root).invariantSeparatorsPath
    val dialog = AlertDialog.Builder(this).setTitle(file.name).setMessage("$path\n${file.length()} байт")
        .setNegativeButton("Закрыть",null)
        .setNeutralButton("Путь") { _,_ ->
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("asset",path))
        }
    if (file.extension.lowercase() !in setOf("mp3","ogg","wav","m4a","flac","aac")) {
        dialog.show()
        return
    }
    val player = MediaPlayer()
    val window = dialog.setPositiveButton("Загрузка…",null).show()
    val play = window.getButton(AlertDialog.BUTTON_POSITIVE)
    play.isEnabled = false
    window.setOnDismissListener { player.release() }
    player.setOnErrorListener { _,_,_ ->
        window.setMessage("Не удалось воспроизвести $path")
        play.isEnabled = false
        true
    }
    player.setOnCompletionListener { play.text = "Слушать" }
    player.setOnPreparedListener {
        play.text = "Слушать"
        play.isEnabled = true
        play.setOnClickListener {
            if (player.isPlaying) { player.pause(); play.text = "Слушать" }
            else { player.start(); play.text = "Пауза" }
        }
    }
    runCatching { player.setDataSource(file.path); player.prepareAsync() }
        .onFailure { window.setMessage(it.toString()) }
}

/** Reuse the tab strip while typing without covering the document or keyboard. */
fun Activity.completionStrip(editor: CodeEditor, tabs: EditorTabs): HorizontalScrollView {
    val row = LinearLayout(this)
    val strip = HorizontalScrollView(this).apply { addView(row); visibility = View.GONE }
    editor.suggest = { items, accept ->
        row.removeAllViews()
        if (items.isEmpty()) {
            strip.visibility = View.GONE
            tabs.visibility = View.VISIBLE
        } else {
            tabs.visibility = View.INVISIBLE
            strip.visibility = View.VISIBLE
            for (item in items) row.addView(TextView(this).apply {
                text = item
                setTextColor(0xff84ebd7.toInt())
                setPadding(24,12,24,12)
                setOnClickListener { accept(item) }
            })
            strip.scrollTo(0,0)
        }
    }
    return strip
}
