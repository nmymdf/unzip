package com.archie.unzip

import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.FileHeader
import net.sf.sevenzipjbinding.ExtractAskMode
import net.sf.sevenzipjbinding.ExtractOperationResult
import net.sf.sevenzipjbinding.IArchiveExtractCallback
import net.sf.sevenzipjbinding.IArchiveOpenCallback
import net.sf.sevenzipjbinding.ICryptoGetTextPassword
import net.sf.sevenzipjbinding.IInArchive
import net.sf.sevenzipjbinding.ISequentialOutStream
import net.sf.sevenzipjbinding.PropID
import net.sf.sevenzipjbinding.SevenZip
import net.sf.sevenzipjbinding.SevenZipException
import net.sf.sevenzipjbinding.impl.RandomAccessFileInStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.charset.Charset

class NeedPassword : Exception()
class WrongPassword : Exception()
class Cancelled : Exception()
class UnsupportedFormat : Exception()

/** 壓縮檔裡的一個項目；index 一定等於它在 entries 清單裡的位置。 */
data class Entry(val index: Int, val path: String, val isDir: Boolean, val size: Long, val encrypted: Boolean)

interface Progress {
    fun file(name: String)
    fun bytes(n: Long)
    val cancelled: Boolean
}

abstract class Archive {
    abstract val entries: List<Entry>
    /** 解出 indices 指定的項目到 dest，回傳寫出的檔案數。 */
    abstract fun extract(indices: Set<Int>, dest: File, password: String?, p: Progress): Int
    open fun close() {}
}

/** 把壓縮檔裡的路徑變安全：不准跳出目的資料夾，去掉手機不能用的字元。 */
fun safePath(raw: String): String {
    val parts = raw.replace('\\', '/').split('/')
        .filter { it.isNotEmpty() && it != "." && it != ".." }
        .map { s -> s.map { c -> if (c < ' ' || c in "\\:*?\"<>|") '_' else c }.joinToString("").trim().ifEmpty { "_" } }
    return parts.joinToString("/").ifEmpty { "未命名" }
}

private fun copy(ins: InputStream, out: OutputStream, p: Progress) {
    val buf = ByteArray(64 * 1024)
    while (true) {
        if (p.cancelled) throw Cancelled()
        val n = ins.read(buf)
        if (n < 0) break
        out.write(buf, 0, n)
        p.bytes(n.toLong())
    }
}

// ───────────────────────── 判斷格式 ─────────────────────────

fun openArchive(file: File, name: String, password: String?, charset: Charset?): Archive {
    val head = ByteArray(512)
    val got = FileInputStream(file).use { readFully(it, head) }
    fun at(off: Int, vararg b: Int) = got >= off + b.size && b.indices.all { head[off + it] == b[it].toByte() }
    return when {
        at(0, 0x50, 0x4B, 0x03, 0x04) || at(0, 0x50, 0x4B, 0x05, 0x06) || at(0, 0x50, 0x4B, 0x07, 0x08) -> ZipArc(file, charset)
        at(0, 0x52, 0x61, 0x72, 0x21) -> SevenArc(file, password, name)                 // Rar!
        at(0, 0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C) -> SevenArc(file, password, name)     // 7z
        at(0, 0x1F, 0x8B) -> compressed(file, name, "gz")
        at(0, 0x42, 0x5A, 0x68) -> compressed(file, name, "bz2")
        at(0, 0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00) -> compressed(file, name, "xz")
        isTar(head, got) -> TarArc(file, null)
        name.lowercase().endsWith(".zip") -> ZipArc(file, charset)
        else -> try { SevenArc(file, password, name) } catch (e: NeedPassword) { throw e } catch (e: WrongPassword) { throw e } catch (e: Throwable) { throw UnsupportedFormat() }
    }
}

private fun readFully(ins: InputStream, buf: ByteArray): Int {
    var total = 0
    while (total < buf.size) {
        val n = ins.read(buf, total, buf.size - total)
        if (n < 0) break
        total += n
    }
    return total
}

private fun isTar(h: ByteArray, n: Int) = n >= 262 && String(h, 257, 5, Charsets.US_ASCII) == "ustar"

