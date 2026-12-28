package dev.base

import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class GameSpec(val name:String, val id:String, val version:Int, val entry:String) {
    init {
        require(name.isNotBlank() && name.length <= 255 && name.none { it.isISOControl() }) { "Проверьте название приложения" }
        require(id.length <= 223 && id.matches(Regex("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+")) &&
            id !in setOf("dev.ganspoko.base","dev.ganspoko.base.stable")) { "Нужен уникальный ID наподобие com.studio.game" }
        require(version in 1..2100000000) { "Нужен целый номер версии от 1 до 2100000000" }
        require(entry.substringAfterLast('.') in listOf("html","htm","js","mjs")) { "Для APK выберите HTML или JS-модуль" }
    }
}

// Only edit the UTF-16 string pool and typed version marker in our own aapt2 template.
// Rebuild offsets instead of relying on the length or byte position of a package name.
fun GameSpec.manifest(template:ByteArray):ByteArray {
    val order = ByteOrder.LITTLE_ENDIAN
    val source = ByteBuffer.wrap(template).order(order)
    val pool = 8
    check(source.getInt(0) == 0x80003 && source.getInt(pool) == 0x1c0001)
    val end = pool + source.getInt(pool+4)
    val count = source.getInt(pool+8)
    check(source.getInt(pool+12) == 0 && source.getInt(pool+16) == 0)
    val data = pool + source.getInt(pool+20)
    val markers = mutableMapOf("BaseLabelMarker" to name,"dev.base.placeholder" to id,
        "BaseVersionMarker" to version.toString())
    val dest = ByteBuffer.allocate(template.size + 2*(id.length+name.length+16)).order(order)
    dest.put(template,0,data)
    for (i in 0 until count) {
        val slot = pool+28+4*i
        val start = data + source.getInt(slot)
        val len = source.getShort(start).toInt()
        val value = String(template,start+2,len*2,Charsets.UTF_16LE)
        val updated = markers.remove(value) ?: value
        dest.putInt(slot,dest.position()-data)
        dest.putShort(updated.length.toShort())
        dest.put(updated.toByteArray(Charsets.UTF_16LE))
        dest.putShort(0)
    }
    check(markers.isEmpty())
    while (dest.position()%4 != 0) dest.put(0)
    dest.putInt(pool+4,dest.position()-pool)
    val tail = dest.position()
    dest.put(template,end,template.size-end)
    dest.putInt(4,dest.position())
    val versionSlot = (tail until dest.position() step 4).single { dest.getInt(it) == 1000000007 }
    check(dest.getInt(versionSlot-4) == 0x10000008)
    dest.putInt(versionSlot,version)
    return dest.array().copyOf(dest.position())
}

data class GameFile(val path:String,val bytes:Long,val modified:Long)

private val excludedDirs = setOf("node_modules","__pycache__","venv")
private val excludedTypes = setOf("apk","aab","apks","idsig","dex","so","jar","class","py","pyc",
    "whl","keystore","jks","p12","pfx","pem","key","env","kdbx","zip","bak","sqlite","db")

fun gameFiles(root:File, spec:GameSpec):List<GameFile> {
    val deps = Dependencies(root)
    require(deps.python == null) { "Для экспорта нужен проект без Python-обработчика" }
    require(deps.missing.isEmpty()) { "Сначала установите зависимости через «Компоненты»" }
    val files = root.walkTopDown().onEnter {
        !Files.isSymbolicLink(it.toPath()) && (it == root || (!it.name.startsWith('.') && it.name !in excludedDirs))
    }.onFail { _,e -> throw e }.filter {
        !Files.isSymbolicLink(it.toPath()) && it.isFile && !it.name.startsWith('.') &&
            it.extension.lowercase() !in excludedTypes && it.name !in setOf("local.properties","gradle.properties")
    }.map {
        val path = it.relativeTo(root).invariantSeparatorsPath
        require('\\' !in path && path.none { c -> c.isISOControl() }) { "Недопустимый путь $path" }
        GameFile(path,it.length(),it.lastModified())
    }.sortedBy { it.path }.toList()
    require(files.any { it.path == spec.entry }) { "В проекте нет доступного файла " + spec.entry }
    return files
}

fun GameSpec.pack(root:File, files:List<GameFile>, output:File, asset:(String)->InputStream) {
    require(files.any { it.path == entry })
    ZipOutputStream(output.outputStream().buffered()).use { zip ->
        fun add(path:String,source:File? = null,write:()->Unit) {
            val item = ZipEntry(path)
            // Store large assets uncompressed so AssetManager can seek without inflating them.
            if (source != null && source.length() >= 1024L*1024) {
                val crc = java.util.zip.CRC32()
                source.inputStream().use { input ->
                    val bytes = ByteArray(65536)
                    while (true) {
                        val n = input.read(bytes)
                        if (n < 0) break
                        crc.update(bytes,0,n)
                    }
                }
                item.method = ZipEntry.STORED
                item.size = source.length()
                item.compressedSize = item.size
                item.crc = crc.value
            }
            zip.putNextEntry(item)
            write()
            zip.closeEntry()
        }
        add("AndroidManifest.xml") { zip.write(manifest(asset("manifest.bin").use { it.readBytes() })) }
        add("classes.dex") { asset("code.bin").use { it.copyTo(zip) } }
        add("assets/start.bin") { DataOutputStream(zip).writeUTF(entry) }
        add("assets/wasm.js") { asset("wasm.js").use { it.copyTo(zip) } }
        add("assets/resources.js") { asset("resources.js").use { it.copyTo(zip) } }
        for (f in files) {
            val file = root.inside(f.path)
            require(file.isFile && file.lastModified() == f.modified && file.length() == f.bytes) {
                "Изменился файл " + f.path + ". Повторите экспорт"
            }
            add("assets/site/" + f.path,file) {
                val n = file.inputStream().use { it.copyTo(zip,65536) }
                require(n == f.bytes && file.lastModified() == f.modified) { "Файл изменился · " + f.path }
            }
        }
    }
}
