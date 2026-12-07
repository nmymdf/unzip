package com.archie.unzip

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 首頁清單上的一個壓縮檔 */
data class ArcFile(val path: String, val name: String, val folder: String, val size: Long, val time: Long)

enum class Phase { LOADING, PASSWORD, BROWSE, WORKING, DONE, ERROR }

/** 壓縮檔裡的資料夾樹狀結構中的一格（資料夾或檔案） */
class Node(val name: String, val path: String, val isDir: Boolean, val size: Long, val files: IntArray)

class Tree(entries: List<Entry>) {
    val children = HashMap<String, List<Node>>()
    val allFiles: IntArray
    val totalSize: Long

    init {
        val dirFiles = LinkedHashMap<String, MutableList<Int>>()
        dirFiles[""] = mutableListOf()
        val fileNodes = ArrayList<Pair<String, Entry>>()
        for (e in entries) {
            val p = e.path.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/")
            if (p.isEmpty()) continue
            val parts = p.split('/')
            val dirDepth = if (e.isDir) parts.size else parts.size - 1
            var cur = ""
            val ancestors = ArrayList<String>()
            ancestors += ""
            for (k in 0 until dirDepth) {
                cur = if (cur.isEmpty()) parts[k] else "$cur/${parts[k]}"
                dirFiles.getOrPut(cur) { mutableListOf() }
                ancestors += cur
            }
            if (!e.isDir) {
                fileNodes += p to e
                for (a in ancestors) dirFiles[a]!!.add(e.index)
            }
        }
        val sizeOf = HashMap<Int, Long>()
        for ((_, e) in fileNodes) sizeOf[e.index] = e.size
        val tmp = HashMap<String, MutableList<Node>>()
        for ((path, files) in dirFiles) {
            if (path.isEmpty()) continue
            val parent = path.substringBeforeLast('/', "")
            tmp.getOrPut(parent) { mutableListOf() } +=
                Node(path.substringAfterLast('/'), path, true, files.sumOf { maxOf(0L, sizeOf[it] ?: 0L) }, files.toIntArray())
        }
        for ((path, e) in fileNodes) {
            val parent = path.substringBeforeLast('/', "")
            tmp.getOrPut(parent) { mutableListOf() } +=
                Node(path.substringAfterLast('/'), path, false, e.size, intArrayOf(e.index))
        }
        for ((k, v) in tmp) children[k] = v.sortedWith(compareBy<Node>({ !it.isDir }, { it.name.lowercase() }))
        allFiles = dirFiles[""]!!.toIntArray()
        totalSize = allFiles.sumOf { maxOf(0L, sizeOf[it] ?: 0L) }
    }

    fun list(dir: String): List<Node> = children[dir].orEmpty()
}

data class OpenUi(
    val name: String,
    val phase: Phase,
    val tree: Tree? = null,
    val dir: String = "",
    val selected: Set<Int> = emptySet(),
    val dest: String = "",
    val pwError: Boolean = false,
    val progName: String = "",
    val progDone: Long = 0,
    val progTotal: Long = 0,
    val doneCount: Int = 0,
    val error: String = "",
    val isZip: Boolean = false,
    val charset: String = "自動",
)

data class UiState(
    val version: String = "",
    val hasPermission: Boolean = true,
    val scanning: Boolean = false,
    val files: List<ArcFile> = emptyList(),
    val open: OpenUi? = null,
)

class Actions(
    val grant: () -> Unit = {},
    val refresh: () -> Unit = {},
    val pick: () -> Unit = {},
    val openFile: (ArcFile) -> Unit = {},
    val back: () -> Unit = {},
    val enterDir: (String) -> Unit = {},
    val toggle: (Node) -> Unit = {},
    val toggleAll: () -> Unit = {},
    val extractAll: () -> Unit = {},
    val extractSelected: () -> Unit = {},
    val submitPassword: (String) -> Unit = {},
    val cancel: () -> Unit = {},
    val openFolder: () -> Unit = {},
    val changeCharset: () -> Unit = {},
)

fun fmtSize(b: Long): String = when {
    b < 0 -> "—"
    b < 1024 -> "$b B"
    b < 1024L * 1024 -> "${(b + 512) / 1024} KB"
    b < 1024L * 1024 * 1024 -> {
        val mb = b / 1048576.0
        if (mb < 10) String.format(Locale.US, "%.1f MB", mb) else "${Math.round(mb)} MB"
    }
    else -> String.format(Locale.US, "%.2f GB", b / 1073741824.0)
}

fun fmtDate(t: Long): String = SimpleDateFormat("M/d HH:mm", Locale.TAIWAN).format(Date(t))
