package com.archie.unzip

import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 解壓縮核心的自動測試（在 GitHub Actions 跑） */
class ArchiveTest {
    private val tmp: File = Files.createTempDirectory("t").toFile()
    private val p = object : Progress {
        override fun file(name: String) {}
        override fun bytes(n: Long) {}
        override val cancelled = false
    }

    @Test fun zipUtf8() {
        val z = File(tmp, "a.zip")
        ZipOutputStream(FileOutputStream(z)).use { o ->
            o.putNextEntry(ZipEntry("相片/海邊.txt")); o.write("hello".toByteArray()); o.closeEntry()
            o.putNextEntry(ZipEntry("說明.txt")); o.write("hi".toByteArray()); o.closeEntry()
        }
        val a = openArchive(z, "a.zip", null, null)
        assertEquals(setOf("相片/海邊.txt", "說明.txt"), a.entries.map { it.path }.toSet())
        val out = File(tmp, "out1")
        assertEquals(2, a.extract(a.entries.indices.toSet(), out, null, p))
        assertEquals("hello", File(out, "相片/海邊.txt").readText())
    }

    @Test fun zipBig5Names() {
        val z = File(tmp, "b.zip")
        ZipOutputStream(FileOutputStream(z), charset("Big5")).use { o ->
            o.putNextEntry(ZipEntry("桂林行程.txt")); o.write("x".toByteArray()); o.closeEntry()
        }
        val a = openArchive(z, "b.zip", null, null) as ZipArc
        assertEquals("桂林行程.txt", a.entries[0].path)
    }

    @Test fun zipPassword() {
        val src = File(tmp, "s.txt").apply { writeText("secret") }
        val z = File(tmp, "c.zip")
        ZipFile(z, "1234".toCharArray()).addFile(src, ZipParameters().apply { isEncryptFiles = true; encryptionMethod = EncryptionMethod.AES })
        val a = openArchive(z, "c.zip", null, null)
        assertTrue(a.entries[0].encrypted)
        try { a.extract(setOf(0), File(tmp, "o2"), null, p); fail() } catch (_: NeedPassword) {}
        try { openArchive(z, "c.zip", null, null).extract(setOf(0), File(tmp, "o3"), "9999", p); fail() } catch (_: WrongPassword) {}
        val ok = openArchive(z, "c.zip", null, null)
        assertEquals(1, ok.extract(setOf(0), File(tmp, "o4"), "1234", p))
        assertEquals("secret", File(tmp, "o4/s.txt").readText())
    }

    @Test fun zipSlipBlocked() {
        val z = File(tmp, "d.zip")
        ZipOutputStream(FileOutputStream(z)).use { o -> o.putNextEntry(ZipEntry("../../evil.txt")); o.write(1); o.closeEntry() }
        val a = openArchive(z, "d.zip", null, null)
        val out = File(tmp, "o5")
        a.extract(setOf(0), out, null, p)
        assertTrue(File(out, "evil.txt").exists())
    }

    @Test fun tarGz() {
        val f = File(tmp, "e.tar.gz")
        TarArchiveOutputStream(GzipCompressorOutputStream(FileOutputStream(f))).use { t ->
            t.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            val data = "tar data".toByteArray()
            t.putArchiveEntry(TarArchiveEntry("資料夾/").also { }); t.closeArchiveEntry()
            t.putArchiveEntry(TarArchiveEntry("資料夾/檔案.txt").apply { size = data.size.toLong() }); t.write(data); t.closeArchiveEntry()
        }
        val a = openArchive(f, "e.tar.gz", null, null)
        assertTrue(a is TarArc)
        val out = File(tmp, "o6")
        assertEquals(1, a.extract(a.entries.indices.toSet(), out, null, p))
        assertEquals("tar data", File(out, "資料夾/檔案.txt").readText())
    }

    @Test fun singleGz() {
        val f = File(tmp, "note.txt.gz")
        GzipCompressorOutputStream(FileOutputStream(f)).use { it.write("abc".toByteArray()) }
        val a = openArchive(f, "note.txt.gz", null, null)
        assertTrue(a is SingleArc)
        a.extract(setOf(0), File(tmp, "o7"), null, p)
        assertEquals("abc", File(tmp, "o7/note.txt").readText())
    }

    @Test fun treeBuild() {
        val t = Tree(listOf(Entry(0, "a/b/c.txt", false, 5, false), Entry(1, "d.txt", false, 3, false)))
        assertEquals(listOf("a", "d.txt"), t.list("").map { it.name })
        assertEquals(8L, t.totalSize)
        assertEquals(1, t.list("a/b").size)
    }
}
