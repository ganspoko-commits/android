package dev.base

import android.app.*
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.provider.OpenableColumns
import android.provider.DocumentsContract
import android.net.Uri
import android.view.*
import android.webkit.WebView
import android.widget.*
import org.eclipse.jgit.api.Git
import java.io.File
import java.net.URI
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val store by lazy { Store(filesDir.canonicalFile) }
    private val packages by lazy { Packages(this) }
    private val modules by lazy { Modules(filesDir.resolve("modules")) }
    private val prefs by lazy { getSharedPreferences("session", MODE_PRIVATE) }
    private lateinit var project: File
    private lateinit var path: EditText
    private lateinit var editor: CodeEditor
    private lateinit var tabs: EditorTabs
    private val indexes by lazy { cacheDir.resolve("lines") }
    private var query = ""
    private lateinit var output: TextView
    private lateinit var pane: FrameLayout
    private var gpuView: GpuView? = null
    private val gpuModes = arrayOf("Авто · Vulkan → OpenGL ES","Vulkan","OpenGL ES")
    private var browser: WebView? = null
    private var fullScreen = false
    private lateinit var console: ScrollView
    private lateinit var terminal: LinearLayout
    private lateinit var consoleButton: Button
    private var consoleShown = true
    private val history = mutableListOf<String>()
    private lateinit var column: LinearLayout
    private val worker = Executors.newSingleThreadExecutor()
    private var approval: RunApproval? = null
    private var approvalEpoch = 0L
    private var bridge: ProjectBridge? = null
    private var python: PythonSession? = null
    private lateinit var runButton: Button
    private var busy = false
    private var opened = ""
    private var original = ""
    private lateinit var header: TextView
    private lateinit var progress: ProgressBar
    private lateinit var shell: EditText
    private val legacyDraft by lazy { filesDir.resolve("editor/draft") }
    private val draft by lazy { filesDir.resolve("editor/session.bin") }
    private var revision = "absent"
    private var currentPage:EditorPage? = null
    private lateinit var pageButton:Button
    private var typing:android.text.method.KeyListener? = null
    private val journal by lazy { TerminalBuffer(output) }

    private fun dirty() = currentPage == null && opened.isNotEmpty() &&
        (opened != path.text.toString() || !android.text.TextUtils.equals(original,editor.text))

    private fun switch(action: () -> Unit) {
        if (!dirty()) return action()
        AlertDialog.Builder(this).setTitle("Оставить изменения?")
            .setMessage("При переходе без сохранения правки будут потеряны.")
            .setPositiveButton("Сохранить") { _,_ -> saveThen(action) }
            .setNeutralButton("Без сохранения") { _,_ -> action() }
            .setNegativeButton("Отмена",null).show()
    }

    private fun saveThen(next: () -> Unit) {
        if (currentPage != null) { toast("Для редактирования нажмите «Стр.»"); return }
        val expected = revision
        val same = path.text.toString() == opened
        var nextRevision = expected
        val folder = project
        val name = path.text.toString()
        val code = editor.text.toString()
        val save = { overwrite:Boolean ->
            job(lockEditor=true,after = {
                    tabs.select(folder.projectKey(filesDir),name,editor.selectionStart)
                    editor.languageFor(name)
                    original = code
                    opened = name
                    legacyDraft.delete()
                    revision = nextRevision
                    if (!dirty()) DraftStore.put(draft,null)
                    log("✓ $name")
                    if (!dirty()) next()
            }) {
                val target = folder.inside(name)
                nextRevision = target.saveChecked(code,if (same) expected else if (overwrite) null else "absent")
                remember(folder,name)
            }
        }
        val destination = runCatching { folder.inside(name) }.getOrElse { log("Проверьте путь"); return }
        if (name != opened && destination.exists()) {
            AlertDialog.Builder(this).setTitle("Заменить $name?")
                .setPositiveButton("Заменить") { _,_ -> save(true) }.setNegativeButton("Отмена",null).show()
        } else save(false)
    }

    private fun search() {
        closePreview()
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32,0,32,0) }
        val term = EditText(this).apply { hint = "Найти"; setSingleLine(); setText(query); selectAll() }
        val replacement = EditText(this).apply { hint = "Заменить на"; setSingleLine() }
        val status = TextView(this)
        form.addView(term)
        form.addView(replacement)
        form.addView(status)
        val dialog = AlertDialog.Builder(this).setTitle("Поиск с учётом регистра").setView(form)
            .setPositiveButton("Найти",null).setNeutralButton("Заменить все",null)
            .setNegativeButton("Закрыть",null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                query = term.text.toString()
                if (editor.findNext(query)) dialog.dismiss() else status.text = "Совпадений нет"
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                query = term.text.toString()
                if (currentPage != null || busy) { toast("Редактирование недоступно"); return@setOnClickListener }
                if (query.isNotEmpty() && editor.text.contains(query)) {
                    val updated = editor.text.toString().replace(query,replacement.text.toString())
                    editor.text.replace(0,editor.length(),updated)
                    dialog.dismiss()
                } else status.text = "Совпадений нет"
            }
        }
        dialog.show()
    }

    private fun showConsole(visible: Boolean) {
        consoleShown = visible
        consoleButton.text = if (visible) "Скрыть ▾" else "Терминал"
        console.visibility = if (visible) View.VISIBLE else View.GONE
        terminal.visibility = console.visibility
    }

    private fun graphics(model: String = "") {
        if (model.isNotEmpty()) {
            val file = runCatching { project.inside(model) }.getOrNull()
            if (file == null || !file.isFile || file.extension.lowercase() !in modelTypes) {
                showConsole(true)
                log("Укажите файл .glb или .gltf в проекте")
                return
            }
        }
        closePreview()
        browser = preview(this,project,model,::log,graphics = true).also { pane.addView(it) }
        expandPreview()
    }

    private fun nativePreview(folder: File, entry: String) {
        var source = ""
        var vertices = 3
        var instances = 1
        val backend = prefs.getInt("gpuBackend",0)
        job(after = {
            if (project != folder || dirty()) return@job
            showConsole(true)
            log("wgpu · $entry · ${gpuModes[backend]} · $vertices × $instances")
            val view = GpuView(this,source,backend,vertices,instances) { current, message ->
                if (gpuView === current) {
                    if (message.startsWith("OK ")) {
                        log("wgpu ✓ ${message.drop(3)}")
                    } else {
                        closePreview()
                        showConsole(true)
                        val line = Regex(":(\\d+):\\d+").find(message)?.groupValues?.get(1) ?: "1"
                        log("[ERROR] $entry:$line · $message")
                        log("Проверьте WGSL или смените режим в 3D / GPU. WebGL 2 доступен отдельно.")
                    }
                }
            }
            gpuView = view
            pane.addView(view)
        }) {
            val config = folder.inside("base.json")
            if (config.isFile) {
                val gpu = org.json.JSONObject(config.readText()).optJSONObject("gpu")
                vertices = gpu?.optInt("vertices",3) ?: 3
                instances = gpu?.optInt("instances",1) ?: 1
            }
            require(vertices > 0 && vertices % 3 == 0 && instances > 0) {
                "base.json · vertices должно быть кратно 3, instances должно быть положительным"
            }
            source = folder.inside(entry).readText()
        }
    }

    private fun backendMenu() {
        AlertDialog.Builder(this).setTitle("wgpu · со следующего запуска")
            .setSingleChoiceItems(gpuModes,prefs.getInt("gpuBackend",0)) { dialog,index ->
                prefs.edit().putInt("gpuBackend",index).apply()
                dialog.dismiss()
                log("wgpu · ${gpuModes[index]}")
            }.show()
    }

    private fun graphicsMenu() {
        AlertDialog.Builder(this).setTitle("Графика и библиотеки")
            .setItems(arrayOf("Диагностика WebGL 2","Открыть GLB / glTF в файлах",
                "Добавить Three.js r180 в проект","Новый проект WebGL 2",
                "Новый проект wgpu · WGSL","Режим wgpu · " + gpuModes[prefs.getInt("gpuBackend",0)])) { _, i ->
                when (i) {
                    0 -> command("gpu")
                    1 -> browse()
                    2 -> command("js install three")
                    3 -> promptName("Имя проекта","WebGL") { command("webgl $it") }
                    4 -> promptName("Имя проекта","Native3D") { command("wgpu $it") }
                    5 -> backendMenu()
                }
            }.show()
    }

    private fun runDetected() {
        if (currentPage != null) { command("run"); return }
        val name = path.text.toString()
        val detected = if (original.isBlank() && name == opened) detectLanguage(editor.text.toString()) else null
        if (detected == null || detected == name.substringAfterLast('.') || busy) {
            command("run")
            return
        }
        val suggested = name.substringBeforeLast('.') + "." + detected
        AlertDialog.Builder(this).setTitle("Открыть как $suggested?")
            .setMessage("По коду определён другой тип файла.")
            .setNegativeButton("Отмена",null)
            .setNeutralButton("Оставить $name") { _,_ -> command("run") }
            .setPositiveButton("Использовать") { _,_ -> path.setText(suggested); command("run") }.show()
    }

    private fun showAsset(file: File) {
        var decoded:android.graphics.Bitmap? = null
        job(after = { displayAsset(file,decoded) }) { decoded = file.thumbnail() }
    }

    private fun displayAsset(file:File,image:android.graphics.Bitmap?) {
        if (image == null) { log("Не удалось открыть изображение"); return }
        val picture = ImageView(this).apply {
            setImageBitmap(image)
            adjustViewBounds = true
        }
        AlertDialog.Builder(this).setTitle(file.name).setView(picture)
            .setPositiveButton("Закрыть",null)
            .setNeutralButton("Путь") { _,_ ->
                val relative = file.relativeTo(project).invariantSeparatorsPath
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("asset",relative))
            }.show()
    }


    private fun openAsset(file: File) {
        val relative = file.relativeTo(project).invariantSeparatorsPath
        when (file.extension.lowercase()) {
            in modelTypes -> graphics(relative)
            in imageTypes -> showAsset(file)
            "zip","whl","wasm","bin","so","apk","mp3","ogg","wav","mp4","ttf","m4a","flac","aac",
            "pdf","woff","woff2","ktx2","fbx","otf","dex","jar","webm","gz" -> assetInfo(project,file)
            else -> command("open $relative")
        }
    }

    private fun jump(hit: Location, length: Int = 0) {
        fun position() {
            if (currentPage != null) { command("line " + hit.line + " " + opened); return }
            closePreview()
            val code = editor.text
            var start = 0
            repeat(hit.line - 1) {
                val end = code.indexOf('\n',start)
                if (end < 0) { log("Строка изменилась"); return }
                start = end + 1
            }
            val at = (start + hit.column).coerceIn(0,code.length)
            editor.requestFocus()
            editor.setSelection(at,(at+length).coerceAtMost(code.length))
            editor.hideSuggestions()
            editor.post { editor.bringPointIntoView(at) }
        }
        if (opened == hit.path) position()
        else switch {
            val root = project
            job(lockEditor=true,after = { if (opened == hit.path) position() }) {
                require(root.inside(hit.path).isFile)
                select(root,hit.path)
            }
        }
    }

    private fun projectQuery() {
        promptName("Поиск по проекту",query) { if (it.isNotBlank()) command("grep $it") }
    }

    private fun results(search: ProjectSearch, term: String) {
        var hits = emptyList<Location>()
        job(after = {
            if (hits.isEmpty()) {
                Toast.makeText(this,"Больше совпадений нет",Toast.LENGTH_SHORT).show()
            } else {
                val dialog = AlertDialog.Builder(this).setTitle("По проекту · $term")
                    .setItems(hits.map { it.toString() }.toTypedArray()) { _,i -> jump(hits[i],term.length) }
                    .setNegativeButton("Закрыть",null)
                if (search.more) dialog.setPositiveButton("Ещё") { _,_ -> results(search,term) }
                dialog.show()
            }
        }) { hits = search.page() }
    }

    private fun problems() {
        val snapshot = journal.current()
        val root = project
        var hits = emptyList<Location>()
        job(after = {
            val dialog = AlertDialog.Builder(this).setTitle("Ошибки и предупреждения · ${root.name}")
                .setNegativeButton("Закрыть",null)
                .setNeutralButton("Копировать журнал") { _,_ ->
                    getSystemService(android.content.ClipboardManager::class.java)
                        .setPrimaryClip(android.content.ClipData.newPlainText("Base",snapshot))
                }
            if (hits.isEmpty()) dialog.setMessage("В журнале нет ссылок на строки проекта")
            else dialog.setItems(hits.map { it.toString() }.toTypedArray()) { _,i -> jump(hits[i]) }
            dialog.show()
        }) { hits = locations(root,snapshot) }
    }

    val access by lazy { DeviceAccess(this) }

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code,names,results)
        access.result(code)
    }

    private fun pickFile() = switch {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        },1)
    }

    private fun afterSaving(next: () -> Unit) {
        if (busy) { toast("Сначала завершите текущую операцию"); return }
        if (!dirty()) next()
        else AlertDialog.Builder(this).setTitle("Сохранить изменения?")
            .setMessage(path.text).setNegativeButton("Отмена",null)
            .setPositiveButton("Сохранить") { _,_ -> saveThen(next) }.show()
    }

    private fun toast(value:String) = Toast.makeText(this,value,Toast.LENGTH_LONG).show()

    private fun permissions() {
        val tree = prefs.getString("tree",null)?.let { Uri.parse(it) }
        val grant = contentResolver.persistedUriPermissions.firstOrNull { it.uri == tree }
        val folder = grant?.let { DocumentsContract.getTreeDocumentId(it.uri) }
        access.panel(folder, { command("tree") }, {
            if (grant != null) {
                val flags = (if (grant.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                    (if (grant.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                runCatching { contentResolver.releasePersistableUriPermission(grant.uri,flags) }
                    .onFailure { toast(it.toString()); return@panel }
                prefs.edit().remove("tree").apply()
                toast("Папка отключена")
            }
        }, { afterSaving {
            job(after = { toast("Копия сохранена · $folder") }) {
                requireNotNull(tree)
                val parent = DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree))
                val out = requireNotNull(DocumentsContract.createDocument(contentResolver,parent,
                    "application/zip","${project.name}-${System.currentTimeMillis()}.zip"))
                requireNotNull(contentResolver.openOutputStream(out)).use { exportProject(project,it) }
            }
        } },::pickFile)
    }

    private fun deviceFiles() {
        val menu = Actions(this,"Файлы телефона",if (access.filesAllowed())
            "Доступ на чтение и запись включён. Откройте папку проекта или выберите файл для импорта."
            else "Android ограничивает доступ. Разрешите работу с общими папками или выберите отдельный файл.")
        if (!access.filesAllowed()) menu.item("Разрешить доступ к файлам","Открыть настройки Android",access::files)
        else for ((name,dir) in listOf("Загрузки" to "Download","Документы" to "Documents",
                "Изображения" to "Pictures","Память устройства" to "")) {
            menu.item(name,dir.ifEmpty { "Все доступные папки" }) {
                val folder = primaryStorage().resolve(dir)
                if (folder.isDirectory) deviceFolder(folder)
                else promptCreate(primaryStorage(),dir)
            }
        }
        menu.item("Выбрать файл через Android","Загрузить ZIP, код или ресурс из другого приложения",::pickFile)
        menu.item("Права приложения","Папка копий, медиа, камера, микрофон",::permissions)
        menu.show()
    }

    private fun promptCreate(parent:File, initial:String = "") {
        promptName("Создать папку в ${parent.name}",initial) { name ->
            var destination = parent
            job(after = { deviceFolder(destination) }) {
                require('/' !in name)
                destination = parent.inside(name)
                require(destination.mkdir()) { "Не удалось создать папку. Проверьте имя и права" }
            }
        }
    }

    private fun deviceFolder(dir: File) {
        val root = primaryStorage()
        val isRoot = dir == root
        var entries = emptyList<File>()
        job(after = {
            val options = mutableListOf("＋  Создать папку","Сохранить копию проекта сюда")
            if (!isRoot) options.addAll(listOf("Открыть эту папку как проект","↑  На уровень выше"))
            val labels = options + entries.map { if (it.isDirectory) "▸  ${it.name}/" else it.name }
            AlertDialog.Builder(this).setTitle("Телефон / " + dir.relativeTo(root).path)
                .setItems(labels.toTypedArray()) { _, i ->
                    when {
                        i == 0 -> promptCreate(dir)
                        i == 1 -> afterSaving {
                            promptName("Имя новой папки с копией",project.name) { name ->
                                var copy = dir
                                job(after = {
                                    AlertDialog.Builder(this).setTitle("Копия готова").setMessage(copy.path)
                                        .setPositiveButton("Работать в копии") { _,_ -> openDeviceProject(copy) }
                                        .setNegativeButton("Остаться",null).show()
                                }) { copy = folderCopy(project,dir,name) }
                            }
                        }
                        !isRoot && i == 2 -> openDeviceProject(dir)
                        !isRoot && i == 3 -> deviceFolder(dir.parentFile!!)
                        else -> {
                            val file = entries[i-options.size]
                            if (file.isDirectory) deviceFolder(file) else importDeviceFile(file)
                        }
                    }
                }.setNegativeButton("Закрыть",null).show()
        }) {
            require(access.filesAllowed() && dir.canonicalFile.toPath().startsWith(root.toPath()) && dir.canRead()) {
                "Нет доступа к ${dir.path}"
            }
            entries = dir.visibleChildren()
        }
    }

    private fun openDeviceProject(folder:File) {
        AlertDialog.Builder(this).setTitle("Работать прямо в этой папке?")
            .setMessage("${folder.path}\n\nИзменения будут записываться сюда. Код проекта сможет читать файлы этой папки. Выбирайте отдельную папку проекта.")
            .setNegativeButton("Отмена",null)
            .setPositiveButton("Открыть") { _,_ -> switch { job(lockEditor=true) { select(checkedFolder(folder.path)) } } }.show()
    }

    private fun importDeviceFile(file:File) {
        val archive = file.extension.equals("zip",true)
        AlertDialog.Builder(this).setTitle(file.name)
            .setMessage(if (archive) "Распаковать как новый проект внутри Base?" else "Скопировать в проект ${project.name}?")
            .setNegativeButton("Отмена",null)
            .setPositiveButton("Импорт") { _,_ -> switch {
                job(lockEditor=true,after = { toast("Импортировано · ${file.name}") }) {
                    if (archive) file.inputStream().use { select(store.importProject(it)) }
                    else {
                        val dest = project.inside(file.name)
                        NativeCore.duplicate(file,dest)
                        if (dest.extension in sources) select(project,dest.name)
                    }
                }
            } }.show()
    }

    private fun projectsMenu() {
        val root = project
        val public = !root.isInternalProject(filesDir)
        val menu = Actions(this,"Проекты",if (public) "Рабочая папка · ${root.path}"
            else "Открыт ${root.name} · внутри Base. Для доступа из других приложений сохраните копию на телефон.")
        menu.item("Создать проект","Python, JavaScript, HTML или 3D",::newProject)
        menu.item("Открыть папку телефона","Загрузки, документы, изображения и создание папок",::deviceFiles)
        menu.item("Импорт файла или ZIP","Файл попадёт в ${root.name}. Из ZIP получится отдельный проект.",::pickFile)
        menu.item("Экспорт APK","Создать автономное Android-приложение",::exportApk)
        menu.item("Экспорт проекта в ZIP","Выбрать место для сохранения через Android") { command("zip") }
        val recent = prefs.getString("recentFolder",null)
        if (recent != null && access.filesAllowed() && File(recent).isDirectory && recent != root.path)
            menu.item("Последняя папка телефона",recent) { openDeviceProject(File(recent)) }
        menu.section("Внутри Base")
        store.projects.listFiles().orEmpty().filter { it.isDirectory }.sortedByDescending { it.lastModified() }
            .forEach { dir ->
                menu.item(dir.name,if (dir == root) "Открыт сейчас" else "Открыть в редакторе") {
                    if (dir != root) command("use " + dir.name)
                }
            }
        menu.show()
    }

    private fun workspaceMenu() {
        val menu = Actions(this,"Инструменты","Проект · ${project.name}   /   Файл · ${path.text}")
        menu.item("Запустить проект","Сохранить правки и открыть точку входа") { command("restart") }
        menu.item("Память и файлы","Монитор, размер проекта и очистка кеша",::diagnostics)
        menu.item("Найти в проекте","Поиск текста во всех исходниках",::projectQuery)
        menu.item("Ошибки и предупреждения","Перейти к строке из журнала") { command("errors") }
        menu.item("Перейти к строке","В текущем файле") { promptName("Строка","1") { command("goto $it") } }
        menu.section("Файлы")
        menu.item("Папка проекта","Создать файл, папку или импортировать ресурс") { browse() }
        menu.item("Ресурсы","Открыть assets для моделей, текстур и звуков") {
            runCatching { browse(project.inside("assets").apply { mkdirs() }) }.onFailure { toast(it.toString()) }
        }
        menu.item("Сохранить файл как…","Выбрать новое имя внутри проекта") {
            if (currentPage != null) pageMenu() else promptName("Путь относительно проекта",path.text.toString()) { path.setText(it); command("save") }
        }
        menu.item("Экспорт текущего файла","Сохранить в выбранном месте телефона") {
            afterSaving { command("export " + opened) }
        }
        menu.item("Экспорт APK","Создать автономное Android-приложение",::exportApk)
        menu.item("Экспорт проекта в ZIP","Архив с кодом и ресурсами") { command("zip") }
        menu.section("Среда разработки")
        menu.item("История JSON","Просмотреть и отменить последнее обновление") { updatePreview(null) }
        menu.item("Компоненты","Зависимости и модули",::components)
        menu.item("Настройки","Доступ и графика",::settings)
        menu.item("3D / GPU","Модели, WebGL, Three.js, Vulkan и OpenGL ES",::graphicsMenu)
        menu.item("Зависимости","Проверить и установить недостающие библиотеки") { command("deps sync") }
        menu.item("Пакеты","Показать библиотеки в терминале") { command("deps list") }
        menu.item("Модули","Установить или запустить веб-модуль",::moduleMenu)
        menu.item("Разрешения","Доступ к устройству и файлам",::permissions)
        menu.item("Сбросить доверие Python","Запрашивать разрешение при следующем запуске") {
            command("trust reset"); toast("Доверие сброшено")
        }
        menu.item("Команды терминала","Справочник команд Base") {
            AlertDialog.Builder(this).setTitle("Команды").setMessage(help).setPositiveButton("Закрыть",null).show()
        }
        menu.item("Очистить журнал","Файлы останутся на месте") { command("clear") }
        menu.show()
    }

    private fun browse(dir: File = project) {
        val files = dir.visibleChildren()
        val parent = dir != project
        val items = (if (parent) listOf("↑  Наверх") else emptyList()) +
            files.map { if (it.isDirectory) "▸  ${it.name}/" else it.name }
        val dialog = AlertDialog.Builder(this).setTitle(dir.name + " · удерживайте для действий")
            .setItems(items.toTypedArray()) { _, i ->
                if (parent && i == 0) browse(dir.parentFile!!)
                else {
                    val file = files[if (parent) i-1 else i]
                    if (file.isDirectory) browse(file)
                    else openAsset(file)
                }
            }.setPositiveButton("+ Файл") { _,_ ->
                val field = EditText(this).apply { hint = "main.py"; setSingleLine() }
                AlertDialog.Builder(this).setTitle("Новый файл").setView(field)
                    .setPositiveButton("Создать") { _,_ ->
                        val filename = field.text.toString()
                        switch { job(lockEditor=true) {
                            val file = dir.inside(filename)
                            file.parentFile!!.mkdirs()
                            require(file.createNewFile()) { "Файл существует" }
                            select(project,file.relativeTo(project).path)
                        } }
                    }.show()
            }.setNegativeButton("+ Папка") { _,_ ->
                promptName("Новая папка","") { name ->
                    job(after = { browse(dir) }) { require(dir.inside(name).mkdirs()) }
                }
            }.setNeutralButton("Импорт") { _,_ ->
                prefs.edit().putString("assetDir",dir.relativeTo(project).invariantSeparatorsPath).apply()
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                },6)
            }.show()
        dialog.listView.setOnItemLongClickListener { _, _, i, _ ->
            val file = files.getOrNull(if (parent) i-1 else i) ?: return@setOnItemLongClickListener false
            dialog.dismiss()
            fileTools(project,file,opened) { action ->
                job(after = { tabs.forget(file.relativeTo(project).invariantSeparatorsPath); browse(dir) }) { action() }
            }
            true
        }
    }

    private fun newProject() {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40,12,40,12) }
        val field = EditText(this).apply { hint = "Имя проекта"; setSingleLine() }
        val options = listOf("Python · main.py", "JavaScript · main.js", "Веб-страница · index.html", "3D · Three.js", "Нативная графика · WGSL", "Физика 2D · Rapier", "Физика 3D · Rapier + Three.js")
        val type = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,options)
        }
        form.addView(field)
        form.addView(type)
        AlertDialog.Builder(this).setTitle("Новый проект").setView(form)
            .setNegativeButton("Отмена",null).setPositiveButton("Создать") { _,_ ->
                val name = field.text.toString().trim()
                val entry = options[type.selectedItemPosition].substringAfter(" · ")
                if (type.selectedItemPosition == 5) command("physics 2d $name")
                else if (type.selectedItemPosition == 6) command("physics 3d $name")
                else if (type.selectedItemPosition == 4) command("wgpu $name")
                else if (type.selectedItemPosition == 3) command("webgl $name")
                else switch { job(lockEditor=true) { select(store.create(name) { it.resolve(entry).createNewFile() }) } }
            }.show()
    }

    private fun syncPackages(folder: File, runEntry: String? = null) {
        val entry = runEntry ?: path.text.toString()
        var analysis: Analysis? = null
        fun proceed() {
            if (runEntry != null && !dirty() && project == folder && path.text.toString() == entry)
                confirmPython(folder, entry)
        }
        job(after = {
            val result = analysis
            if (result == null || (result.missing.isEmpty() && runEntry != null)) {
                if (result == null && runEntry != null) {
                    AlertDialog.Builder(this).setTitle("Не удалось проверить зависимости")
                        .setNegativeButton("Отмена",null)
                        .setPositiveButton("Продолжить") { _,_ -> proceed() }.show()
                } else proceed()
            } else {
                val dialog = AlertDialog.Builder(this).setTitle("Зависимости · ${folder.name}")
                    .setMessage(result.missing.joinToString("\n") +
                        "\n\nУстановить зависимости проекта и библиотек? Локальные wheel берутся из wheels/.")
                    .setPositiveButton("PyPI") { _,_ ->
                        job(after = { proceed() }) { log(packages.manage(folder,"sync",online=true)) }
                    }
                    .setNeutralButton("Офлайн") { _,_ ->
                        job(after = { proceed() }) { log(packages.manage(folder,"sync")) }
                    }
                    .setNegativeButton("Отмена",null)
                dialog.show()
            }
        }) {
            try {
                analysis = packages.check(folder,entry)
                analysis?.summary()?.takeIf { it.isNotBlank() }?.let { log(it) }
            } catch (e: Exception) { log(e.toString()) }
        }
    }

    private fun dependencies(folder: File, entry: String, run: Boolean = false, offline: Boolean = false) {
        lateinit var plan: Dependencies
        var missing = emptyList<Library>()
        var wheels = emptyList<String>()
        fun proceed() {
            if (!run) {
                showConsole(true)
                log("Зависимости готовы")
                return
            }
            if (dirty() || project != folder || path.text.toString() != entry) return
            val script = plan.python
            if (script == null) {
                browser = preview(this,folder,entry,::log).also { pane.addView(it) }
                return
            }
            AlertDialog.Builder(this).setTitle("Разрешить Python и веб-проект?")
                .setMessage("${folder.name}/$entry ↔ $script\nPython получает все права Base, включая доступ к разрешённым файлам телефона, камере, микрофону и сети. Веб-код сможет вызывать функции обработчика. Разрешайте только доверенным проектам.")
                .setNegativeButton("Отмена",null)
                .setPositiveButton("Подключить") { _,_ ->
                    if (!busy && project == folder && !dirty()) {
                        val channel = ProjectBridge(::log)
                        bridge = channel
                        browser = preview(this,folder,entry,::log,bridge=channel).also { pane.addView(it) }
                        startPython(folder,script,channel)
                    }
                }.show()
        }
        fun install(online: Boolean) {
            job(after = { proceed() }) {
                require(online || missing.none { it.remote }) { "Для CDN требуется разрешение на загрузку" }
                missing.forEach { lib ->
                    lib.install(folder,online) { installBuiltin(folder,it) }
                    log("✓ ${lib.label}")
                }
                if (wheels.isNotEmpty()) log(packages.manage(folder,"sync",online=online))
            }
        }
        job(after = {
            if (missing.isEmpty() && wheels.isEmpty()) proceed()
            else if (offline) install(false)
            else {
                val dialog = AlertDialog.Builder(this).setTitle("Зависимости · ${folder.name}")
                    .setMessage((missing.map { it.label + "\n" + it.source.ifEmpty { "Встроено в APK" } } +
                        wheels.map { "Python · $it" }).joinToString("\n"))
                    .setNegativeButton("Отмена",null)
                if (missing.none { it.remote }) dialog.setNeutralButton("Офлайн") { _,_ -> install(false) }
                if (wheels.isNotEmpty() || missing.any { it.remote })
                    dialog.setPositiveButton("Загрузить из сети") { _,_ -> install(true) }
                dialog.show()
            }
        }) {
            plan = Dependencies(folder)
            missing = plan.missing
            if (!run || plan.python != null)
                wheels = packages.check(folder,plan.python ?: entry).missing
        }
    }

    private fun launchEntry(folder: File, name: String) {
        closePreview()
        editor.hideSuggestions()
        when (name.substringAfterLast('.')) {
            "py" -> syncPackages(folder, name)
            "wgsl" -> nativePreview(folder,name)
            in sources -> dependencies(folder,name,run=true)
            else -> log("Откройте WGSL, HTML, JS или Python")
        }
    }

    private val help = """access · storage · folder PATH
grep TEXT · errors · restart
deps sync · deps sync --offline · deps list · deps check
wgpu NAME · backend auto|vulkan|gles
gpu · model PATH · webgl NAME · history
physics 2d NAME · physics 3d NAME
js list · js install three | rapier2d | rapier3d
projects · new NAME · use NAME · ls [DIR]
open PATH · save · run · stop · trust reset
git clone HTTPS_URL NAME
pkg install NAME[==VERSION] | FILE.whl
module list · module install FILE.zip · module run ID
module play ID · module use ID VERSION · fullscreen
pkg sync [--offline] · pkg check · pkg list · pkg freeze
pkg use FILE.whl · pkg remove NAME · pkg migrate · export PATH · clear
inspect · start · run PATH · pwd · mkdir DIR · cat PATH
tree · backup PATH · restore NAME
cp SRC DST · crc32 PATH · apk · zip · unzip FILE.zip
find TEXT · next · goto N · lines PATH · line N PATH
memory · memory on · memory off · disk
cache info · cache clear"""

    private fun log(msg: String) = journal.append("$msg\n")

    private fun job(after: () -> Unit = {}, lockEditor:Boolean = false, action: () -> Unit) {
        if (busy) { log("Дождитесь завершения операции"); return }
        busy = true
        if (lockEditor) editor.isEnabled = false
        progress.visibility = View.VISIBLE
        worker.execute {
            val result = runCatching { action() }
            runOnUiThread {
                busy = false
                if (!isDestroyed) {
                    if (lockEditor) editor.isEnabled = true
                    progress.visibility = View.INVISIBLE
                    result.fold({ after() }, { showConsole(true); log(it.toString()) })
                }
            }
        }
    }

    private lateinit var frame:FrameLayout
    private var dashboard:View? = null

    private fun showEditor() {
        dashboard?.let { frame.removeView(it) }
        dashboard = null
        column.visibility = View.VISIBLE
        editor.pauseAnalysis(!foreground)
        refreshMeter()
    }

    private fun openHome() {
        if (busy) { toast("Сначала завершите текущую операцию"); return }
        if (dashboard != null) return
        closePreview()
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(column.windowToken,0)
        val home = Home(this) { aiSpecs(help) }
        fun link(name:String, note:String, action:()->Unit) = Triple(name,note,{ showEditor(); action() })
        val location = if (project.isInternalProject(filesDir)) "Внутри Base" else project.path
        home.project(project.name,location,opened + if (dirty()) " · есть правки" else "",
            ::showEditor,{ showEditor(); command("restart") })
        home.section("Начать работу")
        home.grid(
            link("Создать","Новый проект",::newProject),
            link("Вставить код","Новый файл в отдельном проекте",::snippet),
            link("Импорт","ZIP или файл",::pickFile),
            link("Мои проекты","Открыть или сохранить ZIP",::projectsMenu))
        home.section("Проект · " + project.name)
        home.grid(
            link("Собрать APK","Самостоятельное приложение",::exportApk),
            link("Сохранить ZIP","Код и ресурсы") { command("zip") },
            link("Правки JSON","Буфер или файл JSON") { updateInput() },
            link("История","Откат обновления") { updatePreview(null) },
            link("Файлы","Дерево проекта") { projectTree(project,::openAsset,::browse,::projectQuery) },
            link("Ресурсы","Модели, звук, текстуры") {
                runCatching { browse(project.inside("assets").apply { mkdirs() }) }.onFailure { toast(it.toString()) }
            },
            link("Компоненты","Пакеты и модули",::components),
            link("Терминал","Команды и журнал") { showConsole(true); shell.showKeyboard() },
            link("3D / GPU","Графика и диагностика",::graphicsMenu),
            link("Ошибки","Перейти к строке") { command("errors") })
        home.section("Устройство")
        home.grid(link("Телефон","Папки и документы",::deviceFiles),
            link("Настройки","Разрешения и графика",::settings),
            link("Память","Монитор и кеш",::diagnostics),
            link("Размер проекта","Крупные файлы") { diskReport(true) })
        column.visibility = View.GONE
        frame.addView(home.screen)
        editor.pauseAnalysis(true)
        dashboard = home.screen
        refreshMeter()
        home.screen.requestFocus()
    }

    private fun components() {
        val folder = project
        val status = mutableMapOf<String,String>()
        job(after = {
            val menu = Actions(this,"Компоненты",folder.name + " · выберите библиотеку для установки или копирования импорта")
            menu.section("Внутри APK · без интернета")
            for (item in Builtin.catalog.values) {
                val state = status.getValue(item.id)
                menu.item(item.title + "   " + item.version,state + "\n" + item.path) {
                    componentDetails(item,state)
                }
            }
            menu.section("Зависимости проекта")
            menu.item("Проверить и установить","По base.json и спискам Python") { command("deps sync") }
            menu.item("Синхронизация офлайн","Файлы проекта, APK и локальный кеш") { command("deps sync --offline") }
            menu.item("Установленные пакеты","Показать версии в терминале") { showConsole(true); command("deps list") }
            menu.item("Установить Python-пакет","PyPI или файл .whl в проекте") {
                promptName("Имя, имя==версия или путь к .whl","") {
                    if (it.isNotBlank()) { showConsole(true); command("pkg install " + it) }
                }
            }
            menu.item("Модули","Версии и установка из ZIP",::moduleMenu)
            menu.show()
        }) {
            for (item in Builtin.catalog.values) status[item.id] =
                runCatching { item.status(folder) }.getOrDefault("Путь недоступен")
        }
    }

    private fun componentDetails(item:Builtin, state:String) {
        val code = item.snippet(opened)
        val menu = Actions(this,item.title + " " + item.version,state + " · " + project.name +
            "\n" + item.path + "/" + item.entry)
        if (state == "Доступно офлайн") {
            menu.item("Установить в проект","Скопировать библиотеку и лицензию из APK") {
                val folder = project
                job(after = { componentDetails(item,"Установлено") }) { installBuiltin(folder,item) }
            }
        }
        menu.item("Скопировать для " + opened,code) {
            getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(
                android.content.ClipData.newPlainText(item.title,code))
            toast("Код импорта скопирован")
        }
        if (item.id != "three") {
            menu.item("Новая сцена","Отдельный проект с гравитацией и столкновениями") {
                promptName("Название проекта",item.id) { command("physics " + item.id.takeLast(2) + " " + it) }
            }
        }
        menu.item("Все компоненты","К списку библиотек",::components)
        menu.show()
    }

    private fun physicsProject(arg:String) {
        val dimension = arg.substringBefore(' ')
        val name = arg.substringAfter(' ',"").trim()
        require(dimension in listOf("2d","3d") && name.isNotEmpty()) { "physics 2d NAME или physics 3d NAME" }
        select(store.create(name) { dir ->
            val libraries = org.json.JSONObject()
            val ids = if (dimension == "2d") listOf("rapier2d") else listOf("rapier3d","three")
            for (id in ids) {
                val component = Builtin.catalog.getValue(id)
                installBuiltin(dir,component)
                libraries.put(id,org.json.JSONObject().put("version",component.version))
            }
            dir.inside("base.json").writeText(org.json.JSONObject().put("libraries",libraries).toString(2))
            assets.open("graphics/physics-" + dimension + ".js").use { dir.inside("main.js").replaceFrom(it) }
        },"main.js")
    }

    private lateinit var meterBar:TextView
    private val meter by lazy { MemoryMeter(this) { meterBar.text = it.summary(this) } }
    private var foreground = false
    private var monitoring = false

    private fun refreshMeter() {
        val visible = monitoring && !fullScreen && dashboard == null
        meterBar.visibility = if (visible) View.VISIBLE else View.GONE
        meter.active(visible && foreground)
    }

    private fun toggleMeter(on:Boolean) {
        monitoring = on
        prefs.edit().putBoolean("meter",on).apply()
        refreshMeter()
    }

    private fun diagnostics() {
        if (busy) {
            toggleMeter(!monitoring)
            toast(if (monitoring) "Монитор включён" else "Монитор выключен")
            return
        }
        lateinit var sample:MemorySample
        var cacheBytes = 0L
        var archives = emptyList<File>()
        var historySize = 0L
        val folder = project
        job(after = {
            val menu = Actions(this,"Память и файлы",sample.detail(this) +
                "\n\nPSS учитывает долю общих страниц. Отдельные процессы Python и WebView сюда не входят. Показатели куч не суммируются с PSS.")
            menu.item(if (monitoring) "Выключить монитор" else "Включить монитор",
                "Строка над редактором · обновление раз в 2,5 секунды") { toggleMeter(!monitoring) }
            menu.item("Размер проекта",project.name + " · найти самые крупные файлы") { diskReport(true) }
            menu.item("Очистить индексы · " + sizeText(cacheBytes),"Все проекты · индексы создадутся при чтении строк") {
                AlertDialog.Builder(this).setTitle("Удалить кеш индексов?")
                    .setMessage("Проекты, история правок и библиотеки сохранятся.")
                    .setNegativeButton("Отмена",null)
                    .setPositiveButton("Очистить") { _,_ ->
                        var freed = 0L
                        job(after = { toast("Удалено индексов на " + sizeText(freed)) }) { freed = indexes.clearIndexes() }
                    }.show()
            }
            if (archives.size > 1) menu.item("История JSON · " + sizeText(historySize),
                "Оставить последнее обновление · всего " + archives.size) {
                AlertDialog.Builder(this).setTitle("Оставить последнюю копию?")
                    .setMessage("Для " + folder.name + " будет удалено старых копий " + (archives.size-1) +
                        ". Отменить эти правки будет нельзя.")
                    .setNegativeButton("Отмена",null)
                    .setPositiveButton("Удалить старые") { _,_ ->
                        job(after = { toast("Последняя копия сохранена") }) {
                            archives.drop(1).forEach { check(it.delete()) }
                        }
                    }.show()
            }
            menu.item("Очистить журнал","Удалить вывод терминала и список ошибок текущего сеанса") {
                command("clear")
                toast("Журнал очищен")
            }
            menu.show()
        }) {
            sample = memorySample()
            cacheBytes = indexes.lineIndexes().sumOf { it.length() }
            archives = Updates(folder,filesDir.resolve("updates").inside(folder.projectKey(filesDir))).records()
            historySize = archives.sumOf { it.length() }
        }
    }

    private fun diskReport(dialog:Boolean) {
        val folder = project
        lateinit var report:StorageReport
        job(after = {
            val summary = folder.name + " · " + sizeText(report.bytes) + " · файлов " + report.count +
                "\nБез .git и ссылок · ошибок доступа " + report.skipped
            if (dialog) {
                val menu = Actions(this,"Размер проекта",summary)
                if (report.largest.isNotEmpty()) menu.section("Крупные файлы · нажмите для сведений и копирования пути")
                for (file in report.largest) {
                    menu.item(sizeText(file.bytes),file.path) {
                        runCatching { assetInfo(folder,folder.inside(file.path)) }.onFailure { toast(it.toString()) }
                    }
                }
                menu.show()
            } else {
                log(summary)
                report.largest.forEach { log(sizeText(it.bytes) + " · " + it.path) }
            }
        }) { report = storageReport(folder) }
    }

    private fun exportApk() = afterSaving {
        val folder = project
        lateinit var defaultEntry:String
        job(after = {
            gameForm(folder,defaultEntry) { spec ->
                lateinit var listing:List<GameFile>
                job(after = {
                    reviewGame(spec,listing) { selected ->
                        val out = cacheDir.resolve("export-" + java.util.UUID.randomUUID() + ".apk")
                        job(after = {
                            prefs.edit().putString("pendingApk",out.name).apply()
                            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE)
                                type = "application/vnd.android.package-archive"
                                putExtra(Intent.EXTRA_TITLE,spec.id + "-" + spec.version + ".apk")
                            },7)
                        }) {
                            GameSigner.build(this,folder,spec,selected,out)
                            val key = folder.projectKey(filesDir)
                            getSharedPreferences("game-exports",MODE_PRIVATE).edit()
                                .putString("id:$key",spec.id).putString("title:$key",spec.name)
                                .putString("entry:$key",spec.entry).putInt("version:" + spec.id,spec.version).apply()
                            log("APK подписан · " + spec.id + " · v" + spec.version)
                        }
                    }
                }) { listing = gameFiles(folder,spec) }
            }
        }) {
            defaultEntry = folder.describe().substringBefore('\n').takeUnless { it == "Выберите файл" } ?: opened
        }
    }

    private fun saveApk(uri:Uri?) {
        val name = prefs.getString("pendingApk",null) ?: return
        val out = cacheDir.inside(name)
        prefs.edit().remove("pendingApk").apply()
        if (uri == null) { out.delete(); return }
        val bytes = out.length()
        job(after = { toast("APK сохранён · " + sizeText(bytes)) }) {
            try {
                require(out.isFile) { "Временный APK недоступен. Повторите экспорт" }
                out.inputStream().use { input ->
                    requireNotNull(contentResolver.openOutputStream(uri,"wt")).use { output ->
                        check(input.copyTo(output,65536) == bytes)
                    }
                }
                log("APK сохранён · " + sizeText(bytes))
            } finally { out.delete() }
        }
    }

    private fun settings() {
        val menu = Actions(this,"Настройки","Base 2.2")
        menu.item("Доступ","Папки телефона, камера, микрофон и другие разрешения",::permissions)
        menu.item("Графика wgpu","Выбрать графический API",::backendMenu)
        menu.item("Сбросить доверие","Повторно запросить подтверждение запуска") {
            command("trust reset"); toast("Доверие сброшено")
        }
        menu.show()
    }

    private fun snippet() {
        blockInput("Новый проект","Код Python, HTML или JavaScript","","Далее") { code ->
            val options = listOf("py","html","js")
            val guess = options.indexOf(detectLanguage(code))
            AlertDialog.Builder(this).setTitle("Сохранить без запуска")
                .setSingleChoiceItems(arrayOf("Python · main.py","HTML · index.html","JavaScript · main.js"),guess) { d,i ->
                    d.dismiss()
                    val file = if (i == 1) "index.html" else "main." + options[i]
                    switch { job(lockEditor=true) { select(store.create("code-" + System.currentTimeMillis()) {
                        it.inside(file).writeText(code)
                    },file) } }
                }.setNegativeButton("Отмена",null).show()
        }
    }

    private fun pickUpdate() {
        prefs.edit().putString("patchRoot",project.projectKey(filesDir)).apply()
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            // Providers often advertise .json as text/plain or application/octet-stream.
            type = "*/*"
        },8)
    }

    private fun updateInput(initial:String = "") {
        jsonInput(project.name,initial,::pickUpdate,{ updatePreview(null,it) },{ updatePreview(it) })
    }

    private fun updatePreview(raw:String?,uri:Uri? = null):Unit = afterSaving {
        closePreview()
        val folder = project
        val current = opened
        val engine = Updates(folder,filesDir.resolve("updates").inside(folder.projectKey(filesDir)))
        var title = folder.name
        lateinit var pages:DiffPages
        var result:Result<Update>? = null
        job(after = {
            result!!.fold({ plan ->
                review(plan,pages,title,{ updateInput(raw.orEmpty()) }) {
                    if (dirty() || project != folder || opened != current || busy) {
                        toast("Повторите просмотр после изменений")
                    } else {
                        approval = null
                        job(lockEditor = true, after = { toast(if (plan.undo == null) "Обновление сохранено" else "Обновление отменено") }) {
                            engine.commit(plan)
                            val touched = plan.changes.firstOrNull { it.path.equals(current,true) }
                            if (touched != null) select(folder,if (touched.after == null) null else touched.path)
                        }
                    }
                }
            },{ e ->
                val message = AlertDialog.Builder(this).setTitle(if (raw == null && uri == null) "История" else "Проверка JSON")
                    .setMessage(e.message ?: e.toString()).setNegativeButton("Закрыть",null)
                if (uri != null) message.setPositiveButton("Другой файл") { _,_ -> pickUpdate() }
                if (raw != null) message.setPositiveButton("Исправить") { _,_ -> updateInput(raw) }
                message.show()
            })
        }) {
            result = runCatching {
                val plan = when {
                    uri != null -> {
                        val input = requireNotNull(contentResolver.openInputStream(uri)) { "Не удалось открыть JSON" }
                        java.io.InputStreamReader(input,Charsets.UTF_8.newDecoder()).use { engine.preview(it) }
                    }
                    raw != null -> engine.preview(raw)
                    else -> engine.undo()
                }
                pages = DiffPages(plan)
                if (plan.undo != null) {
                    val date = java.text.DateFormat.getDateTimeInstance(3,3)
                    title = "Откат · " + date.format(java.util.Date(plan.undo.nameWithoutExtension.toLong())) +
                        "\nВ истории · " + engine.records().size
                }
                plan
            }
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xff101620.toInt())
            setPadding(dp(9),0,dp(9),0)
        }
        frame = FrameLayout(this).apply { fitsSystemWindows = true; addView(column) }
        setContentView(frame)
        val title = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0,dp(6),0,dp(5))
        }
        header = TextView(this).apply {
            setTextColor(0xff81e7c2.toInt())
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setSingleLine()
            ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener { projectsMenu() }
        }
        title.addView(control("‹ Главная") { openHome() })
        title.cell(header)
        title.addView(control("Меню") { workspaceMenu() },LinearLayout.LayoutParams(-2,-2).apply { marginStart=dp(5) })
        column.addView(title)
        monitoring = prefs.getBoolean("meter",false)
        meterBar = TextView(this).apply {
            text = "Измерение памяти…"
            textSize = 13f
            setTextColor(0xff81e7c2.toInt())
            gravity = Gravity.CENTER
            setPadding(0,dp(3),0,dp(3))
            visibility = View.GONE
            setOnClickListener { diagnostics() }
        }
        column.addView(meterBar)
        val bar = LinearLayout(this)
        column.addView(bar)
        bar.cell(control("Файлы") { projectTree(project,::openAsset,::browse,::projectQuery) })
        bar.cell(control("Сохранить") { command("save") },1.25f)
        runButton = control("▶ Пуск файла",true) {
            when {
                python != null -> command("stop")
                browser != null || gpuView != null -> closePreview()
                else -> runDetected()
            }
        }
        bar.cell(runButton,1.55f)
        consoleButton = control("Терминал") { showConsole(!consoleShown) }
        bar.cell(consoleButton,1.25f)
        progress = ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.INVISIBLE
        }
        column.addView(progress,LinearLayout.LayoutParams(-1,8))
        fun field(label: String) = EditText(this).apply {
            hint = label
            typeface = Typeface.MONOSPACE
            textSize = 15f
            setSingleLine()
        }
        path = field("Путь к файлу").apply {
            isFocusable = false
            isCursorVisible = false
            background = null
            setTextColor(0xffb6c8dd.toInt())
            ellipsize = android.text.TextUtils.TruncateAt.START
            setOnClickListener { browse() }
        }
        val fileRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        fileRow.cell(path)
        pageButton = control("Стр.") { pageMenu() }.apply { visibility = View.GONE }
        fileRow.addView(pageButton)
        fileRow.addView(control("Вставить") {
            closePreview()
            if (currentPage != null) pageMenu() else if (!busy) editor.pasteClipboard(singleLine=false)
        }.apply { contentDescription = "Paste code" })
        fileRow.addView(control("Поиск") { search() },LinearLayout.LayoutParams(-2,-2).apply { marginStart=dp(5) })
        column.addView(fileRow)
        val studio = LinearLayout(this).apply {
            setPadding(0,dp(4),0,dp(4))
        }
        studio.cell(control("Правки JSON") { updateInput() })
        studio.cell(control("▶ Проект") { command("restart") })
        studio.cell(control("3D / GPU") { graphicsMenu() })
        studio.cell(control("Ошибки") { command("errors") })
        column.addView(studio)
        tabs = EditorTabs(this) { command("open $it") }
        val strip = FrameLayout(this)
        strip.addView(tabs,FrameLayout.LayoutParams(-1,-2))
        column.addView(strip,LinearLayout.LayoutParams(-1,-2))
        pane = FrameLayout(this)
        column.addView(pane, LinearLayout.LayoutParams(-1, 0, 3f))
        editor = CodeEditor(this).apply { enableTyping() }
        typing = editor.keyListener
        pane.addView(editor)
        strip.addView(completionStrip(editor,tabs),FrameLayout.LayoutParams(-1,-2))
        editor.setOnFocusChangeListener { _, focused -> if (!focused) editor.hideSuggestions() }
        pane.setOnHierarchyChangeListener(object: ViewGroup.OnHierarchyChangeListener {
            private fun update() {
                val previewing = pane.childCount > 1
                if (python == null) runButton.text = if (previewing) "К коду" else "▶ Пуск файла"
                fileRow.visibility = if (previewing) View.GONE else View.VISIBLE
                strip.visibility = fileRow.visibility
                val action = studio.getChildAt(1) as Button
                action.text = if (previewing) "Развернуть" else "▶ Проект"
                action.setOnClickListener { if (previewing) expandPreview() else command("restart") }
            }
            override fun onChildViewAdded(parent:View, child:View) = update()
            override fun onChildViewRemoved(parent:View, child:View) = update()
        })
        val scroll = ScrollView(this)
        console = scroll
        output = TextView(this).apply {
            contentDescription = "Output"
            typeface = Typeface.MONOSPACE
            setTextColor(0xff81e7c2.toInt())
            setTextIsSelectable(true)
            // fullScroll() can transfer keyboard focus from either EditText into the log.
            addOnLayoutChangeListener { _,_,_,_,bottom,_,_,_,oldBottom ->
                if (bottom != oldBottom) scroll.post { scroll.scrollTo(0, bottom) }
            }
        }
        scroll.addView(output)
        column.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1.4f))
        shell = field("$ Команда · help").apply {
            contentDescription = "Terminal"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEND
            enableTyping()
        }
        fun submit() {
            val raw = shell.text.toString()
            if (bridge != null && raw == "fullscreen") { shell.setText(""); expandPreview(); return }
            if (bridge != null && raw != "stop") return
            if (python != null && raw != "stop") {
                if (python?.respond(raw) == true) shell.setText("")
                return
            }
            val line = raw.trim()
            if (line.isEmpty() || (busy && line != "stop")) return
            shell.setText("")
            if (line != "history" && history.lastOrNull() != line) history.add(line)
            command(line)
        }
        shell.setOnEditorActionListener { _, action, event ->
            when {
                event == null && (action == EditorInfo.IME_ACTION_SEND || action == EditorInfo.IME_ACTION_DONE) -> {
                    submit()
                    true
                }
                event?.keyCode == KeyEvent.KEYCODE_ENTER || event?.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) submit()
                    true
                }
                else -> false
            }
        }
        terminal = LinearLayout(this)
        terminal.addView(shell,LinearLayout.LayoutParams(0,-2,1f))
        fun choices(values: List<String>) {
            if (values.isEmpty() || python != null) return
            fun insert(text: String) {
                shell.setText(text)
                shell.setSelection(text.length)
                shell.requestFocus()
            }
            if (values.size == 1) insert(values.first())
            else AlertDialog.Builder(this).setItems(values.toTypedArray()) { _,i -> insert(values[i]) }.show()
        }
        fun shortcut(label: String, hint: String, click: () -> Unit) {
            terminal.addView(Button(this).apply {
                text = label
                contentDescription = hint
                tooltipText = hint
                minWidth = 0
                minimumWidth = 0
                setPadding(16,0,16,0)
                setOnClickListener { click() }
            })
        }
        shortcut("Вст.","Вставить команду") { shell.pasteClipboard(singleLine=true) }
        shortcut("↑","История команд") { choices(history.asReversed().distinct()) }
        shortcut("⇥","Дополнить команду") {
            val prefix = shell.text.toString()
            val commands = help.split(" · ","\n").map { usage ->
                usage.split(' ').takeWhile { it.firstOrNull()?.isLowerCase() == true }.joinToString(" ")
            }
            val verb = prefix.substringBefore(' ')
            val files = if (verb in listOf("open","run","cat","crc32","lines","export"))
                project.list().orEmpty().filter { it != ".git" }.map { "$verb $it" } else emptyList()
            choices((commands + files).distinct().filter { it.startsWith(prefix) })
        }
        terminal.addView(Button(this).apply {
            contentDescription = "Отправить команду"
            text = "↵"
            minWidth = 0
            minimumWidth = 0
            setPadding(24,0,24,0)
            setOnClickListener { submit() }
        })
        column.addView(terminal)
        editor.hint = "Вставьте код или откройте «Проекты».\nПуск файла — открытый файл.\nПроект — запуск с главного файла."
        // Leave the active input visible when adjustResize makes a landscape window short.
        column.viewTreeObserver.addOnGlobalLayoutListener {
            if (!fullScreen) {
                val dp = (column.height-column.paddingTop-column.paddingBottom)/resources.displayMetrics.density
                val keyboard = if (android.os.Build.VERSION.SDK_INT >= 30)
                    column.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
                else resources.displayMetrics.heightPixels - column.height > 100 * resources.displayMetrics.density
                val compact = dp < 390 && keyboard
                title.visibility = if (compact) View.GONE else View.VISIBLE
                studio.visibility = title.visibility
                bar.visibility = if (compact && dp < 270) View.GONE else View.VISIBLE
                strip.visibility = if (pane.childCount > 1 || compact && dp < 210) View.GONE else View.VISIBLE
                fileRow.visibility = if (pane.childCount > 1 || compact && dp < 160 && !path.hasFocus()) View.GONE else View.VISIBLE
            }
        }
        store.projects.resolve("local").mkdirs()
        val external = prefs.getString("external",null)
        val last = if (external == null) runCatching { store.projects.inside(prefs.getString("project","local")!!) }.getOrNull()
            else runCatching { checkedFolder(external) }.getOrNull()
        val restored = last?.isDirectory == true
        project = if (restored) last!! else store.projects.resolve("local")
        if (!restored) toast("Прежняя папка недоступна. Открыта локальная рабочая область.")
        log("Base · help — команды · ls — файлы")
        job(lockEditor=true,after = { openHome() }) { select(project, if (restored) prefs.getString("path", null) else null, restored) }
        access.firstLaunch()
    }

    private fun pageMenu() {
        val page = currentPage ?: return
        val folder = project
        val name = opened
        val menu = Actions(this,"Просмотр · $name","Страница " + (page.index+1) + " из " + (page.last+1) +
            " · файл на диске не изменяется")
        fun move(index:Long) {
            var next:EditorPage? = null
            job(after = {
                currentPage = next
                editor.setText(next!!.text)
                editor.setSelection(0)
                editor.scrollTo(0,0)
                pageButton.text = "Стр. " + (next!!.index+1)
            }) { next = folder.inside(name).page(index) }
        }
        if (page.index > 0) menu.item("Назад","Предыдущая страница") { move(page.index-1) }
        if (page.index < page.last) menu.item("Далее","Следующая страница") { move(page.index+1) }
        menu.item("Перейти к странице","От 1 до " + (page.last+1)) {
            promptName("Номер страницы","") { value ->
                val n = value.toLongOrNull()
                if (n != null && n in 1..page.last+1) move(n-1) else toast("Нет такой страницы")
            }
        }
        menu.item("Редактировать целиком","Загрузит весь текст в ОЗУ. Для больших файлов может не хватить памяти.") {
            job(lockEditor=true) { select(folder,name,full=true) }
        }
        menu.show()
    }

    private fun select(folder: File, preferred: String? = null, restore: Boolean = false,full:Boolean = false) {
        val info = runCatching { folder.describe() }.getOrElse { log(it.toString()); "Выберите файл" }
        val name = preferred ?: info.substringBefore('\n').takeUnless { it == "Выберите файл" } ?: "main.js"
        val file = folder.inside(name)
        val key = folder.projectKey(filesDir)
        val saved = if (restore) DraftStore.get(draft,key,name) else null
        val legacy = restore && saved == null && legacyDraft.isFile && prefs.getString("draftProject",null) == key
        val page = if (!full && saved == null && !legacy && file.length() >= PAGE_THRESHOLD) file.page(0) else null
        val (content,revision) = if (page == null) file.snapshot() else page.text to ""
        val deps = if (!restore && (name.endsWith(".py") || folder.resolve("requirements.txt").isFile ||
                folder.resolve("pyproject.toml").isFile)) {
            runCatching { packages.check(folder,name).summary() }.getOrElse { it.toString() }
        } else ""
        val recover = saved != null || legacy
        val text = saved?.text ?: if (legacy) legacyDraft.readText() else content
        // Persist on the worker before announcing the new selection to the UI.
        remember(folder,name)
        runOnUiThread {
            closePreview()
            approval = null
            val switched = project != folder || opened.isEmpty()
            if (switched) { journal.newProject(); showConsole(consoleShown) }
            header.text = if (folder.isInternalProject(filesDir)) "Base  /  ${folder.name}" else "Телефон  /  ${folder.name}"
            if (page != null) editor.keyListener = null
            else if (currentPage != null) {
                editor.keyListener = typing
                editor.enableTyping()
            }
            currentPage = page
            this.revision = saved?.revision ?: revision
            pageButton.visibility = if (page == null) View.GONE else View.VISIBLE
            pageButton.text = "Стр. 1"
            original = content
            opened = name
            project = folder
            path.setText(saved?.path ?: if (legacy) prefs.getString("draftPath",name) else name)
            val cursor = tabs.select(folder.projectKey(filesDir),name,editor.selectionStart)
            editor.languageFor(if (page == null) name else "")
            editor.setText(text)
            editor.setSelection(cursor.coerceIn(0,text.length))
            if (recover) log("Черновик восстановлен") else DraftStore.put(draft,null)
            if (!legacy) legacyDraft.delete()
            if (page != null) log("Большой файл · просмотр частями. Нажмите «Стр.» для перехода или редактирования.")
            if (deps.isNotBlank()) log(deps)
            log("[${folder.name}] $info")
        }
    }

    private fun remember(folder: File, name: String) {
        val edit = prefs.edit().putString("project",folder.name).putString("path",name)
        if (folder.isInternalProject(filesDir)) edit.remove("external")
        else edit.putString("external",folder.path).putString("recentFolder",folder.path)
        check(edit.commit()) {
            "Не удалось сохранить выбор проекта"
        }
    }

    private fun command(line: String, accepted: Boolean = false) {
        if (line == "trust reset") {
            approvalEpoch++
            approval = null
            log("Доверие сброшено")
            return
        }
        if (line == "stop") {
            if (bridge != null) closePreview() else python?.stop() ?: closePreview()
            return
        }
        if (line == "fullscreen") { expandPreview(); return }
        if (line == "restart" && python != null) python?.stop()
        if (busy) { log("Дождитесь завершения операции"); return }
        if (!accepted && line.substringBefore(' ') in setOf("new","physics","wgpu","webgl","open","use","git","unzip","zip","start")) {
            switch { command(line,true) }
            return
        }
        val folder = project
        val arg = line.substringAfter(' ', "")
        val name = path.text.toString()
        log("$ $line")
        when (line.substringBefore(' ')) {
            "wgpu" -> job(lockEditor=true) {
                select(store.create(arg) { dir ->
                    assets.open("graphics/main.wgsl").use { dir.inside("main.wgsl").replaceFrom(it) }
                    dir.inside("base.json").writeText("""{"gpu":{"vertices":9216,"instances":1}}""")
                })
            }
            "backend" -> {
                val index = listOf("auto","vulkan","gles").indexOf(arg)
                if (index < 0) backendMenu()
                else {
                    prefs.edit().putInt("gpuBackend",index).apply()
                    log("wgpu · ${gpuModes[index]}")
                }
            }
            "access" -> permissions()
            "storage" -> deviceFiles()
            "folder" -> if (!access.filesAllowed()) deviceFiles() else runCatching {
                val dir = primaryStorage().inside(arg)
                openDeviceProject(checkedFolder(dir.path))
            }.onFailure { toast(it.toString()) }
            "gpu" -> graphics()
            "model" -> graphics(arg)
            "physics" -> job(lockEditor=true) { physicsProject(arg) }
            "webgl" -> job(lockEditor=true) {
                select(store.create(arg) { dir ->
                    installBuiltin(dir,Builtin.catalog.getValue("three"))
                    assets.open("graphics/main.js").use { dir.inside("main.js").replaceFrom(it) }
                })
            }
            "deps" -> when (arg) {
                "sync","sync --offline" -> dependencies(folder,name,offline=arg.endsWith("--offline"))
                "list","check" -> {
                    showConsole(true)
                    job {
                        val plan = Dependencies(folder)
                        val report = plan.report()
                        log("JS / WASM · base.json\n" + report.ifEmpty { "Нет объявленных библиотек" })
                        Builtin.catalog.values.filter { folder.inside(it.path).exists() }.forEach {
                            log(it.library.label + " · " + it.status(folder))
                        }
                        plan.python?.let { log("Python ↔ Web · $it") }
                        log(if (arg == "list") packages.manage(folder,"list")
                            else packages.check(folder,plan.python ?: name).summary().ifEmpty { "Python · OK" })
                    }
                }
                else -> log(help)
            }
            "js" -> {
                showConsole(true)
                job {
                    if (arg == "list") Builtin.catalog.values.forEach {
                        log(it.library.label + " · " + it.status(folder))
                    } else {
                        val item = Builtin.catalog[arg.substringAfter("install ","")]
                        require(arg.startsWith("install ") && item != null) { "js list · js install three | rapier2d | rapier3d" }
                        installBuiltin(folder,item)
                        log("✓ " + item.library.label + "\n" + item.snippet(name))
                    }
                }
            }
            "history" -> log(history.joinToString("\n"))
            "help" -> log(help)
            "clear" -> journal.clear()
            "errors" -> problems()
            "grep" -> if (arg.isBlank()) projectQuery() else {
                query = arg
                if (dirty()) AlertDialog.Builder(this).setTitle("Сохранить перед поиском?")
                    .setPositiveButton("Сохранить") { _,_ -> saveThen { results(ProjectSearch(folder,arg),arg) } }
                    .setNegativeButton("Отмена",null).show()
                else results(ProjectSearch(folder,arg),arg)
            }
            "restart" -> {
                closePreview()
                if (dirty()) saveThen { command("start") } else command("start")
            }
            "projects" -> log(store.projects.list().orEmpty().joinToString())
            "new" -> job(lockEditor=true) { select(store.create(arg) { it.resolve("main.js").createNewFile() }) }
            "use" -> job(lockEditor=true) { select(store.projects.inside(arg).also { require(it.isDirectory && '/' !in arg) }) }
            "open" -> job(lockEditor=true) { select(folder, arg) }
            "ls" -> job {
                val dir = if (arg.isBlank()) folder else folder.inside(arg)
                log(dir.listFiles().orEmpty().joinToString("\n") { it.name + if (it.isDirectory) "/" else "" })
            }
            "find","next" -> {
                closePreview()
                if (line.startsWith("find ")) query = arg
                if (!editor.findNext(query)) log("Совпадений нет")
            }
            "goto" -> {
                closePreview()
                if (!editor.goTo(arg.toIntOrNull() ?: 0)) log("Нет строки $arg")
            }
            "lines","line" -> job {
                val count = line.startsWith("lines ")
                val number = if (count) 0L else arg.substringBefore(' ').toLong()
                require(count || (number > 0 && ' ' in arg)) { "line N PATH" }
                val file = folder.inside(if (count) arg else arg.substringAfter(' '))
                val (text,hit) = NativeCore.indexed(file,indexes,number)
                log((if (hit) "Кеш" else "Индекс создан") + " · $text")
            }
            "memory" -> when (arg) {
                "on","off" -> toggleMeter(arg == "on")
                "" -> { showConsole(true); job { log(memorySample().detail(this)) } }
                else -> log("memory · memory on · memory off")
            }
            "disk" -> { showConsole(true); diskReport(false) }
            "cache" -> job {
                when (arg) {
                    "info" -> {
                        val files = indexes.lineIndexes()
                        log("Индексов: ${files.size} · ${files.sumOf { it.length() }} байт")
                    }
                    "clear" -> {
                        indexes.clearIndexes()
                        log("Кеш индексов очищен")
                    }
                    else -> log("cache info · cache clear")
                }
            }
            "pwd" -> log(folder.path)
            "mkdir" -> job { require(folder.inside(arg).mkdirs()) { "Не удалось создать $arg" } }
            "cat" -> job { folder.inside(arg).forEachLine { log(it) } }
            "inspect" -> job {
                val info = folder.describe()
                log(info)
                log(packages.check(folder,info.substringBefore('\n')).summary())
            }
            "start" -> {
                var target = ""
                job(lockEditor=true,after = { if (!dirty()) launchEntry(folder,target) }) {
                    target = folder.describe().substringBefore('\n')
                    require(folder.inside(target).isFile) { "Точка входа не найдена" }
                    select(folder,target)
                }
            }
            "save", "run" -> if (line == "run" && currentPage != null) {
                launchEntry(folder,opened)
            } else if (line.startsWith("run ")) {
                switch {
                    job(lockEditor=true,after = { if (!dirty()) launchEntry(folder,arg) }) {
                        require(folder.inside(arg).isFile) { "Нет файла $arg" }
                        select(folder,arg)
                    }
                }
            } else saveThen {
                if (line == "run") launchEntry(folder,name)
            }
            "module" -> job {
                val value = arg.substringAfter(' ')
                when (arg.substringBefore(' ')) {
                    "list" -> log(modules.installed().joinToString("\n") { id ->
                        "$id · ${modules.current(id).name} · ${modules.versions(id).joinToString()}"
                    }.ifEmpty { "Нет установленных модулей" })
                    "install" -> folder.inside(value).inputStream().use { log(modules.install(it)) }
                    "use" -> log(modules.use(value.substringBefore(' '),value.substringAfter(' ')).name)
                    "run", "play" -> {
                        val dir = modules.current(value)
                        val entry = org.json.JSONObject(dir.inside("manifest.json").readText()).getString("entry")
                        require(dir.inside(entry).isFile)
                        runOnUiThread {
                            closePreview()
                            browser = preview(this,dir,entry,::log).also { pane.addView(it) }
                            if (arg.startsWith("play ")) expandPreview()
                        }
                    }
                    else -> log(help)
                }
            }
            "pkg" -> if (arg == "sync") syncPackages(folder) else job {
                log(when {
                    arg == "check" -> packages.check(folder,name).summary().ifEmpty { "Зависимости в порядке" }
                    arg == "sync --offline" -> packages.manage(folder,"sync")
                    arg in setOf("list","freeze","migrate") -> packages.manage(folder,arg)
                    arg.startsWith("use ") -> packages.manage(folder,"use",arg.drop(4))
                    arg.startsWith("remove ") -> packages.manage(folder,"remove",arg.drop(7))
                    arg.startsWith("install ") -> packages.manage(folder,"install",arg.drop(8),!arg.endsWith(".whl"))
                    else -> help
                })
            }
            "git" -> job(lockEditor=true) {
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
            "tree" -> startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),3)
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
            "apk" -> exportApk()
            "zip" -> startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_TITLE,folder.name + ".zip")
            },4)
            "unzip" -> job(lockEditor=true) { folder.inside(arg).inputStream().use { select(store.importProject(it)) } }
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
        if (request == 8) {
            val selected = data?.data
            if (result != RESULT_OK || selected == null) return
            if (prefs.getString("patchRoot",null) != project.projectKey(filesDir)) {
                toast("Проект сменился. Выберите JSON повторно.")
                return
            }
            updatePreview(null,selected)
            return
        }
        if (request == 7) return saveApk(if (result == RESULT_OK) data?.data else null)
        if (result != RESULT_OK) return
        val uri = data?.data ?: return
        val folder = project
        job(lockEditor=true) {
            if (request == 5) {
                requireNotNull(contentResolver.openInputStream(uri)).use { log(modules.install(it)) }
                runOnUiThread { moduleMenu() }
                return@job
            }
            if (request == 4) {
                val dest = requireNotNull(contentResolver.openOutputStream(uri,"wt"))
                exportProject(folder,dest)
                log("Проект ${folder.name} сохранён в ZIP")
                runOnUiThread { toast("ZIP сохранён") }
                return@job
            }
            if (request == 3) {
                val mask = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                val flags = data.flags and mask
                require(flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0) { "Для копий нужна запись" }
                contentResolver.takePersistableUriPermission(uri,flags)
                val old = prefs.getString("tree",null)
                if (old != null && old != uri.toString()) runCatching {
                    contentResolver.releasePersistableUriPermission(Uri.parse(old),mask)
                }
                runOnUiThread { toast("Папка для резервных копий подключена") }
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
            if (request == 6) {
                val relative = prefs.getString("assetDir","").orEmpty()
                val dir = if (relative.isEmpty()) folder else folder.inside(relative)
                val target = dir.inside(name)
                require(!target.exists()) { "Файл уже есть" }
                NativeCore.importFile(contentResolver,uri,target)
                runOnUiThread { browse(dir) }
                return@job
            }
            if (name.endsWith(".zip",true)) {
                val dir = requireNotNull(contentResolver.openInputStream(uri)).use { store.importProject(it) }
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
                if (file.extension in sources) select(folder,name)
                if (file.extension.lowercase() in modelTypes) runOnUiThread { graphics(name) }
            }
        }
    }

    private fun confirmPython(folder: File, name: String) {
        val prior = approval
        if (prior == null || prior.project != folder.name || prior.entry != name) {
            approval = null
            askPython(folder, name)
        } else checkPython(folder, name, prior)
    }

    private fun checkPython(folder: File, name: String, prior: RunApproval?) {
        val epoch = approvalEpoch
        var current: RunApproval? = null
        approval = null
        log("Проверяю файлы проекта и пакеты…")
        job(after = {
            if (epoch != approvalEpoch) {
                log("Проверка отменена")
            } else if (dirty() || project != folder || path.text.toString() != name) {
                log("Код изменился во время проверки. Повторите запуск.")
            } else if (prior != null && prior != current) {
                log("Проект или пакеты изменились")
                askPython(folder, name)
            } else {
                approval = current
                startPython(folder, name)
            }
        }) {
            current = RunApproval.capture(folder, name, environment(filesDir,folder))
        }
    }

    private fun askPython(folder: File, name: String) {
        AlertDialog.Builder(this).setTitle("Доверяете ${folder.name}/$name?")
            .setMessage("Python получает все права Base, включая доступ к разрешённым файлам телефона, камере, микрофону и сети. «На сеанс» разрешает повторный запуск, пока файлы проекта и пакеты не изменились. Проверка читает все эти файлы.")
            .setNegativeButton("Отмена",null)
            .setNeutralButton("На сеанс") { _,_ -> checkPython(folder,name,null) }
            .setPositiveButton("Запустить") { _,_ -> startPython(folder,name) }
            .show()
    }

    private fun startPython(folder: File, name: String, channel: ProjectBridge? = null) {
        if (busy) return
        busy = true
        showConsole(true)
        shell.hint = if (channel == null) "Ввод для Python" else "Python ↔ Web · stop"
        runButton.text = "■ Стоп"
        log("Python · $name")
        val session = PythonSession(this,if (folder.isInternalProject(filesDir)) folder.name else folder.path,name,{ if (channel == null) journal.append(it) else channel.output(it) }) { status ->
            if (channel != null) {
                channel.close()
                bridge = null
            }
            busy = false
            python = null
            shell.hint = "$ Команда · help"
            runButton.text = if (pane.childCount>1) "К коду" else "▶ Пуск файла"
            if (!isDestroyed && status.isNotEmpty()) log(status)
        }
        if (channel != null) session.onReady = channel::bound
        python = session
        session.start()
    }

    private fun moduleMenu() {
        val ids = modules.installed()
        val labels = ids.map { "$it   ·   ${modules.current(it).name}" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Модули")
            .setItems(labels) { _, i ->
                val id = ids[i]
                val versions = modules.versions(id).toTypedArray()
                AlertDialog.Builder(this).setTitle(id)
                    .setPositiveButton("Открыть") { _,_ -> command("module play $id") }
                    .setNegativeButton("В окне") { _,_ -> command("module run $id") }
                    .setNeutralButton("Версия") { _,_ ->
                        AlertDialog.Builder(this).setTitle("Выберите версию")
                            .setItems(versions) { _, n -> command("module use $id ${versions[n]}") }.show()
                    }.show()
            }.setPositiveButton("Установить ZIP") { _,_ ->
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                },5)
            }.setNegativeButton("Закрыть", null).show()
    }

    private fun expandPreview() {
        if (browser == null && gpuView == null) { log("Сначала запустите графический проект"); return }
        if (fullScreen) return
        fullScreen = true
        refreshMeter()
        for (i in 0 until column.childCount) {
            val child = column.getChildAt(i)
            if (child != pane) child.visibility = View.GONE
        }
        browser?.requestFocus()
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(pane.windowToken,0)
    }

    private fun restoreLayout() {
        if (!fullScreen) return
        fullScreen = false
        for (i in 0 until column.childCount) column.getChildAt(i).visibility = View.VISIBLE
        refreshMeter()
        showConsole(consoleShown)
        progress.visibility = if (busy) View.VISIBLE else View.INVISIBLE
    }

    private fun closePreview() {
        if (bridge != null) python?.stop()
        restoreLayout()
        gpuView?.let { it.stop(); pane.removeView(it) }
        gpuView = null
        browser?.let { pane.removeView(it); it.destroy() }
        browser = null
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        editor.pauseAnalysis(dashboard != null)
        refreshMeter()
        browser?.onResume()
        gpuView?.active(true)
    }

    override fun onPause() {
        foreground = false
        editor.pauseAnalysis(true)
        meter.active(false)
        browser?.onPause()
        gpuView?.active(false)
        if (opened.isNotEmpty() && dirty()) {
            val value = Draft(project.projectKey(filesDir),opened,path.text.toString(),revision,editor.text.toString())
            DraftStore.put(draft,value) { log(it.toString()) }
        } else if (opened.isNotEmpty() && !busy) DraftStore.put(draft,null)
        super.onPause()
    }

    @Deprecated("Android back")
    override fun onBackPressed() {
        when {
            fullScreen -> restoreLayout()
            browser != null || gpuView != null -> closePreview()
            dashboard != null -> super.onBackPressed()
            else -> openHome()
        }
    }

    override fun onStop() {
        approvalEpoch++
        approval = null
        super.onStop()
    }

    override fun onDestroy() {
        python?.stop()
        closePreview()
        meter.close()
        journal.clear()
        editor.dispose()
        worker.shutdown()
        super.onDestroy()
    }
}
