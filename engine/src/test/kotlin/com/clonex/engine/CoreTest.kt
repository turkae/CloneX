package com.clonex.engine

import com.clonex.engine.core.CloneInstance
import com.clonex.engine.core.CloneSettings
import com.clonex.engine.core.InstanceStore
import com.clonex.engine.core.ProcessTable
import com.clonex.engine.core.VirtualPaths
import com.clonex.engine.nativeio.RuleBuilder
import com.clonex.engine.stub.StubNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun table(clock: () -> Long = { 1_000_000L }): ProcessTable {
        val d = tmp.newFolder()
        return ProcessTable(java.io.File(d, "t"), java.io.File(d, "l"), clock = clock)
    }

    @Test fun processTableAssignsDistinctSlotsAndReuses() {
        val t = table()
        val a = t.acquire("com.a", 1) { false }
        val b = t.acquire("com.a", 2) { false }
        assertNotEquals(a.index, b.index)
        val again = t.acquire("com.a", 1) { false }
        assertTrue(again.alreadyAssigned)
        assertEquals(a.index, again.index)
    }

    @Test fun processTableEvictsLeastRecentlyUsedWhenFull() {
        var now = 1_000_000L
        val t = table { now }
        val first = t.acquire("p0", 1) { true }
        t.registerPid(first.index, "p0", 1, 100)
        for (i in 1 until ProcessTable.POOL_SIZE) {
            now += 10
            val a = t.acquire("p$i", 1) { true }
            t.registerPid(a.index, "p$i", 1, 100 + i)
        }
        now += 10
        val extra = t.acquire("extra", 1) { true }   // hepsi canli: p0 (en eski) cikarilmali
        assertEquals(first.index, extra.index)
        assertEquals(100, extra.evictedPid)
        assertNull(t.lookup("p0", 1))
    }

    @Test fun processTableReusesDeadProcess() {
        var now = 1_000_000L
        val t = table { now }
        val all = (0 until ProcessTable.POOL_SIZE).map { i ->
            t.acquire("p$i", 1) { true }.also { t.registerPid(it.index, "p$i", 1, 200 + i) }
        }
        now += 5
        val a = t.acquire("new", 1) { pid -> pid != 203 }   // yalnizca pid 203 olu
        assertEquals(all[3].index, a.index)
        assertEquals(0, a.evictedPid)
    }

    @Test fun processTableProtectsFreshPendingAssignment() {
        var now = 1_000_000L
        val t = table { now }
        repeat(ProcessTable.POOL_SIZE) { t.acquire("p$it", 1) { false } }  // pid=0 ama yeni tahsis
        now += 1_000
        val a = t.acquire("x", 1) { false }
        assertTrue(a.evictedPid == 0 && !a.alreadyAssigned)        // LRU secilir, hicbiri olu sayilmaz
        now += ProcessTable.PENDING_GRACE_MS + 1
    }

    @Test fun instanceStoreMultiSlot() {
        val s = InstanceStore(tmp.newFile())
        assertEquals(1, s.nextFreeSlot("com.whatsapp"))
        s.add(CloneInstance("com.whatsapp", 1))
        s.add(CloneInstance("com.whatsapp", 2))
        s.add(CloneInstance("com.instagram.android", 1))
        assertEquals(3, s.nextFreeSlot("com.whatsapp"))
        assertFalse(s.add(CloneInstance("com.whatsapp", 2)))
        assertTrue(s.remove("com.whatsapp", 1))
        assertEquals(1, s.nextFreeSlot("com.whatsapp"))
        assertEquals(2, s.all().size)
    }

    @Test fun nativeRulesRedirectGuestPathsOnly() {
        val paths = VirtualPaths(java.io.File("/data/user/0/com.clonex.app"))
        val rules = RuleBuilder.build(paths, 2, "com.whatsapp")
        val internal = rules.filter { it.from.startsWith("/data/") }
        assertTrue(internal.any { it.from == "/data/data/com.whatsapp" })
        assertTrue(internal.any { it.from == "/data/user/0/com.whatsapp" })
        val root = "/data/user/0/com.clonex.app/virtual/space_2/com.whatsapp/data"
        assertTrue(internal.all { it.to == root || it.to == "$root/code_cache" })
        assertTrue(internal.any { it.from == "/data/user_de/0/com.whatsapp" && it.to == root })
        assertTrue(internal.any { it.from == "/data/user_de/0/com.whatsapp/code_cache" && it.to == "$root/code_cache" })
        val ext = rules.filter { it.from.endsWith("/Android/data/com.whatsapp") }
        assertTrue(ext.any { it.from == "/sdcard/Android/data/com.whatsapp" })
        assertTrue(ext.all { it.to == "/data/user/0/com.clonex.app/virtual/space_2/com.whatsapp/sdcard/data" })
        // sanal koklerin kendisi hicbir kuralin kaynagi olmamali (dongu yok)
        assertTrue(rules.none { it.from.contains("/virtual/") })
    }

    @Test fun settingsRoundTrip() {
        val f = java.io.File(tmp.newFolder(), "s.properties")
        val s = CloneSettings(spoofAndroidId = true, androidId = "abc123", spoofDevice = true, deviceModel = "Pixel 9",
            notificationMode = CloneSettings.NotificationMode.SILENT, label = "WhatsApp #2")
        CloneSettings.save(f, s)
        assertEquals(s, CloneSettings.load(f))
        assertEquals(16, CloneSettings.randomAndroidId().length)
        assertNotEquals(CloneSettings.randomAndroidId(), CloneSettings.randomAndroidId())
    }

    @Test fun stubNamesAndProcessIndex() {
        assertEquals(3, StubNames.processIndex("com.clonex.app:v3", "com.clonex.app"))
        assertNull(StubNames.processIndex("com.clonex.app", "com.clonex.app"))
        assertNull(StubNames.processIndex("com.clonex.app:v8", "com.clonex.app"))
        assertEquals("com.clonex.engine.stub.StubActivityP5SingleTask", StubNames.activity(5, StubNames.ActivityMode.SINGLE_TASK))
        assertEquals("com.clonex.app.vstub.p7", StubNames.providerAuthority("com.clonex.app", 7))
    }

    @Test fun manifestDeclaresEverySubprocessStub() {
        val mf = java.io.File("src/main/AndroidManifest.xml").readText()
        for (i in 0 until StubNames.POOL) {
            assertTrue(mf.contains("android:process=\":v$i\""))
            for (m in StubNames.ActivityMode.values()) assertTrue(mf.contains(StubNames.activity(i, m)))
            assertTrue(mf.contains(StubNames.service(i)))
            assertTrue(mf.contains(StubNames.receiver(i)))
            assertTrue(mf.contains(StubNames.provider(i)))
            assertTrue(mf.contains(StubNames.jobService(i)))
        }
    }

    @Test
    fun processTableSurvivesConcurrentThreadsInOneProcess() {
        // Regresyon: FileChannel.lock() ayni JVM'de baska iplik kilidi tutarken OverlappingFileLockException firlatirdi.
        val t = table()
        val errors = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val threads = (0 until 8).map { n ->
            Thread {
                try { repeat(60) { k -> t.acquire("pkg$n", k % 3) { true }; t.snapshot(); t.lookup("pkg$n", 0) } }
                catch (e: Throwable) { errors.add(e) }
            }
        }
        threads.forEach { it.start() }; threads.forEach { it.join() }
        assertTrue("hatalar: $errors", errors.isEmpty())
    }
}
