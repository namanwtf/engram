package io.github.namanwtf.engram

import io.github.namanwtf.engram.LockTiming.Action
import kotlin.test.Test
import kotlin.test.assertEquals

class LockTimingTest {
    private val grace = LockTiming.SYSTEM_SCREEN_GRACE_MS

    @Test fun leavingLocksAfterThePersonsDelay() {
        val t = LockTiming()
        assertEquals(Action.LockIn(30_000), t.left(1_000, 30_000, unlocked = true))
        assertEquals(Action.Cancel, t.returned(10_000, unlocked = true))
        assertEquals(Action.LockNow, t.left(20_000, 0, unlocked = true))
        assertEquals(Action.Cancel, t.left(30_000, 30_000, unlocked = false))
    }

    @Test fun aFrozenProcessLocksWhenItComesBackLate() {
        val t = LockTiming()
        t.left(1_000, 30_000, unlocked = true)
        assertEquals(Action.LockNow, t.returned(31_000, unlocked = true))
        t.left(40_000, 30_000, unlocked = true)
        assertEquals(Action.Cancel, t.returned(69_999, unlocked = true))
    }

    @Test fun aSystemScreenEngramOpenedIsNotLeavingForTwoMinutes() {
        val t = LockTiming()
        t.allowSystemScreen(1_000)
        // "lock at once" chosen: the picker still gets its time
        assertEquals(Action.LockIn(grace), t.left(1_000, 0, unlocked = true))
        assertEquals(Action.Cancel, t.returned(60_000, unlocked = true))
        // the grace ended with the return: the next leave is a normal one
        assertEquals(Action.LockNow, t.left(70_000, 0, unlocked = true))
    }

    @Test fun theGraceNeverShortensALongerDelay() {
        val t = LockTiming()
        t.allowSystemScreen(0)
        assertEquals(Action.LockIn(300_000), t.left(0, 300_000, unlocked = true))
        assertEquals(grace - 50_000, t.delay(50_000, 0))
        assertEquals(0, t.delay(grace, 0))
    }

    @Test fun theAnswerOfASystemScreenWhileAwayBringsTheNormalDelayBack() {
        // "lock at once": the picker answered while Engram is still in the background, so the lock falls now
        val a = LockTiming()
        a.allowSystemScreen(1_000)
        a.left(1_000, 0, unlocked = true)
        assertEquals(Action.LockNow, a.systemScreenClosed(6_000, 0, unlocked = true))

        // a 30-second delay, 10 seconds already away: 20 seconds are left, not the rest of two minutes
        val b = LockTiming()
        b.allowSystemScreen(1_000)
        assertEquals(Action.LockIn(grace), b.left(1_000, 30_000, unlocked = true))
        assertEquals(Action.LockIn(20_000), b.systemScreenClosed(11_000, 30_000, unlocked = true))
        // and a late return is judged by the normal delay too
        assertEquals(Action.LockNow, b.returned(32_000, unlocked = true))

        // away longer than the delay already: lock now
        val c = LockTiming()
        c.allowSystemScreen(1_000)
        c.left(1_000, 30_000, unlocked = true)
        assertEquals(Action.LockNow, c.systemScreenClosed(46_000, 30_000, unlocked = true))
    }

    @Test fun theAnswerOfASystemScreenAfterTheReturnChangesNothing() {
        // the usual order: Engram is in front again before Android hands over the picker's answer
        val t = LockTiming()
        t.allowSystemScreen(1_000)
        t.left(1_000, 0, unlocked = true)
        assertEquals(Action.Cancel, t.returned(5_000, unlocked = true))
        assertEquals(Action.Keep, t.systemScreenClosed(5_001, 0, unlocked = true))
        // a picker that could not even open: nothing was left, nothing to do, and the grace is gone
        val u = LockTiming()
        u.allowSystemScreen(0)
        assertEquals(Action.Keep, u.systemScreenClosed(1, 0, unlocked = true))
        assertEquals(Action.LockNow, u.left(2, 0, unlocked = true))
        // locked meanwhile (screen off): nothing to re-arm
        val v = LockTiming()
        v.allowSystemScreen(1_000)
        v.left(1_000, 0, unlocked = true)
        assertEquals(Action.Keep, v.systemScreenClosed(1_000, 0, unlocked = false))
    }
}
