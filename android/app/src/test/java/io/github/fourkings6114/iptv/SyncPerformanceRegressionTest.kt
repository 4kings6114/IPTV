package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.EpgImportStage
import io.github.fourkings6114.iptv.data.KeyedMutex
import io.github.fourkings6114.iptv.data.SyncSingleFlight
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.file.Files

class SyncPerformanceRegressionTest {
    @Test fun duplicateRefreshesShareWorkAndDoNotCacheCompletedResults() = runBlocking {
        val flight = SyncSingleFlight<Int>()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val first = async { flight.run("pack") { calls++; entered.complete(Unit); release.await(); 7 } }
        entered.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { flight.run("pack") { error("duplicate") } }
        release.complete(Unit)
        assertEquals(7, first.await())
        assertEquals(7, second.await())
        assertEquals(1, calls)
        assertEquals(8, flight.run("pack") { 8 })
    }

    @Test fun unrelatedKeysDoNotBlockAndCancelledWaitersReleaseTheirReference() = runBlocking {
        val locks = KeyedMutex()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = launch { locks.withLock("a") { entered.complete(Unit); release.await() } }
        entered.await()
        val waiter = launch(start = CoroutineStart.UNDISPATCHED) { locks.withLock("a") { error("cancelled waiter") } }
        waiter.cancelAndJoin()
        withTimeout(1000) { locks.withLock("b") { } }
        release.complete(Unit)
        first.join()
        withTimeout(1000) { locks.withLock("a") { } }
    }

    @Test fun guideIsFullyParsedBeforeConsumerAndTemporaryFilesAreRemoved() {
        val directory = Files.createTempDirectory("epg-stage-test").toFile()
        try {
            val xml = """<tv><programme channel="BBC.uk" start="20261205100000 +0000" stop="20261205110000 +0000"><title>خبر &amp; News</title><desc>توضیح</desc></programme></tv>"""
            val input = ByteArrayInputStream(xml.toByteArray())
            val now = 1796464800000L // inside the retained guide window
            EpgImportStage.prepare(input, directory, now) { batches ->
                assertEquals(0, input.available())
                val rows = mutableListOf<io.github.fourkings6114.iptv.data.EpgProgramme>()
                batches { rows.addAll(it) }
                assertEquals(1, rows.size)
                assertEquals("خبر & News", rows.single().title)
                assertEquals("توضیح", rows.single().description)
            }
            assertTrue(directory.walkTopDown().none { it.isFile })
        } finally { directory.deleteRecursively() }
    }

    @Test fun parseOrConsumerFailureNeverLeavesAStageFile() {
        val directory = Files.createTempDirectory("epg-stage-failure").toFile()
        try {
            var consumed = false
            try {
                EpgImportStage.prepare(ByteArrayInputStream("<tv><programme".toByteArray()), directory, 0) {
                    consumed = true
                }
                fail("Malformed XML should fail")
            } catch (expected: Exception) { }
            assertFalse(consumed)
            assertTrue(directory.walkTopDown().none { it.isFile })
            try {
                EpgImportStage.prepare(ByteArrayInputStream("<tv/>".toByteArray()), directory, 0) {
                    throw IllegalStateException("database failure")
                }
                fail("Consumer should fail")
            } catch (expected: IllegalStateException) { }
            assertTrue(directory.walkTopDown().none { it.isFile })
        } finally { directory.deleteRecursively() }
    }
}
