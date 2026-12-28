package dev.base

import org.json.JSONArray
import org.json.JSONObject
import java.io.Reader
import com.google.gson.stream.JsonWriter
import java.io.File
import java.nio.file.Files
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class Block(val offset:Int, val old:String, val replacement:String)
data class Change(val path:String, val before:String?, val after:String?, val blocks:List<Block>)
data class Update(val changes:List<Change>, val undo:File? = null)

class Updates(private val root:File, private val history:File) {
    private fun JSONObject.fields(vararg names:String) =
        require(keys().asSequence().toSet() == names.toSet()) { "Ожидаются поля " + names.joinToString() }

    private fun JSONObject.string(key:String) = (get(key) as? String
        ?: error("Нужна строка $key")).also {
        var i = 0
        while (i < it.length) {
            val c = it[i++]
            if (c.isSurrogate()) require(c.isHighSurrogate() && i < it.length && it[i++].isLowSurrogate()) {
                "Некорректный Unicode"
            }
        }
        require('\u0000' !in it) {
            "Недопустимый текст"
        }
    }

    private fun target(name:String):File {
        require(name.none { it.isISOControl() } && name.trim() == name &&
            name.substringAfterLast('.', "").lowercase(Locale.ROOT) in
            "js mjs cjs ts html htm css py wgsl json txt md toml glsl vert frag csv xml rs yaml yml svg".split(' ')) {
            "Нужен путь к текстовому файлу проекта · $name"
        }
        return root.inside(name)
    }

    private fun read(name:String):String? {
        val file = target(name)
        if (!file.exists()) return null
        require(file.isFile) { "$name — не файл" }
        return java.io.InputStreamReader(file.inputStream(),Charsets.UTF_8.newDecoder()).use { it.readText() }.also {
            require('\u0000' !in it) { "$name содержит двоичные данные" }
        }
    }

    fun preview(raw:String):Update = preview(raw.reader())

    fun preview(reader:Reader):Update {
        val changes = mutableListOf<Change>()
        val seen = mutableSetOf<String>()
        var rollback:Update? = null
        readPatches(reader) { spec ->
            if (spec.has("undo")) {
                spec.fields("file","undo")
                val plan = undo()
                require(spec.get("undo") == true && plan.changes.singleOrNull()?.path == spec.string("file")) {
                    "Укажите файл последней одиночной правки или откройте историю"
                }
                rollback = plan
                return@readPatches
            }
            val path = spec.string("file")
            require(seen.add(path.lowercase(Locale.ROOT))) { "Повтор файла · $path" }
            val before = read(path)
            val blocks = if (spec.has("create")) {
                spec.fields("file","create")
                require(before == null) { "$path уже существует" }
                listOf(Block(0,"",spec.string("create")))
            } else {
                spec.fields("file","edits")
                requireNotNull(before) { "Нет файла · $path" }
                val edits = spec.getJSONArray("edits")
                (0 until edits.length()).map { j ->
                    val edit = edits.getJSONObject(j)
                    edit.fields("old","new")
                    val old = edit.string("old")
                    val pos = before.indexOf(old)
                    require(old.isNotEmpty() && pos >= 0 && before.indexOf(old,pos+1) < 0) {
                        "$path · блок №" + (j+1) + " отсутствует, пуст или повторяется"
                    }
                    Block(pos,old,edit.string("new"))
                }.sortedBy { it.offset }
            }
            val source = before.orEmpty()
            val after = if (before == null) blocks.single().replacement else buildString {
                var cursor = 0
                for (b in blocks) {
                    require(cursor <= b.offset) { "$path · блоки пересекаются" }
                    append(source,cursor,b.offset)
                    append(b.replacement)
                    cursor = b.offset + b.old.length
                }
                append(source,cursor,source.length)
            }
            require(before != after) { "$path · нет изменений" }
            changes.add(Change(path,before,after,blocks))
        }
        return rollback ?: Update(changes)
    }

