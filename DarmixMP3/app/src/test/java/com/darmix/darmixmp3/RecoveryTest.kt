package com.darmix.darmixmp3

import com.darmix.darmixmp3.engine.DownloadError
import com.darmix.darmixmp3.engine.EngineChannel
import com.darmix.darmixmp3.engine.RecoveryPlan
import com.darmix.darmixmp3.engine.RecoveryStep
import com.darmix.darmixmp3.engine.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryTest {

    @Test
    fun classifiesErrorWrittenOnTheNextLine() {
        val output = "WARNING: ffmpeg-location does not exist! Continuing without ffmpeg\nERROR: \n" +
            "[download] Got error: [Errno 7] No address associated with hostname. Giving up after 5 retries\n"
        assertEquals(DownloadError.NETWORK, DownloadError.classify(output))
    }

    @Test
    fun ignoresWarningsWhenThereIsAnError() {
        val output = "WARNING: [youtube] timed out. Retrying (1/3)...\nERROR: [youtube] x: Private video"
        assertEquals(DownloadError.PRIVATE, DownloadError.classify(output))
    }

    @Test
    fun treatsTemporaryLimitAsLimit() {
        val output = "ERROR: [youtube] x: Video unavailable. This content isn't available, try again later."
        assertEquals(DownloadError.BOT_CHECK, DownloadError.classify(output))
    }

    @Test
    fun waitsForNetworkEvenIfTheReasonIsUnclear() {
        val plan = RecoveryPlan()
        assertEquals(RecoveryStep.WaitNetwork, plan.next(DownloadError.ENGINE, false))
        assertEquals(Route.STANDARD, plan.route)
    }

    @Test
    fun exhaustsRoutesThenVersions() {
        val plan = RecoveryPlan()
        assertTrue(plan.next(DownloadError.ENGINE, true) is RecoveryStep.Retry)
        assertEquals(Route.WITHOUT_VISIONOS, plan.route)
        assertTrue(plan.next(DownloadError.ENGINE, true) is RecoveryStep.Retry)
        assertEquals(Route.SIMPLE, plan.route)
        assertEquals(RecoveryStep.Update(EngineChannel.STABLE), plan.next(DownloadError.ENGINE, true))
        assertEquals(RecoveryStep.Update(EngineChannel.NIGHTLY), plan.next(DownloadError.ENGINE, true))
        assertEquals(RecoveryStep.UsePrevious, plan.next(DownloadError.ENGINE, true))
        assertEquals(RecoveryStep.GiveUp, plan.next(DownloadError.ENGINE, true))
    }

    @Test
    fun alwaysEnds() {
        for (reason in DownloadError.entries) {
            for (online in listOf(true, false)) {
                val plan = RecoveryPlan()
                var steps = 0
                while (plan.next(reason, online) != RecoveryStep.GiveUp) {
                    steps++
                    assertTrue("$reason $online", steps < 30)
                }
            }
        }
    }

    @Test
    fun neverInsistsOnPermanentErrors() {
        listOf(DownloadError.PRIVATE, DownloadError.AGE, DownloadError.REGION, DownloadError.UNAVAILABLE)
            .forEach { assertEquals(RecoveryStep.GiveUp, RecoveryPlan().next(it, true)) }
    }
}
