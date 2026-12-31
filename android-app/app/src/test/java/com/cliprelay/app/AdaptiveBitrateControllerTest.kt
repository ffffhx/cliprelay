package com.cliprelay.app

import com.limelight.nvstream.AdaptiveBitrateController
import com.limelight.nvstream.AdaptiveBitrateController.Sample
import org.junit.Assert.*
import org.junit.Test

class AdaptiveBitrateControllerTest {
    private var now = 0L
    private var policy = AdaptiveBitrateController(20_000, 20_000).also { it.onConnected(now) }
    private fun tick(loss: Int = 0, rtt: Int = 20, bytes: Long = policy.bitrateKbps * 100L): Int {
        now += 1_000
        return policy.observe(Sample(now, 1_000, 100, loss, rtt, bytes), now)
    }
    private fun warmup() { repeat(10) { tick() } }
    private fun lower(): Int {
        warmup()
        assertEquals(0, tick(10))
        assertEquals(0, tick(10))
        return tick(10)
    }
    private fun recover(): Int {
        repeat(220) {
            val result = tick()
            if (result != 0) return result
        }
        fail("No recovery after sustained fresh, healthy samples")
        return 0
    }

    @Test fun healthyConnectionRespectsSystemQualityBound() {
        repeat(600) { assertEquals(0, tick()) }
        assertEquals(20_000, policy.bitrateKbps)
    }

    @Test fun staticDesktopNeverTriggersAProbeEvenWhenNetworkIsHealthy() {
        policy = AdaptiveBitrateController(20_000, 40_000).also { it.onConnected(now) }
        repeat(3600) { assertEquals(0, tick(bytes = 50_000)) } // 0.4 Mbps for an hour
        assertEquals(20_000, policy.bitrateKbps)
    }

    @Test fun sustainedVideoDemandCanGrowBeyondTheInitialBudget() {
        policy = AdaptiveBitrateController(20_000, 40_000).also { it.onConnected(now) }
        assertEquals(22_000, recover())
        policy.onConnected(now)
        assertEquals(24_000, recover())
    }

    @Test fun alternatingActiveAndStaticDesktopFramesRecoverWithin25sActiveTime() {
        policy = AdaptiveBitrateController(20_000, 20_000, 1080).also { it.onConnected(now) }
        assertEquals(15_000, lower())
        policy.onConnected(now)
        var recovered = 0
        var activeSeconds = 0
        // Alternate 5s of active scrolling/typing with 5s of static reading (0.4 Mbps).
        // Static clean seconds must pause/preserve healthyMs instead of resetting it to 0.
        repeat(15) {
            repeat(5) {
                if (recovered == 0) {
                    activeSeconds++
                    recovered = tick()
                }
            }
            repeat(5) {
                if (recovered == 0) {
                    assertEquals(0, tick(bytes = 50_000))
                }
            }
        }
        assertEquals(16_500, recovered)
        // Warmup is 10s (first 5s active + 5s static), followed by 25s active healthy intervals.
        assertTrue("Expected recovery within ~30s of active time, took $activeSeconds s", activeSeconds <= 35)
    }

    @Test fun genuineLossOrRttSpikeResetsAccumulatedHealthyRecoveryProgress() {
        policy = AdaptiveBitrateController(20_000, 20_000, 1080).also { it.onConnected(now) }
        assertEquals(15_000, lower())
        policy.onConnected(now)
        warmup()
        // Accumulate 20s of active healthy time (below 25s threshold).
        repeat(20) { assertEquals(0, tick()) }
        // A genuine loss spike resets healthyMs back to 0.
        assertEquals(0, tick(loss = 5))
        // Next 20s active is still below 25s because healthyMs was reset.
        repeat(20) { assertEquals(0, tick()) }
        assertEquals(15_000, policy.bitrateKbps)
        // Remaining 5s active completes the fresh 25s window and recovers.
        var recovered = 0
        repeat(5) { recovered = tick().takeIf { it != 0 } ?: recovered }
        assertEquals(16_500, recovered)
    }

