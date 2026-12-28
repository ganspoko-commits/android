package dev.base

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.Reader

/** Read one file specification at a time, never an entire JSON document tree. */
internal fun readPatches(reader:Reader, accept:(JSONObject)->Unit) {
    val input = JsonReader(reader)
    fun field(obj:JSONObject, name:String, edit:Boolean) {
        require(!obj.has(name)) { "Повтор поля $name" }
        when {
            edit && name in setOf("old","new") || !edit && name in setOf("create","file") -> {
                require(input.peek() == JsonToken.STRING) { "Ожидается строка $name" }
                obj.put(name,input.nextString())
            }
            !edit && name == "edits" -> {
                val edits = JSONArray()
                input.beginArray()
                while (input.hasNext()) {
                    val block = JSONObject()
                    input.beginObject()
                    while (input.hasNext()) field(block,input.nextName(),true)
                    input.endObject()
                    edits.put(block)
                }
                input.endArray()
                obj.put(name,edits)
            }
            !edit && name == "undo" -> obj.put(name,input.nextBoolean())
            else -> error("Неизвестное поле $name. Для файла данных используйте «Импорт».")
        }
    }
    input.beginObject()
    val root = JSONObject()
    var batch = false
    while (input.hasNext()) {
        val key = input.nextName()
        require(!batch) { "Вместе с files другие поля не допускаются" }
        if (key == "files") {
            require(root.length() == 0) { "Вместе с files другие поля не допускаются" }
            batch = true
            input.beginArray()
            require(input.hasNext()) { "Список files пуст" }
            while (input.hasNext()) {
                val spec = JSONObject()
                input.beginObject()
                while (input.hasNext()) field(spec,input.nextName(),false)
                input.endObject()
                require(!spec.has("undo")) { "Откат выполняется отдельной командой" }
                accept(spec)
            }
            input.endArray()
        } else field(root,key,false)
    }
    input.endObject()
    require(input.peek() == JsonToken.END_DOCUMENT) { "Лишний текст после JSON" }
    if (!batch) accept(root)
}
