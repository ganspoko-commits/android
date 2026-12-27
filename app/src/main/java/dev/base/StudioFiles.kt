package dev.base

import android.app.Activity
import android.app.AlertDialog
import android.widget.*
import java.io.File
import java.nio.file.Files

fun detectLanguage(code: String): String? {
    val sample = code.trimStart()
    return when {
        Regex("""(?i)^<(?:!doctype\s+html|html|head|script|div|canvas|body|style)\b""").containsMatchIn(sample) -> "html"
        Regex("""(?m)^\s*(?:from\s+[\w.]+\s+import\s|import\s+\w+\s*$|(?:async\s+)?def\s+\w+\(|print\s*\(|if\s+__name__\s*==)""").containsMatchIn(sample) -> "py"
        Regex("""(?m)^\s*(?:const |let |var |function |console\.|document\.|export |import\s+.+\s+from\s+['"])""").containsMatchIn(sample) -> "js"
        else -> null
    }
}

fun Activity.promptName(title: String, initial: String, submit: (String) -> Unit) {
    val field = EditText(this).apply { setSingleLine(); setText(initial); selectAll() }
    AlertDialog.Builder(this).setTitle(title).setView(field)
        .setNegativeButton("Отмена",null)
        .setPositiveButton("Готово") { _,_ -> submit(field.text.toString().trim()) }.show()
}

fun Activity.fileTools(root: File, source: File, opened: String, change: (() -> Unit) -> Unit) {
    val relative = source.relativeTo(root).invariantSeparatorsPath
    val choices = arrayOf("Переименовать","Переместить","Копировать файл","Удалить")
    AlertDialog.Builder(this).setTitle(relative).setItems(choices) { _, i ->
        if (i != 2 && (relative == opened || opened.startsWith("$relative/"))) {
            Toast.makeText(this,"Сначала откройте другой файл",Toast.LENGTH_LONG).show()
            return@setItems
        }
        if (i == 3) {
            AlertDialog.Builder(this).setTitle("Удалить $relative?")
                .setMessage("Можно удалить файл или пустую папку. Отменить удаление нельзя.")
                .setNegativeButton("Отмена",null)
                .setPositiveButton("Удалить") { _,_ -> change { Files.delete(source.toPath()) } }.show()
        } else {
            promptName(if (i == 0) choices[i] else "Путь относительно проекта",
                if (i == 0) source.name else relative) { name ->
                change {
                    val target = if (i == 0) {
                        require('/' !in name)
                        source.parentFile!!.inside(name)
                    } else root.inside(name)
                    require(!target.exists()) { "Путь занят" }
                    require(!target.toPath().startsWith(source.toPath())) { "Нельзя вложить папку в себя" }
                    target.parentFile!!.mkdirs()
                    if (i == 2) NativeCore.duplicate(source,target)
                    else Files.move(source.toPath(),target.toPath())
                }
            }
        }
    }.show()
}