    @Test fun desktop1080pFloorIs3000KbpsAndLowerResolutionsScaleSensibly() {
        val desktop1080 = AdaptiveBitrateController(12_000, 20_000, 1080)
        assertEquals(3_000, desktop1080.floorKbps)
        val hd720 = AdaptiveBitrateController(6_000, 12_000, 720)
        assertEquals(1_500, hd720.floorKbps)
        val sd480 = AdaptiveBitrateController(3_000, 6_000, 480)
        assertEquals(1_000, sd480.floorKbps)
    }

    @Test fun congestionStillLowersBudgetDuringAStaticScene() {
        warmup()
        assertEquals(0, tick(loss = 20, bytes = 50_000))
        assertEquals(12_000, tick(loss = 20, bytes = 50_000))
    }

    @Test fun lowDemandAfterCongestionDoesNotCausePointlessReconnects() {
        lower()
        policy.onConnected(now)
        repeat(3600) { assertEquals(0, tick(bytes = 50_000)) }
        assertEquals(15_000, policy.bitrateKbps)
        assertEquals(16_500, recover())
    }

    @Test fun stableHighLatencyRouteIsNotMistakenForQueueing() {
        policy = AdaptiveBitrateController(20_000, 20_000).also { it.onConnected(now) }
        repeat(600) { assertEquals(0, tick(rtt = 180)) }
    }

    @Test fun sustainedQueueGrowthUnderLoadLowersBudgetBeforeFrameLoss() {
        warmup()
        repeat(4) { assertEquals(0, tick(rtt = 180)) }
        assertEquals(15_000, tick(rtt = 180))
    }

    @Test fun isolatedLatencySpikesDoNotReconnect() {
        warmup()
        repeat(50) {
            repeat(4) { assertEquals(0, tick(rtt = 180)) }
            assertEquals(0, tick())
        }
    }

    @Test fun aProbeIsNotConsideredSuccessfulWhileTheScreenIsIdle() {
        policy = AdaptiveBitrateController(20_000, 40_000).also { it.onConnected(now) }
        assertEquals(22_000, recover())
        policy.onConnected(now)
        repeat(120) { assertEquals(0, tick(bytes = 50_000)) }
        assertEquals(0, tick(loss = 10))
        assertEquals(0, tick(loss = 10))
        assertTrue(tick(loss = 10) in 3_000..20_000)
        policy.onConnected(now)
        repeat(59) { assertEquals(0, tick()) }
    }

    @Test fun transientAndIntermittentLossDoesNotReconnect() {
        warmup()
        repeat(40) {
            assertEquals(0, tick(35))
            assertEquals(0, tick())
        }
    }

    @Test fun startupLossIsIgnored() {
        repeat(9) { assertEquals(0, tick(50)) }
        assertEquals(20_000, policy.bitrateKbps)
    }

    @Test fun sustainedLossLowersRateWithoutChangingCeiling() {
        assertEquals(15_000, lower())
        assertEquals(20_000, policy.ceilingKbps)
    }

    @Test fun severeLossLowersFaster() {
        warmup()
        assertEquals(0, tick(30))
        assertEquals(12_000, tick(30))
    }

    @Test fun reconnectPreservesCooldown() {
        lower()
        policy.onConnected(now)
        repeat(29) { assertEquals(0, tick(10)) }
        assertEquals(11_000, tick(10))
    }

    @Test fun prolongedCongestionStopsAtFloor() {
        warmup()
        val changes = mutableListOf<Pair<Long, Int>>()
        repeat(350) {
            val rate = tick(40)
            if (rate > 0) {
                changes += now to rate
                policy.onConnected(now)
            }
        }
        assertEquals(3_000, policy.bitrateKbps)
        assertTrue(changes.zipWithNext().all { (a, b) -> b.first - a.first >= 30_000 })
        assertTrue(changes.all { it.second >= 3_000 })
    }

    @Test fun lowSystemCeilingIsNeverRaisedToDefaultFloor() {
        policy = AdaptiveBitrateController(500, 500).also { it.onConnected(now) }
        repeat(300) { assertEquals(0, tick(if (it < 100) 50 else 0)) }
        assertEquals(500, policy.bitrateKbps)
    }

    @Test fun aSmallFormatKeepsItsStartingBudgetEvenWithRoomToProbe() {
        policy = AdaptiveBitrateController(500, 1_000).also { it.onConnected(now) }
        assertEquals(500, policy.bitrateKbps)
        repeat(600) { assertEquals(0, tick(bytes = 10_000)) }
    }

