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
