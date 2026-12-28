package dev.base

import android.app.Service
import java.io.File
import android.content.Intent
import android.os.*
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlin.concurrent.thread

/** Private, single-run interpreter. The process has the application's UID. */
class PythonService : Service() {
    private var started = false
    private val endpoint = Messenger(Handler(Looper.getMainLooper()) { message ->
        val data = message.data
        @Suppress("DEPRECATION")
        val pipe = requireNotNull(data.getParcelable<ParcelFileDescriptor>("out"))
        @Suppress("DEPRECATION")
        val stdin = requireNotNull(data.getParcelable<ParcelFileDescriptor>("in"))
        if (started) {
            stdin.close()
            report(pipe, "Интерпретатор занят")
        } else {
            started = true
            thread(name = "python-script") {
                val status = try {
                    val name = data.getString("project")!!
                    val folder = if (File(name).isAbsolute) checkedFolder(name)
                        else filesDir.resolve("projects").inside(name)
                    val entry = data.getString("entry")!!
                    require(folder.inside(entry).isFile && entry.endsWith(".py"))
                    if (!Python.isStarted()) Python.start(AndroidPlatform(applicationContext))
                    val ok = Python.getInstance().getModule("base_runner").callAttr(
                        "run", folder.path, entry, environment(filesDir,folder).path,
                        pipe.fd, applicationInfo.nativeLibraryDir, cacheDir.resolve("lines").path, stdin.fd
                    ).toBoolean()
                    if (ok) "Python завершён" else "Ошибка выполнения Python"
                } catch (error: Throwable) {
                    "Ошибка Python: $error"
                }
                stdin.close()
                report(pipe, status)
            }
        }
        true
    })

    private fun report(pipe: ParcelFileDescriptor, message: String) {
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(pipe).use {
                it.write("\n$message\n".toByteArray())
            }
        } catch (_: java.io.IOException) {
            // The editor disconnected while stopping the interpreter.
        }
    }

    override fun onBind(intent: Intent) = endpoint.binder

    override fun onDestroy() {
        super.onDestroy()
        // Last client unbound. Discard native threads and all interpreter state.
        android.os.Process.killProcess(android.os.Process.myPid())
    }
}