    @Test fun recoveryRequires25sHealthyWindowAndSmallStep() {
        lower()
        policy.onConnected(now)
        warmup() // 10th warmup tick is at +10s and records the 1st active healthy second
        repeat(23) { assertEquals(0, tick()) }
        assertEquals(16_500, tick())
        assertEquals(20_000, policy.ceilingKbps)
    }

    @Test fun recoveryNeverExceedsSystemQualityBound() {
        policy = AdaptiveBitrateController(5_000, 5_000).also { it.onConnected(now) }
        assertEquals(3_500, lower())
        policy.onConnected(now)
        assertEquals(4_000, recover())
        policy.onConnected(now)
        assertEquals(4_500, recover())
        policy.onConnected(now)
        assertEquals(5_000, recover())
        repeat(300) { assertEquals(0, tick()) }
    }

    @Test fun failedRecoveryProbeBacksOffAndCapsAt120Seconds() {
        lower()
        policy.onConnected(now)
        val rate = recover()
        assertEquals(16_500, rate)
        policy.onConnected(now)
        var fallback = 0
        repeat(30) { fallback = tick(10).takeIf { it != 0 } ?: fallback }
        assertTrue(fallback in 3_000..15_000)
        policy.onConnected(now)
        // First failed probe backoff is 60s; cannot recover before 60s.
        repeat(59) { assertEquals(0, tick()) }
        val secondProbe = recover()
        assertTrue(secondProbe > fallback)
        // Fail the second probe; backoff doubles to 120s (cap) and never exceeds 120s.
        policy.onConnected(now)
        var secondFallback = 0
        repeat(30) { secondFallback = tick(10).takeIf { it != 0 } ?: secondFallback }
        policy.onConnected(now)
        repeat(119) { assertEquals(0, tick()) }
        assertTrue(tick() > secondFallback)
    }

    @Test fun duplicateAndStaleSamplesCannotAccumulateEvidence() {
        warmup()
        val sample = Sample(now, 1_000, 100, 40, 20, 1_500_000)
        repeat(20) { assertEquals(0, policy.observe(sample, now)) }
        now += 4_000
        assertEquals(0, policy.observe(sample, now))
        assertEquals(0, tick(40))
    }

    @Test fun silenceAndMissingRttDoNotCauseRecovery() {
        lower()
        policy.onConnected(now)
        repeat(300) {
            now += 1_000
            assertEquals(0, policy.observe(null, now))
        }
        repeat(300) { assertEquals(0, tick(rtt = -1)) }
        assertEquals(15_000, policy.bitrateKbps)
    }

    @Test fun highRttWithoutVideoLoadDoesNotCutRateAndBlocksRecovery() {
        lower()
        policy.onConnected(now)
        repeat(300) { assertEquals(0, tick(rtt = 200, bytes = 50_000)) }
        assertEquals(15_000, policy.bitrateKbps)
    }

    @Test fun subMillisecondLanRttAllowsRecovery() {
        lower()
        policy.onConnected(now)
        var recovered = 0
        repeat(220) { recovered = tick(rtt = 0).takeIf { it > 0 } ?: recovered }
        assertEquals(16_500, recovered)
    }

    @Test fun pauseBreaksConsecutiveLossEvidence() {
        warmup()
        tick(10)
        tick(10)
        policy.resetObservation()
        assertEquals(0, tick(10))
        assertEquals(0, tick(10))
        assertEquals(15_000, tick(10))
    }

    @Test fun invalidSamplesCannotTriggerAnAdjustment() {
        warmup()
        repeat(20) {
            now += 1_000
            for (sample in listOf(
                Sample(now, 1_000, 0, 0, 20, 1_500_000), Sample(now, 1_000, 10, 20, 20, 1_500_000),
                Sample(now, 1_000, 100, -1, 20, 1_500_000), Sample(now, 5_000, 100, 40, 20, 1_500_000),
                Sample(now + 1_000, 1_000, 100, 40, 20, 1_500_000), Sample(now, 1_000, 100, 40, 20, -1)
            )) assertEquals(0, policy.observe(sample, now))
        }
        assertEquals(20_000, policy.bitrateKbps)
    }
}
