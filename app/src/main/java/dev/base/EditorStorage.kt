package dev.base

import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.concurrent.Executors

const val PAGE_BYTES = 65536L
const val PAGE_THRESHOLD = 1024L * 1024

data class EditorPage(val text:String,val index:Long,val last:Long)

/** Each UTF-8 character belongs to the page containing its first byte. */
fun File.page(index:Long):EditorPage = RandomAccessFile(this,"r").use { file ->
    val size = file.length()
    val last = (size-1).coerceAtLeast(0)/PAGE_BYTES
    val current = index.coerceIn(0,last)
    fun boundary(offset:Long):Long {
        file.seek(offset)
        var at = offset
        while (at < minOf(size,offset+3) && file.read() and 192 == 128) at++
        return at
    }
    val start = boundary(current*PAGE_BYTES)
    val end = boundary(minOf(size,(current+1)*PAGE_BYTES))
    val bytes = ByteArray((end-start).toInt())
    file.seek(start)
    file.readFully(bytes)
    EditorPage(String(bytes,Charsets.UTF_8),current,last)
}

private fun MessageDigest.hex() = digest().joinToString("") { "%02x".format(it) }

fun File.snapshot():Pair<String,String> {
    if (!exists()) return "" to "absent"
    val hash = MessageDigest.getInstance("SHA-256")
    val value = InputStreamReader(DigestInputStream(inputStream(),hash),Charsets.UTF_8.newDecoder()).use { it.readText() }
    return value to hash.hex()
}

fun File.diskRevision():String {
    if (!exists()) return "absent"
    val hash = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val bytes = ByteArray(65536)
        while (true) {
            val n = input.read(bytes)
            if (n < 0) break
            hash.update(bytes,0,n)
        }
    }
    return hash.hex()
}

fun File.atomicWrite(write:(OutputStream)->Unit, verify:()->Unit = {}) {
    parentFile!!.mkdirs()
    val tmp = File.createTempFile("save",null,parentFile)
    try {
        tmp.outputStream().buffered().use(write)
        verify()
        Files.move(tmp.toPath(),toPath(),ATOMIC_MOVE,REPLACE_EXISTING)
    } finally { tmp.delete() }
}

fun File.saveChecked(code:String,expected:String?):String {
    val digest = MessageDigest.getInstance("SHA-256")
    atomicWrite({ out -> java.security.DigestOutputStream(out,digest).bufferedWriter().use { it.write(code) } }) {
        require(expected == null || diskRevision() == expected) {
            "Файл изменён вне редактора. Правки остались в редакторе. Сохраните копию через «Меню → Сохранить файл как…»."
        }
    }
    return digest.hex()
}

data class Draft(val project:String,val opened:String,val path:String,val revision:String,val text:String)

// Serialize snapshots across Activity recreation. Store metadata and text in one atomic move.
object DraftStore {
    private val worker = Executors.newSingleThreadExecutor()
    fun put(file:File, value:Draft?, failure:(Exception)->Unit = {}) {
        worker.execute {
            try {
                if (value == null) file.delete()
                else file.atomicWrite({ stream ->
                    val out = DataOutputStream(stream)
                    out.writeUTF(value.project)
                    out.writeUTF(value.opened)
                    out.writeUTF(value.path)
                    out.writeUTF(value.revision)
                    out.bufferedWriter().use { it.write(value.text) }
                })
            } catch (e:Exception) { failure(e) }
        }
    }
    fun get(file:File,project:String,opened:String):Draft? = worker.submit<Draft?> {
        if (!file.isFile) return@submit null
        DataInputStream(file.inputStream().buffered()).use { input ->
            if (input.readUTF() != project || input.readUTF() != opened) null
            else Draft(project,opened,input.readUTF(),input.readUTF(),input.reader().readText())
        }
    }.get()
}
