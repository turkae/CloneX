package com.clonex.app

import com.clonex.app.util.PinHasher
import com.clonex.app.util.ZipUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class UtilTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun pinHashVerifies() {
        val salt = PinHasher.newSalt()
        val h = PinHasher.hash("1234", salt)
        assertTrue(PinHasher.verify("1234", salt, h))
        assertFalse(PinHasher.verify("1235", salt, h))
        assertFalse(PinHasher.newSalt() == salt)
    }

    @Test fun backupRoundTrip() {
        val src = tmp.newFolder("src")
        File(src, "data/databases").mkdirs()
        File(src, "data/databases/a.db").writeText("merhaba")
        File(src, "sdcard/empty").mkdirs()
        val bos = ByteArrayOutputStream()
        ZipUtil.zipDir(src, bos, "CLONEX1|com.x|2|5")
        val dst = tmp.newFolder("dst")
        val header = ZipUtil.unzipTo(dst, ByteArrayInputStream(bos.toByteArray()))
        assertEquals("CLONEX1|com.x|2|5", header)
        assertEquals("merhaba", File(dst, "data/databases/a.db").readText())
        assertTrue(File(dst, "sdcard/empty").isDirectory)
    }

    @Test fun restoreRejectsZipSlip() {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("meta.txt")); z.write("CLONEX1|a|1|1".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("files/../../evil.txt")); z.write("x".toByteArray()); z.closeEntry()
        }
        val dst = tmp.newFolder("safe")
        try {
            ZipUtil.unzipTo(dst, ByteArrayInputStream(bos.toByteArray()))
            fail("zip-slip engellenmeliydi")
        } catch (_: IllegalArgumentException) {}
        assertFalse(File(dst.parentFile, "evil.txt").exists())
    }

    @Test fun restoreStopsOnWrongHeader() {
        val bos = ByteArrayOutputStream()
        ZipUtil.zipDir(tmp.newFolder("s2").also { File(it, "f").writeText("1") }, bos, "CLONEX1|other|1|1")
        val dst = tmp.newFolder("d2")
        ZipUtil.unzipTo(dst, ByteArrayInputStream(bos.toByteArray())) { it.startsWith("CLONEX1|mine|") }
        assertTrue(dst.listFiles().isNullOrEmpty())
    }
}
