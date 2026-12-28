package dev.base

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.widget.*
import java.io.File

fun Activity.gameForm(folder:File, defaultEntry:String, submit:(GameSpec)->Unit) {
    val history = getSharedPreferences("game-exports",Activity.MODE_PRIVATE)
    val project = folder.projectKey(filesDir)
    val previousId = history.getString("id:$project",null)
    val suggested = previousId ?: "game.local.g" + java.util.UUID.randomUUID().toString().replace("-","").take(12)
    val form = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20),dp(10),dp(20),dp(8))
    }
    fun label(value:String) = form.addView(TextView(this).apply { text = value })
    fun field(title:String, initial:String):EditText {
        label(title)
        return EditText(this).apply {
            setSingleLine()
            setText(initial)
            enableTyping()
            form.addView(this)
        }
    }
    val name = field("Название игры",history.getString("title:$project",null) ?: folder.name)
    val entry = field("Стартовый HTML или JS",history.getString("entry:$project",null) ?: defaultEntry)
    val id = field("ID приложения · сохраняйте при обновлении",suggested)
    val code = field("Номер версии", (history.getInt("version:$suggested",0)+1).toString())
    code.inputType = InputType.TYPE_CLASS_NUMBER
    label("Ключ хранится на этом устройстве в Android Keystore. После удаления Base или очистки её данных обновить игру с тем же ключом не получится.")
    val dialog = AlertDialog.Builder(this).setTitle("Экспорт APK · " + folder.name)
        .setView(ScrollView(this).apply { addView(form) }).setNegativeButton("Отмена",null)
        .setPositiveButton("Файлы",null).show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val spec = runCatching {
            val game = GameSpec(name.text.toString().trim(),id.text.toString().trim(),
                code.text.toString().toIntOrNull() ?: 0,entry.text.toString().trim())
            val last = history.getInt("version:" + game.id,0)
            require(game.version > last) { "Укажите версию выше $last или смените ID" }
            game
        }.getOrElse {
            Toast.makeText(this,it.message,Toast.LENGTH_LONG).show()
            return@setOnClickListener
        }
        dialog.dismiss()
        submit(spec)
    }
}

fun Activity.reviewGame(spec:GameSpec, files:List<GameFile>, submit:(List<GameFile>)->Unit) {
    val checked = BooleanArray(files.size) { i ->
        val path = files[i].path.lowercase()
        val suspect = path.substringAfterLast('/') in setOf("credentials.json","secrets.json","google-services.json","config.local.json") ||
            path.substringBefore('/') in setOf("test","tests","docs","backups","drafts","wheels") ||
            path.substringAfterLast('.') in setOf("map","log","tmp","orig","sql")
        files[i].path == spec.entry || !suspect
    }
    val rows = files.map { it.path + "  ·  " + sizeText(it.bytes) }.toTypedArray()
    val title = TextView(this).apply {
        setPadding(dp(20),dp(12),dp(20),dp(4))
        text = spec.name + " · v" + spec.version + "\n" + spec.id +
            "\nСнимите отметки с личных файлов и секретов. Содержимое APK доступно для извлечения."
    }
    val dialog = AlertDialog.Builder(this).setCustomTitle(title)
        .setMultiChoiceItems(rows,checked,null)
        .setNeutralButton("Только старт",null)
        .setNegativeButton("Отмена",null).setPositiveButton("Собрать APK",null).show()
    var minimal = false
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
        minimal = !minimal
        for (i in checked.indices) {
            checked[i] = !minimal || files[i].path == spec.entry
            dialog.listView.setItemChecked(i,checked[i])
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).text = if (minimal) "Все файлы" else "Только старт"
    }
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val selected = files.filterIndexed { i,_ -> checked[i] }
        if (selected.none { it.path == spec.entry }) {
            Toast.makeText(this,"Выберите стартовый файл " + spec.entry,Toast.LENGTH_LONG).show()
        } else {
            dialog.dismiss()
            submit(selected)
        }
    }
}
