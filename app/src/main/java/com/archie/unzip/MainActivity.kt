package com.archie.unzip

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.Charset
import java.util.concurrent.atomic.AtomicLong

class MainActivity : ComponentActivity() {
    private var ui by mutableStateOf(UiState())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var arc: Archive? = null
    private var arcFile: File? = null
    private var arcName = ""
    private var password: String? = null
    private var charset: Charset? = null          // 只有 zip 用；null = 自動
    @Volatile private var cancelFlag = false
    private var pending = Pending.NONE
    private var lastDest: File? = null

    private enum class Pending { NONE, OPEN, ALL, SELECTED }

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) openUri(uri) }

    private val actions by lazy {
        Actions(
            grant = ::requestPerm,
            refresh = ::refresh,
            pick = { try { picker.launch(arrayOf("*/*")) } catch (_: Exception) { toast("找不到檔案選擇器") } },
            openFile = { f -> openLocal(File(f.path), f.name) },
            back = ::goBack,
            enterDir = { d -> setOpen { it.copy(dir = d) } },
            toggle = ::toggle,
            toggleAll = ::toggleAll,
            extractAll = { startExtract(Pending.ALL) },
            extractSelected = { startExtract(Pending.SELECTED) },
            submitPassword = ::submitPassword,
            cancel = { cancelFlag = true },
            openFolder = ::openFolder,
            changeCharset = ::changeCharset,
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = ui.copy(version = versionName(), hasPermission = hasPerm())
        setContent {
            AppTheme {
                BackHandler(enabled = ui.open != null) { goBack() }
                App(ui, actions)
            }
        }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        val p = hasPerm()
        ui = ui.copy(hasPermission = p)
        if (p && ui.open == null) refresh()
    }

    override fun onDestroy() {
        super.onDestroy()
        arc?.close()
        scope.cancel()
    }

    private fun versionName(): String = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (_: Exception) { "" }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun setOpen(f: (OpenUi) -> OpenUi) { ui.open?.let { ui = ui.copy(open = f(it)) } }

    // ───────────── 權限 ─────────────

    private fun hasPerm(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun requestPerm() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                try { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } catch (_: Exception) {}
            }
        } else {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        ui = ui.copy(hasPermission = hasPerm())
        if (ui.hasPermission) refresh()
    }

    // ───────────── 找手機裡的壓縮檔 ─────────────

    private val exts = listOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "tbz2", "xz", "txz")
    private val laterPart = Regex("\\.part0*([2-9]|\\d{2,})\\.rar$", RegexOption.IGNORE_CASE)

    private fun refresh() {
        if (!hasPerm()) return
        ui = ui.copy(scanning = true)
        scope.launch {
            val list = withContext(Dispatchers.IO) { try { scan() } catch (_: Exception) { emptyList() } }
            ui = ui.copy(files = list, scanning = false)
        }
    }

    private fun scan(): List<ArcFile> {
        val found = LinkedHashMap<String, ArcFile>()
        @Suppress("DEPRECATION") val data = MediaStore.Files.FileColumns.DATA
        val sel = exts.joinToString(" OR ") { "$data LIKE ?" }
        val args = exts.map { "%.$it" }.toTypedArray()
        contentResolver.query(
            MediaStore.Files.getContentUri("external"),
            arrayOf(data), sel, args, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val p = c.getString(0) ?: continue
                add(found, File(p))
            }
        }
        // 剛下載、還沒被系統登記的檔案：直接看「下載」資料夾
        val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        dl.walkTopDown().maxDepth(3).forEach { if (it.isFile) add(found, it) }
        return found.values.sortedByDescending { it.time }
    }

    private fun add(map: MutableMap<String, ArcFile>, f: File) {
        val n = f.name.lowercase()
        if (exts.none { n.endsWith(".$it") }) return
        if (laterPart.containsMatchIn(n)) return
        if (f.absolutePath.contains("/Android/data/") || f.absolutePath.contains("/.")) return
        if (!f.isFile || map.containsKey(f.absolutePath)) return
        map[f.absolutePath] = ArcFile(f.absolutePath, f.name, folderLabel(f), f.length(), f.lastModified())
    }

    private fun folderLabel(f: File): String {
        val root = Environment.getExternalStorageDirectory().absolutePath
        val parent = f.parentFile?.absolutePath ?: return ""
        if (parent == root) return "內部儲存"
        val rel = parent.removePrefix("$root/")
        val top = rel.substringBefore('/')
        val last = rel.substringAfterLast('/')
        return when {
            rel.contains("LINE", ignoreCase = true) -> "LINE"
            top == "Download" && rel == "Download" -> "下載"
            top == "Download" -> "下載/$last"
            top == "Documents" -> "文件"
            else -> last
        }
    }

    // ───────────── 打開壓縮檔 ─────────────

    private fun handleIntent(i: Intent?) {
        i ?: return
        val uri: Uri? = when (i.action) {
            Intent.ACTION_VIEW -> i.data
            Intent.ACTION_SEND -> streamOf(i)
            else -> null
        }
        if (uri != null) {
            i.action = Intent.ACTION_MAIN   // 轉回主畫面時不要重複開
            openUri(uri)
        }
    }

    @Suppress("DEPRECATION")
    private fun streamOf(i: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else i.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri

    private fun openUri(uri: Uri) {
        closeArc()
        ui = ui.copy(open = OpenUi(name = "讀取中", phase = Phase.LOADING))
        scope.launch {
            try {
                val (f, n) = withContext(Dispatchers.IO) { uriToFile(uri) }
                openLocal(f, n)
            } catch (e: Throwable) {
                setOpen { it.copy(phase = Phase.ERROR, error = "這個檔案讀不到。\n${e.message ?: ""}".trim()) }
            }
        }
    }

    private fun uriToFile(uri: Uri): Pair<File, String> {
        if (uri.scheme == "file") { val f = File(uri.path!!); return f to f.name }
        var name = "壓縮檔"
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { name = it }
            }
        } catch (_: Exception) {}
        if (hasPerm()) {
            // 能找到真正位置就直接用，不必複製
            try {
                if (DocumentsContract.isDocumentUri(this, uri) && uri.authority == "com.android.externalstorage.documents") {
                    val id = DocumentsContract.getDocumentId(uri)
                    if (id.startsWith("primary:")) {
                        val f = File(Environment.getExternalStorageDirectory(), id.removePrefix("primary:"))
                        if (f.isFile && f.canRead()) return f to name
                    }
                }
            } catch (_: Exception) {}
            try {
                @Suppress("DEPRECATION")
                contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0)?.let { p -> val f = File(p); if (f.isFile && f.canRead()) return f to name }
                }
            } catch (_: Exception) {}
        }
        val dir = File(cacheDir, "incoming").apply { deleteRecursively(); mkdirs() }
        val f = File(dir, safePath(name).replace('/', '_'))
        contentResolver.openInputStream(uri)!!.use { ins -> FileOutputStream(f).use { ins.copyTo(it, 64 * 1024) } }
        return f to name
    }

    private fun openLocal(file: File, name: String) {
        closeArc()
        arcFile = file; arcName = name; password = null; charset = null; pending = Pending.NONE
        ui = ui.copy(open = OpenUi(name = name, phase = Phase.LOADING, dest = destLabel(File(outRoot(), baseName(name)))))
        loadArchive()
    }

    private fun loadArchive() {
        val f = arcFile ?: return
        scope.launch {
            try {
                val a = withContext(Dispatchers.IO) {
                    val x = openArchive(f, arcName, password, charset)
                    x to Tree(x.entries)
                }
                arc?.close()
                arc = a.first
                setOpen {
                    it.copy(
                        phase = Phase.BROWSE, tree = a.second, dir = "", selected = emptySet(), pwError = false,
                        isZip = a.first is ZipArc, charset = charsetLabel(a.first),
                    )
                }
            } catch (e: NeedPassword) {
                pending = Pending.OPEN; setOpen { it.copy(phase = Phase.PASSWORD, pwError = false) }
            } catch (e: WrongPassword) {
                pending = Pending.OPEN; password = null; setOpen { it.copy(phase = Phase.PASSWORD, pwError = true) }
            } catch (e: Throwable) {
                setOpen { it.copy(phase = Phase.ERROR, error = friendly(e)) }
            }
        }
    }

    private fun charsetLabel(a: Archive): String {
        if (a !is ZipArc) return ""
        val n = when (a.usedCharset.name().uppercase()) { "BIG5" -> "繁體 Big5"; "GBK" -> "簡體 GBK"; else -> "UTF-8" }
        return if (charset == null) "自動：$n" else n
    }

    private fun changeCharset() {
        charset = when (charset?.name()?.uppercase()) {
            null -> Charset.forName("Big5")
            "BIG5" -> Charset.forName("GBK")
            "GBK" -> Charsets.UTF_8
            else -> null
        }
        setOpen { it.copy(phase = Phase.LOADING) }
        loadArchive()
    }

    private fun friendly(e: Throwable): String = when {
        e is UnsupportedFormat -> "看不出這是哪一種壓縮檔，\n或是這種格式還不支援。"
        e is UnsatisfiedLinkError || e is NoClassDefFoundError || e is ExceptionInInitializerError -> "這支手機載入 7z／RAR 解壓元件失敗。"
        e is java.io.FileNotFoundException -> "找不到檔案，\n可能已經被移走或刪除。"
        (e.message ?: "").contains("No space", true) || (e.message ?: "").contains("ENOSPC") -> "手機空間不夠了，\n請先清出一些空間。"
        else -> "這個壓縮檔打不開，\n可能已損壞或沒有下載完整。\n\n（${e.javaClass.simpleName}：${(e.message ?: "").take(80)}）"
    }

    // ───────────── 勾選 ─────────────

    private fun toggle(n: Node) = setOpen { o ->
        val all = n.files.all { it in o.selected }
        o.copy(selected = if (all) o.selected - n.files.toSet() else o.selected + n.files.toSet())
    }

    private fun toggleAll() = setOpen { o ->
        val files = o.tree?.allFiles ?: return@setOpen o
        o.copy(selected = if (files.all { it in o.selected }) emptySet() else files.toSet())
    }

    // ───────────── 解壓縮 ─────────────

    private fun outRoot() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "解壓縮")

    private fun baseName(name: String): String {
        val b = name.replace(Regex("(\\.tar)?\\.(zip|rar|7z|tar|gz|tgz|bz2|tbz2|xz|txz)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\.part0*1$", RegexOption.IGNORE_CASE), "")
        return safePath(b).replace('/', '_')
    }

    private fun uniqueDir(root: File, base: String): File {
        var d = File(root, base)
        var k = 2
        while (d.exists()) d = File(root, "$base ($k)").also { k++ }
        return d
    }

    private fun destLabel(d: File): String {
        val root = Environment.getExternalStorageDirectory().absolutePath
        return d.absolutePath.removePrefix("$root/").replaceFirst("Download", "下載")
    }

    private fun selectionFor(kind: Pending): Set<Int> {
        val a = arc ?: return emptySet()
        return if (kind == Pending.ALL) a.entries.indices.toSet() else ui.open?.selected ?: emptySet()
    }

    private fun startExtract(kind: Pending) {
        val a = arc ?: return
        if (!hasPerm()) { toast("請先允許「存取所有檔案」，回來再按一次"); requestPerm(); return }
        val sel = selectionFor(kind)
        if (kind == Pending.SELECTED && sel.isEmpty()) { toast("請先勾選要解的檔案"); return }
        if (password == null && a.entries.any { it.encrypted && it.index in sel }) {
            pending = kind; setOpen { it.copy(phase = Phase.PASSWORD, pwError = false) }; return
        }
        runExtract(kind, sel)
    }

    private fun runExtract(kind: Pending, sel: Set<Int>) {
        val a = arc ?: return
        val dest = uniqueDir(outRoot(), baseName(arcName))
        lastDest = dest
        val total = a.entries.filter { it.index in sel && !it.isDir }.let { l -> if (l.any { it.size < 0 }) 0L else l.sumOf { it.size } }
        cancelFlag = false
        setOpen { it.copy(phase = Phase.WORKING, progName = "", progDone = 0, progTotal = total) }
        val done = AtomicLong(0)
        val written = ArrayList<String>()
        val prog = object : Progress {
            @Volatile var curName = ""
            var lastPost = 0L
            override fun file(name: String) { curName = name; written += File(dest, safePath(name)).absolutePath; post(true) }
            override fun bytes(n: Long) { done.addAndGet(n); post(false) }
            override val cancelled get() = cancelFlag
            fun post(force: Boolean) {
                val now = SystemClock.uptimeMillis()
                if (!force && now - lastPost < 150) return
                lastPost = now
                val d = done.get(); val nm = curName.substringAfterLast('/')
                runOnUiThread { setOpen { if (it.phase == Phase.WORKING) it.copy(progName = nm, progDone = d) else it } }
            }
        }
        scope.launch {
            try {
                val count = withContext(Dispatchers.IO) { dest.mkdirs(); a.extract(sel, dest, password, prog) }
                // 讓相簿、我的檔案馬上看得到
                try { MediaScannerConnection.scanFile(applicationContext, written.toTypedArray(), null, null) } catch (_: Exception) {}
                setOpen { it.copy(phase = Phase.DONE, doneCount = count, dest = destLabel(dest)) }
            } catch (e: Cancelled) {
                withContext(Dispatchers.IO) { dest.deleteRecursively() }
                setOpen { it.copy(phase = Phase.BROWSE) }
                toast("已取消")
            } catch (e: NeedPassword) {
                withContext(Dispatchers.IO) { dest.deleteRecursively() }
                pending = kind; setOpen { it.copy(phase = Phase.PASSWORD, pwError = false) }
            } catch (e: WrongPassword) {
                withContext(Dispatchers.IO) { dest.deleteRecursively() }
                password = null; pending = kind; setOpen { it.copy(phase = Phase.PASSWORD, pwError = true) }
            } catch (e: Throwable) {
                setOpen { it.copy(phase = Phase.ERROR, error = friendly(e)) }
            }
        }
    }

    private fun submitPassword(pw: String) {
        password = pw
        when (pending) {
            Pending.OPEN -> { setOpen { it.copy(phase = Phase.LOADING) }; loadArchive() }
            Pending.ALL, Pending.SELECTED -> runExtract(pending, selectionFor(pending))
            Pending.NONE -> setOpen { it.copy(phase = Phase.BROWSE) }
        }
    }

    private fun openFolder() {
        val dir = lastDest ?: return
        val root = Environment.getExternalStorageDirectory().absolutePath
        val rel = dir.absolutePath.removePrefix("$root/")
        val tries = listOf(
            // 三星「我的檔案」
            Intent("samsung.myfiles.intent.action.LAUNCH_MY_FILES").putExtra("samsung.myfiles.intent.extra.START_PATH", dir.absolutePath),
            Intent(Intent.ACTION_VIEW).setDataAndType(
                DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$rel"),
                DocumentsContract.Document.MIME_TYPE_DIR,
            ).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            Intent(Intent.ACTION_VIEW).setDataAndType(
                DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$rel"),
                "resource/folder",
            ),
        )
        for (i in tries) {
            try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (_: Exception) {}
        }
        toast("請到「我的檔案」→ 下載 → 解壓縮 裡找")
    }

    // ───────────── 返回 ─────────────

    private fun goBack() {
        val o = ui.open ?: return
        when {
            o.phase == Phase.WORKING -> {}
            o.phase == Phase.BROWSE && o.dir.isNotEmpty() -> setOpen { it.copy(dir = it.dir.substringBeforeLast('/', "")) }
            o.phase == Phase.PASSWORD && pending != Pending.OPEN && arc != null -> setOpen { it.copy(phase = Phase.BROWSE) }
            else -> { closeArc(); ui = ui.copy(open = null); refresh() }
        }
    }

    private fun closeArc() {
        arc?.close(); arc = null
    }
}