    fun records() = history.listFiles().orEmpty().filter {
        it.extension in setOf("json","gz") && it.nameWithoutExtension.toLongOrNull() != null && it.isFile
    }.sortedByDescending { it.nameWithoutExtension.toLong() }

    fun undo():Update {
        val record = records().firstOrNull() ?: error("У проекта пока нет обновлений")
        val data = if (record.extension == "gz") {
            val result = JSONArray()
            GZIPInputStream(record.inputStream()).bufferedReader().useLines { lines ->
                lines.forEach { result.put(JSONObject(it)) }
            }
            result
        } else JSONArray(record.readText())
        return Update((0 until data.length()).map { i ->
            val item = data.getJSONObject(i)
            val name = item.string("file")
            val current = item.string("after")
            val restored = if (item.has("before")) item.string("before") else null
            val ranges = item.has("ranges")
            val blocks = item.getJSONArray(if (ranges) "ranges" else "blocks")
            Change(name,current,restored,(0 until blocks.length()).map {
                val b = blocks.getJSONArray(it)
                val pos = b.getInt(0)
                if (ranges) {
                    val original = b.getInt(2)
                    Block(pos,current.substring(pos,pos+b.getInt(1)),
                        restored.orEmpty().substring(original,original+b.getInt(3)))
                } else Block(pos,b.getString(1),b.getString(2))
            })
        },record)
    }

    private fun matches(path:String,value:String?):Boolean {
        val file = target(path)
        if (value == null) return !file.exists()
        if (!file.isFile) return false
        java.io.InputStreamReader(file.inputStream(),Charsets.UTF_8.newDecoder()).use { reader ->
            val buffer = CharArray(16384)
            var cursor = 0
            while (true) {
                val n = reader.read(buffer)
                if (n < 0) return cursor == value.length
                if (n > value.length-cursor) return false
                for (i in 0 until n) if (value[cursor++] != buffer[i]) return false
            }
        }
    }

    private fun checkSource(c:Change) {
        require(matches(c.path,c.before)) { c.path + " изменён. Обновление остановлено" }
    }

    private fun write(path:String, value:String?) {
        val file = target(path)
        if (value == null) Files.delete(file.toPath())
        else file.atomicWrite({ out -> out.bufferedWriter().use { it.write(value) } })
    }

    fun commit(plan:Update) {
        val last = records().firstOrNull()
        require(plan.undo == null || last == plan.undo) { "История изменилась" }
        plan.changes.forEach(::checkSource)
        val stamp = maxOf(System.currentTimeMillis(),(last?.nameWithoutExtension?.toLong() ?: 0L)+1)
        val backup = history.resolve("$stamp.gz")
        if (plan.undo == null) {
            backup.atomicWrite({ out ->
                GZIPOutputStream(out).bufferedWriter().use { writer ->
                    for (c in plan.changes) {
                        // Stream the snapshot into gzip. Avoid a second escaped string for the file.
                        val json = JsonWriter(writer)
                        json.beginObject().name("file").value(c.path)
                        if (c.before != null) json.name("before").value(c.before)
                        json.name("after").value(c.after)
                        json.name("ranges").beginArray()
                        var delta = 0
                        for (b in c.blocks) {
                            json.beginArray().value((b.offset+delta).toLong()).value(b.replacement.length.toLong())
                                .value(b.offset.toLong()).value(b.old.length.toLong()).endArray()
                            delta += b.replacement.length-b.old.length
                        }
                        json.endArray().endObject()
                        writer.newLine()
                    }
                }
            })
        }
        val done = mutableListOf<Change>()
        try {
            for (c in plan.changes) {
                checkSource(c)
                write(c.path,c.after)
                done.add(c)
            }
            plan.undo?.let { Files.delete(it.toPath()) }
        } catch (e:Exception) {
            for (c in done.asReversed()) runCatching {
                check(matches(c.path,c.after))
                write(c.path,c.before)
            }.onFailure { e.addSuppressed(it) }
            if (e.suppressed.isNotEmpty()) error("Часть файлов не восстановлена. Копия сохранена · " + e.message)
            if (plan.undo == null) backup.delete()
            throw e
        }
    }
}