private fun decompress(file: File, comp: String?): InputStream {
    val b = BufferedInputStream(FileInputStream(file), 64 * 1024)
    return when (comp) {
        "gz" -> GzipCompressorInputStream(b, true)
        "bz2" -> BZip2CompressorInputStream(b, true)
        "xz" -> XZCompressorInputStream(b, true)
        else -> b
    }
}

private fun compressed(file: File, name: String, comp: String): Archive {
    val head = ByteArray(512)
    val n = decompress(file, comp).use { readFully(it, head) }
    return if (isTar(head, n)) TarArc(file, comp) else SingleArc(file, name, comp)
}

// ───────────────────────── ZIP（zip4j） ─────────────────────────

class ZipArc(private val file: File, wanted: Charset?) : Archive() {
    private val zf: ZipFile
    private val headers: List<FileHeader>
    val usedCharset: Charset
    override val entries: List<Entry>

    init {
        // 中文檔名：先試 UTF-8，有亂碼就改試繁體 Big5、簡體 GBK
        val tries = if (wanted != null) listOf(wanted) else listOf(Charsets.UTF_8, Charset.forName("Big5"), Charset.forName("GBK"))
        var best: Pair<ZipFile, List<FileHeader>>? = null
        var bestBad = Int.MAX_VALUE
        var bestCs = tries.first()
        for (cs in tries) {
            val z = ZipFile(file).apply { charset = cs }
            val hs = z.fileHeaders
            val bad = hs.sumOf { h -> h.fileName.count { it == '\uFFFD' } }
            if (bad < bestBad) { best?.first?.close(); best = z to hs; bestBad = bad; bestCs = cs } else z.close()
            if (bad == 0) break
        }
        zf = best!!.first
        headers = best.second
        usedCharset = bestCs
        entries = headers.mapIndexed { i, h -> Entry(i, h.fileName, h.isDirectory, h.uncompressedSize, h.isEncrypted) }
    }

    override fun extract(indices: Set<Int>, dest: File, password: String?, p: Progress): Int {
        if (password == null && entries.any { it.encrypted && it.index in indices }) throw NeedPassword()
        if (password != null) zf.setPassword(password.toCharArray())
        var count = 0
        for (i in indices.sorted()) {
            if (p.cancelled) throw Cancelled()
            val e = entries[i]
            val out = File(dest, safePath(e.path))
            if (e.isDir) { out.mkdirs(); continue }
            out.parentFile?.mkdirs()
            p.file(e.path)
            try {
                zf.getInputStream(headers[i]).use { ins -> FileOutputStream(out).use { copy(ins, it, p) } }
            } catch (ex: ZipException) {
                out.delete()
                if (e.encrypted || ex.type == ZipException.Type.WRONG_PASSWORD) throw WrongPassword()
                throw ex
            } catch (ex: Cancelled) {
                out.delete(); throw ex
            }
            count++
        }
        return count
    }

    override fun close() { try { zf.close() } catch (_: Exception) {} }
}

// ───────────────────────── 7z / RAR（7-Zip） ─────────────────────────

class SevenArc(private val file: File, password: String?, private val name: String) : Archive() {
    private val raf = RandomAccessFile(file, "r")
    private val arc: IInArchive
    override val entries: List<Entry>

    private class OpenCb(val pw: String?) : IArchiveOpenCallback, ICryptoGetTextPassword {
        var asked = false
        override fun setTotal(files: Long?, bytes: Long?) {}
        override fun setCompleted(files: Long?, bytes: Long?) {}
        override fun cryptoGetTextPassword(): String { asked = true; return pw ?: "" }
    }

    init {
        val cb = OpenCb(password)
        arc = try {
            SevenZip.openInArchive(null, RandomAccessFileInStream(raf), cb)
        } catch (e: SevenZipException) {
            raf.close()
            if (cb.asked) { if (password == null) throw NeedPassword() else throw WrongPassword() }
            throw e
        } catch (e: Throwable) {
            raf.close(); throw e
        }
        val fallback = name.substringBeforeLast('.').ifEmpty { "檔案" }
        entries = (0 until arc.numberOfItems).map { i ->
            Entry(
                i,
                (arc.getProperty(i, PropID.PATH) as? String)?.takeIf { it.isNotBlank() } ?: fallback,
                arc.getProperty(i, PropID.IS_FOLDER) == true,
                (arc.getProperty(i, PropID.SIZE) as? Number)?.toLong() ?: -1L,
                arc.getProperty(i, PropID.ENCRYPTED) == true,
            )
        }
    }

