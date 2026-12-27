package dev.base

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor as Pfd
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

object NativeCore {
    init { System.loadLibrary("base_core") }

    private external fun copy(src: Int, dst: Int): Long
    private external fun crc32(src: Int): Long

    private external fun indexFile(src: Int, dst: Int): Long
    private external fun lineOffset(src: Int, idx: Int, line: Long): Long

    data class IndexedLine(val text: String, val cached: Boolean)

    fun indexed(file: File, cache: File, line: Long): IndexedLine {
        require(file.isFile && line >= 0)
        cache.mkdirs()
        val key = java.security.MessageDigest.getInstance("SHA-256")
            .digest(file.canonicalPath.toByteArray()).joinToString("") { "%02x".format(it) }
        val index = cache.resolve("$key.idx")
        return Pfd.open(file, Pfd.MODE_READ_ONLY).use { src ->
            fun lookup() = Pfd.open(index,Pfd.MODE_READ_ONLY).use { lineOffset(src.fd,it.fd,line) }
            var value = if (index.isFile) lookup() else -116L
            val hit = value != -116L // ESTALE from the native index validator.
            if (!hit) {
                val temp = File.createTempFile("idx",null,cache)
                try {
                    Pfd.open(temp,Pfd.MODE_WRITE_ONLY).use { checked(indexFile(src.fd,it.fd)) }
                    Files.move(temp.toPath(), index.toPath(), ATOMIC_MOVE)
                } finally { temp.delete() }
                value = lookup()
            }
            require(value != -34L) { "Нет строки $line" }
            checked(value)
            val text = if (line == 0L) "Строк: $value" else file.inputStream().use { stream ->
                stream.channel.position(value)
                stream.bufferedReader().readLine().orEmpty()
            }
            IndexedLine(text,hit)
        }
    }

    private fun checked(value: Long): Long {
        if (value < 0) throw IOException("Rust I/O errno ${-value}")
        return value
    }

    fun checksum(file: File): String = Pfd.open(file, Pfd.MODE_READ_ONLY).use {
        checked(crc32(it.fd)).toString(16).padStart(8, '0')
    }

    private fun receive(input: Pfd, target: File): Long {
        target.parentFile!!.mkdirs()
        val tmp = File.createTempFile("transfer", null, target.parentFile)
        try {
            val size = Pfd.open(tmp, Pfd.MODE_WRITE_ONLY).use { checked(copy(input.fd, it.fd)) }
            input.checkError()
            Files.move(tmp.toPath(), target.toPath(), ATOMIC_MOVE)
            return size
        } finally { tmp.delete() }
    }

    fun importFile(resolver: ContentResolver, uri: Uri, target: File): Long =
        requireNotNull(resolver.openFileDescriptor(uri, "r")).use { receive(it, target) }

    fun exportFile(resolver: ContentResolver, file: File, uri: Uri): Long =
        Pfd.open(file, Pfd.MODE_READ_ONLY).use { input ->
            requireNotNull(resolver.openFileDescriptor(uri, "wt")).use { out ->
                checked(copy(input.fd, out.fd))
            }
        }

    fun duplicate(file: File, target: File): Long {
        require(file.isFile && !target.exists())
        return Pfd.open(file, Pfd.MODE_READ_ONLY).use { receive(it, target) }
    }
}
