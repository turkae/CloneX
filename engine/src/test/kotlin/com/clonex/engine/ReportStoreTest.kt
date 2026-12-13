package com.clonex.engine

import com.clonex.engine.diag.ReportStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ReportStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store() = ReportStore(File(tmp.newFolder(), "reports"))

    @Test fun emptyStoreHasNoReport() {
        assertNull(store().combined())
    }

    @Test fun singleReportIsReturnedAsIs() {
        val s = store()
        s.write("Klon Çökme Tanılama Raporu\nKÖK NEDEN: A")
        assertEquals("Klon Çökme Tanılama Raporu\nKÖK NEDEN: A", s.combined()!!.text)
    }

    @Test fun burstIsMergedWithRootCauseFirst() {
        val s = store()
        val f1 = s.write("Klon Çökme Tanılama Raporu\nKÖK NEDEN: yutulan asil hata", now = 1000)
        val f2 = s.write("Klon Çökme Tanılama Raporu\nKÖK NEDEN: IllegalStateException: Can't start activity that is not stopped.\nSon günlük satırları:\ngürültü", now = 2000)
        f1.setLastModified(1_000_000L); f2.setLastModified(1_005_000L)
        val c = s.combined()!!.text
        assertTrue(c.startsWith("Klon Çökme Tanılama Raporu\nKÖK NEDEN: yutulan asil hata"))
        assertTrue(c.contains("Sonraki rapor 2/2"))
        assertTrue(c.contains("not stopped"))
        assertTrue(!c.contains("gürültü"))    // logcat kuyrugu sonraki raporlardan kirpilir
    }

    @Test fun oldReportsOutsideBurstAreIgnored() {
        val s = store()
        val old = s.write("eski rapor")
        val new = s.write("yeni rapor")
        old.setLastModified(1_000_000L); new.setLastModified(1_000_000L + 10 * 60_000L)
        assertEquals("yeni rapor", s.combined()!!.text)
    }
}