    override fun extract(indices: Set<Int>, dest: File, password: String?, p: Progress): Int {
        val needPw = entries.any { it.encrypted && it.index in indices }
        if (needPw && password == null) throw NeedPassword()
        var count = 0
        var failed = false
        var cur: FileOutputStream? = null
        var curFile: File? = null
        val cb = object : IArchiveExtractCallback, ICryptoGetTextPassword {
            override fun cryptoGetTextPassword(): String = password ?: ""
            override fun setTotal(total: Long) {}
            override fun setCompleted(complete: Long) { if (p.cancelled) throw SevenZipException("cancel") }
            override fun prepareOperation(mode: ExtractAskMode?) {}
            override fun getStream(index: Int, mode: ExtractAskMode?): ISequentialOutStream? {
                if (mode != ExtractAskMode.EXTRACT) return null
                val e = entries[index]
                val out = File(dest, safePath(e.path))
                if (e.isDir) { out.mkdirs(); return null }
                out.parentFile?.mkdirs()
                p.file(e.path)
                val fos = FileOutputStream(out)
                cur = fos; curFile = out
                return ISequentialOutStream { data ->
                    if (p.cancelled) throw SevenZipException("cancel")
                    fos.write(data)
                    p.bytes(data.size.toLong())
                    data.size
                }
            }
            override fun setOperationResult(r: ExtractOperationResult?) {
                val f = cur ?: return
                f.close()
                if (r == ExtractOperationResult.OK) count++ else { failed = true; curFile?.delete() }
                cur = null; curFile = null
            }
        }
        try {
            arc.extract(indices.sorted().toIntArray(), false, cb)
        } catch (e: SevenZipException) {
            cur?.close(); curFile?.delete()
            if (p.cancelled) throw Cancelled()
            if (needPw) throw WrongPassword()
            throw e
        }
        if (failed) {
            if (needPw) throw WrongPassword()
            throw IOException("有部分檔案損壞，無法完整解出")
        }
        return count
    }

    override fun close() {
        try { arc.close() } catch (_: Exception) {}
        try { raf.close() } catch (_: Exception) {}
    }
}

// ───────────────────────── tar / tar.gz / tar.bz2 / tar.xz ─────────────────────────

class TarArc(private val file: File, private val comp: String?) : Archive() {
    private val skip = HashSet<Int>()
    override val entries: List<Entry>

    init {
        val list = ArrayList<Entry>()
        TarArchiveInputStream(decompress(file, comp)).use { t ->
            while (true) {
                val e = t.nextEntry ?: break
                val i = list.size
                if (!e.isDirectory && !e.isFile) skip += i
                list += Entry(i, e.name, e.isDirectory, if (e.isFile) e.size else 0L, false)
            }
        }
        entries = list
    }

    override fun extract(indices: Set<Int>, dest: File, password: String?, p: Progress): Int {
        var count = 0
        TarArchiveInputStream(decompress(file, comp)).use { t ->
            var i = 0
            while (true) {
                val e = t.nextEntry ?: break
                val idx = i++
                if (idx !in indices || idx in skip) continue
                if (p.cancelled) throw Cancelled()
                val out = File(dest, safePath(e.name))
                if (e.isDirectory) { out.mkdirs(); continue }
                out.parentFile?.mkdirs()
                p.file(e.name)
                try {
                    FileOutputStream(out).use { copy(t, it, p) }
                } catch (ex: Exception) { out.delete(); throw ex }
                count++
            }
        }
        return count
    }
}

// ───────────────────────── 單一檔案 .gz / .bz2 / .xz ─────────────────────────

class SingleArc(private val file: File, name: String, private val comp: String) : Archive() {
    private val outName = name.replace(Regex("\\.(gz|bz2|xz)$", RegexOption.IGNORE_CASE), "")
        .let { if (it == name) "$name.out" else it }
    override val entries = listOf(Entry(0, outName, false, -1L, false))

    override fun extract(indices: Set<Int>, dest: File, password: String?, p: Progress): Int {
        val out = File(dest, safePath(outName))
        out.parentFile?.mkdirs()
        p.file(outName)
        try {
            decompress(file, comp).use { ins -> FileOutputStream(out).use { copy(ins, it, p) } }
        } catch (ex: Exception) { out.delete(); throw ex }
        return 1
    }
}
