package com.wds.storage.remote

import com.wds.storage.remote.CapturePolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class CapturePolicyTest {
    private fun d(
        paused: Boolean = false, sleepPause: Boolean = false, idleSec: Int = 60, since: Long = 0,
        asleep: Boolean = false, off: Boolean = false,
    ) = CapturePolicy.decide(paused, sleepPause, idleSec, since, asleep, off)

    @Test fun activeKeepsRecording() = assertEquals(Action.NONE, d(since = 59_000))

    @Test fun idlePauses() = assertEquals(Action.PAUSE_IDLE, d(since = 60_000))

    @Test fun neverSetting() = assertEquals(Action.NONE, d(idleSec = 0, since = 10_000_000))

    @Test fun screenOffShortensThreshold() {
        assertEquals(Action.NONE, d(off = true, since = 14_000))
        assertEquals(Action.PAUSE_IDLE, d(off = true, since = 15_000))
    }

    @Test fun shortUserLimitWinsOverScreenOff() {
        assertEquals(Action.PAUSE_IDLE, d(idleSec = 10, off = true, since = 10_000))
    }

    @Test fun sleepPausesAfterGraceEvenWhenNeverIdle() {
        assertEquals(Action.NONE, d(idleSec = 0, asleep = true, since = 2_000))
        assertEquals(Action.PAUSE_SLEEP, d(idleSec = 0, asleep = true, since = 3_000))
    }

    @Test fun resumesWhenDeviceWakes() {
        assertEquals(Action.NONE, d(paused = true, sleepPause = true, asleep = true))
        assertEquals(Action.RESUME_WAKE, d(paused = true, sleepPause = true, asleep = false))
    }

    @Test fun idlePauseOnlyResumesByInput() =
        assertEquals(Action.NONE, d(paused = true, sleepPause = false, asleep = false, since = 999_999))

    @Test fun idleChoicesCycle() {
        assertEquals(60, CapturePolicy.nextIdleChoice(30))
        assertEquals(30, CapturePolicy.nextIdleChoice(0))
        assertEquals(30, CapturePolicy.nextIdleChoice(45)) // giá trị lạ về mức đầu
    }
}
