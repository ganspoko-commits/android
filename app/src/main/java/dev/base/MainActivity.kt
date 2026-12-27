package dev.base

import android.app.*
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.DocumentsContract
import android.net.Uri
import android.view.*
import android.webkit.WebView
import android.widget.*
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.eclipse.jgit.api.Git
import java.io.File
import java.net.URI
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val store by lazy { Store(filesDir) }
    private val wheels by lazy { Wheels(filesDir.resolve("packages")) }
    private val modules by lazy { Modules(filesDir.resolve("modules")) }
    private val prefs by lazy { getSharedPreferences("session", MODE_PRIVATE) }
    private lateinit var project: File
    private lateinit var path: EditText
    private lateinit var editor: EditText
    private lateinit var output: TextView
    private lateinit var pane: FrameLayout
    private var browser: WebView? = null
    private val worker = Executors.newSingleThreadExecutor()
    private var busy = false
    private val help = """projects · new NAME · use NAME · ls [DIR]
open PATH · save · run · git clone HTTPS_URL NAME
pkg install NAME[==VERSION] | FILE.whl
module install FILE.zip · module run ID · module use ID VERSION
pkg list · pkg use FILE.whl · export PATH · clear
tree · backup PATH · restore NAME
cp SRC DST · crc32 PATH"""

    private fun log(msg: String) = runOnUiThread { output.append("$msg\n") }

    private fun job(action: () -> Unit) {
        if (busy) { log("Дождитесь завершения операции"); return }
        busy = true
        worker.execute {
            try { action() }
            catch (e: Exception) { log(e.toString()) }
            finally { runOnUiThread { busy = false } }
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xff101620.toInt())
            setPadding(16, 0, 16, 0)
        }
        column.fitsSystemWindows = true
        setContentView(column)
        val bar = LinearLayout(this)
        column.addView(HorizontalScrollView(this).apply { addView(bar) })
        fun button(label: String, click: () -> Unit) {
            bar.addView(Button(this).apply {
                text = label
                isAllCaps = false
                setOnClickListener { click() }
            })
        }
        button("Base / Проекты") {
            val names = store.projects.list().orEmpty().sorted().toTypedArray()
            AlertDialog.Builder(this).setItems(names) { _, i -> command("use " + names[i]) }.show()
        }
        button("Импорт") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }, 1)
        }
        button("Сохранить") { command("save") }
        button("▶ Пуск") { command("run") }
        button("Редактор") { closePreview() }
        button("?") { log(help) }
        fun field(label: String) = EditText(this).apply {
            hint = label
            typeface = Typeface.MONOSPACE
            textSize = 15f
            setSingleLine()
        }
        path = field("Путь к файлу")
        column.addView(path)
        pane = FrameLayout(this)
        column.addView(pane, LinearLayout.LayoutParams(-1, 0, 3f))
        editor = field("Вставьте код").apply {
            setSingleLine(false)
            gravity = Gravity.TOP
            setHorizontallyScrolling(true)
            setBackgroundColor(0xff192331.toInt())
        }
        pane.addView(editor)
        val scroll = ScrollView(this)
        output = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            setTextColor(0xff81e7c2.toInt())
            setTextIsSelectable(true)
            addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> scroll.post { scroll.fullScroll(View.FOCUS_DOWN) } }
        }
        scroll.addView(output)
        column.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1.4f))
        val shell = field("$ help")
        shell.setOnEditorActionListener { _, _, event ->
            if (event == null || event.action == KeyEvent.ACTION_DOWN) {
                val line = shell.text.toString().trim()
                shell.setText("")
                command(line)
            }
            true
        }
        column.addView(shell)
        store.projects.resolve("local").mkdirs()
        project = store.projects.inside(prefs.getString("project","local")!!)
        if (!project.isDirectory) project = store.projects.resolve("local")
        log("Base · help — команды · ls — файлы")
        job { select(project, prefs.getString("path", null)) }
    }

    private fun select(folder: File, preferred: String? = null) {
        val info = runCatching { folder.describe() }.getOrElse { log(it.toString()); "Выберите файл" }
        val name = preferred ?: info.substringBefore('\n').takeUnless { it == "Выберите файл" } ?: "main.js"
        val file = folder.inside(name)
        val content = if (file.isFile) file.readText() else ""
        runOnUiThread {
            closePreview()
            project = folder
            path.setText(name)
            editor.setText(content)
            remember(folder, name)
            log("[${folder.name}] $info")
        }
    }

    private fun remember(folder: File, name: String) {
        prefs.edit().putString("project",folder.name).putString("path",name).apply()
    }

    private fun command(line: String) {
        val folder = project
        val arg = line.substringAfter(' ', "")
        val name = path.text.toString()
        log("$ $line")
        when (line.substringBefore(' ')) {
            "help" -> log(help)
            "clear" -> output.text = ""
            "projects" -> log(store.projects.list().orEmpty().joinToString())
            "new" -> job { select(store.create(arg) { it.resolve("main.js").createNewFile() }) }
            "use" -> job { select(store.projects.inside(arg).also { require(it.isDirectory && '/' !in arg) }) }
            "open" -> job { select(folder, arg) }
            "ls" -> job {
                val dir = if (arg.isBlank()) folder else folder.inside(arg)
                log(dir.listFiles().orEmpty().joinToString("\n") { it.name + if (it.isDirectory) "/" else "" })
            }
            "save", "run" -> {
                val code = editor.text.toString()
                job {
                    val file = folder.inside(name)
                    file.replaceFrom(code.byteInputStream())
                    remember(folder,name)
                    log("✓ $name")
                    if (line == "run") {
                        require(file.extension in sources) { "Откройте HTML, JS или Python" }
                        runOnUiThread {
                            closePreview()
                            if (file.extension == "py") confirmPython(folder, name)
                            else browser = preview(this,folder,name,::log).also { pane.addView(it) }
                        }
                    }
                }
            }
            "module" -> job {
                val value = arg.substringAfter(' ')
                when (arg.substringBefore(' ')) {
                    "install" -> folder.inside(value).inputStream().use { log(modules.install(it)) }
                    "use" -> log(modules.use(value.substringBefore(' '),value.substringAfter(' ')).name)
                    "run" -> {
                        val dir = modules.current(value)
                        val entry = dir.describe().substringBefore('\n')
                        runOnUiThread {
                            closePreview()
                            browser = preview(this,dir,entry,::log).also { pane.addView(it) }
                        }
                    }
                    else -> log(help)
                }
            }
            "pkg" -> job {
                log(when {
                    arg == "list" -> wheels.list()
                    arg.startsWith("use ") -> wheels.activate(arg.drop(4))
                    arg.startsWith("install ") -> wheels.install(arg.drop(8),folder)
                    else -> help
                })
            }
            "git" -> job {
                val parts = arg.split(" ")
                require(parts.size == 3 && parts[0] == "clone" && URI(parts[1]).scheme == "https")
                select(store.create(parts[2]) {
                    Git.cloneRepository().setURI(parts[1]).setDirectory(it).setTimeout(90).call().close()
                })
            }
            "crc32" -> job { log(NativeCore.checksum(folder.inside(arg))) }
            "cp" -> job {
                require(' ' in arg)
                log("Байт: " + NativeCore.duplicate(folder.inside(arg.substringBefore(' ')),
                    folder.inside(arg.substringAfter(' '))))
            }
            "tree" -> startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),3)
            "backup", "restore" -> job {
                val tree = Uri.parse(requireNotNull(prefs.getString("tree", null)) { "Сначала выполните tree" })
                val id = DocumentsContract.getTreeDocumentId(tree)
                val resolver = contentResolver
                if (line.startsWith("backup ")) {
                    val src = folder.inside(arg)
                    require(src.isFile)
                    val parent = DocumentsContract.buildDocumentUriUsingTree(tree,id)
                    val dst = requireNotNull(DocumentsContract.createDocument(resolver,parent,"application/octet-stream",src.name))
                    log("Байт: " + NativeCore.exportFile(resolver,src,dst))
                } else {
                    val target = folder.inside(arg)
                    require(!target.exists() && '/' !in arg)
                    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree,id)
                    val fields = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val key = resolver.query(children,fields,null,null,null)?.use { cursor ->
                        while (cursor.moveToNext()) if (cursor.getString(1) == arg) return@use cursor.getString(0)
                        null
                    }
                    val src = DocumentsContract.buildDocumentUriUsingTree(tree,requireNotNull(key))
                    log("Байт: " + NativeCore.importFile(resolver,src,target))
                }
            }
            "export" -> {
                prefs.edit().putString("export",arg).apply()
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    type = "application/octet-stream"
                    putExtra(Intent.EXTRA_TITLE,arg.substringAfterLast('/'))
                },2)
            }
            else -> log(help)
        }
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request,result,data)
        if (result != RESULT_OK) return
        val uri = data?.data ?: return
        val folder = project
        job {
            if (request == 3) {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                prefs.edit().putString("tree",uri.toString()).apply()
                log("Папка подключена")
                return@job
            }
            if (request == 2) {
                val src = folder.inside(prefs.getString("export","")!!)
                log("Байт: " + NativeCore.exportFile(contentResolver,src,uri))
                return@job
            }
            val name = contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: "import.bin"
            require('/' !in name)
            if (name.endsWith(".zip",true)) {
                var dir = store.create("zip-" + System.currentTimeMillis()) { stage ->
                    requireNotNull(contentResolver.openInputStream(uri)).use { unpack(it,stage) }
                }
                val child = dir.listFiles()?.singleOrNull()
                if (child != null && child.isDirectory) {
                    val target = store.projects.resolve(dir.name + "-root")
                    if (child.renameTo(target)) { dir.delete(); dir = target }
                }
                if (dir.resolve("manifest.json").isFile) {
                    val archiveName = dir.name + ".zip"
                    NativeCore.importFile(contentResolver,uri,dir.inside(archiveName))
                    log("Модуль: module install $archiveName")
                }
                select(dir)
            } else {
                val file = folder.inside(name)
                require(!file.exists()) { "Файл существует. Создайте проект через new NAME" }
                log("$name · ${NativeCore.importFile(contentResolver,uri,file)} байт")
                if (file.extension == "whl") log("pkg install $name")
            }
        }
    }

    private fun confirmPython(folder: File, name: String) {
        AlertDialog.Builder(this).setTitle("Доверяете коду и пакетам?")
            .setMessage("Python имеет доступ ко всем данным приложения и сети. Запускайте только проверенный код.")
            .setNegativeButton("Отмена",null).setPositiveButton("Запустить") { _,_ ->
                job {
                    if (!Python.isStarted()) Python.start(AndroidPlatform(applicationContext))
                    val out = filesDir.resolve("cache/python.log")
                    Python.getInstance().getModule("base_runner").callAttr("run",folder.path,name,wheels.root.path,out.path,applicationInfo.nativeLibraryDir)
                    out.forEachLine { log(it) }
                    log("Python завершён")
                }
            }.show()
    }

    private fun closePreview() {
        browser?.let { pane.removeView(it); it.destroy() }
        browser = null
    }

    override fun onDestroy() {
        closePreview()
        worker.shutdown()
        super.onDestroy()
    }
}
