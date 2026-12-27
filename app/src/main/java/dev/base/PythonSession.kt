package dev.base

import android.content.*
import android.os.*
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/** All session state except pipe reads is confined to the main thread. */
class PythonSession(
    private val context: Context,
    private val project: String,
    private val entry: String,
    private val output: (String) -> Unit,
    private val finished: (String) -> Unit
) : ServiceConnection {
    var onReady: ((PythonSession) -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    private var bound = false
    private var closed = false
    private var sent = false
    private var input: java.io.OutputStream? = null
    private val submissions = java.util.concurrent.Executors.newSingleThreadExecutor()

    fun respond(line: String): Boolean {
        val sink = input ?: return false
        submissions.execute {
            try {
                sink.write((line + "\n").toByteArray())
                sink.flush()
            } catch (_: java.io.IOException) { /* Script finished or stopped. */ }
        }
        return true
    }

    fun start() {
        try {
            bound = context.bindService(Intent(context, PythonService::class.java), this, Context.BIND_AUTO_CREATE)
            if (!bound) finish("Не удалось запустить Python")
        } catch (e: Exception) {
            finish(e.toString())
        }
    }

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        if (closed || sent) return
        sent = true
        try {
            val (read, write) = ParcelFileDescriptor.createPipe()
            val (stdin, sender) = ParcelFileDescriptor.createPipe()
            input = ParcelFileDescriptor.AutoCloseOutputStream(sender)
            try {
                stdin.use { write.use {
                    Messenger(binder).send(Message.obtain().apply {
                        data = Bundle().apply {
                            putString("project", project)
                            putString("entry", entry)
                            putParcelable("out", write)
                            putParcelable("in", stdin)
                        }
                    })
                } }
            } catch (e: Exception) {
                read.close()
                throw e
            }
            onReady?.invoke(this)
            thread(name = "python-output") {
                val status = try {
                    ParcelFileDescriptor.AutoCloseInputStream(read).reader(Charsets.UTF_8).use { stream ->
                        val buffer = CharArray(8192)
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            val text = String(buffer, 0, count)
                            // Backpressure keeps a fast script from flooding the UI message queue.
                            val delivered = CountDownLatch(1)
                            main.post {
                                try { if (!closed) output(text) } finally { delivered.countDown() }
                            }
                            delivered.await()
                        }
                    }
                    ""
                } catch (e: Exception) {
                    "Python: ${e.message}"
                }
                main.post { finish(status) }
            }
        } catch (e: Exception) {
            finish(e.toString())
        }
    }

    override fun onServiceDisconnected(name: ComponentName) = finish("Процесс Python прерван")
    override fun onBindingDied(name: ComponentName) = finish("Соединение с Python потеряно")
    override fun onNullBinding(name: ComponentName) = finish("Python недоступен")

    fun stop() = finish("Python остановлен")

    private fun finish(message: String) {
        if (closed) return
        closed = true
        if (bound) context.unbindService(this)
        submissions.shutdownNow()
        runCatching { input?.close() }
        input = null
        finished(message)
    }
}
