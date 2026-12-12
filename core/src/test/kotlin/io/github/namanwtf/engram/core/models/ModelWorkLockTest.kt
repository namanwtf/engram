package io.github.namanwtf.engram.core.models

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelWorkLockTest {
    private val never = { false }

    @Test fun twoKindsNeverHoldAtOnce() {
        val lock = ModelWorkLock()
        val speech = assertNotNull(lock.acquire(ModelWork.SPEECH, onDemand = false, shouldStop = never))
        assertNull(lock.tryAcquire(ModelWork.OCR), "OCR may not start while speech holds the models")
        assertEquals(ModelWork.SPEECH, lock.holder)
        speech.close()
        assertNull(lock.holder)
        val ocr = assertNotNull(lock.tryAcquire(ModelWork.OCR))
        assertNull(lock.tryAcquire(ModelWork.SPEECH))
        ocr.close()
        ocr.close() // closing twice does not free someone else's hold
        assertNull(lock.holder)
    }

    @Test fun workOfTheSameKindShares() {
        val lock = ModelWorkLock()
        val job = assertNotNull(lock.tryAcquire(ModelWork.OCR))
        val now = assertNotNull(lock.acquire(ModelWork.OCR, onDemand = true, shouldStop = never))
        job.close()
        assertEquals(ModelWork.OCR, lock.holder, "still held by the on-demand reading")
        assertNull(lock.tryAcquire(ModelWork.SPEECH))
        now.close()
        assertNotNull(lock.tryAcquire(ModelWork.SPEECH))
    }

    @Test fun theSecondJobWaitsAndRunsWhenTheFirstEnds() {
        val lock = ModelWorkLock()
        val inside = AtomicInteger()
        val overlap = AtomicBoolean(false)
        val ocr = assertNotNull(lock.acquire(ModelWork.OCR, false, shouldStop = never))
        inside.incrementAndGet()
        val started = CountDownLatch(1)
        val got = CountDownLatch(1)
        val t = thread {
            started.countDown()
            lock.acquire(ModelWork.SPEECH, false, shouldStop = never)!!.use {
                if (inside.incrementAndGet() != 1) overlap.set(true)
                got.countDown()
                inside.decrementAndGet()
            }
        }
        started.await()
        assertFalse(got.await(150, TimeUnit.MILLISECONDS), "speech waits while OCR holds")
        inside.decrementAndGet()
        ocr.close()
        assertTrue(got.await(5, TimeUnit.SECONDS), "and runs once OCR is done")
        t.join()
        assertFalse(overlap.get())
    }

    @Test fun aWaitingJobEndsWithoutHoldingWhenItIsStopped() {
        val lock = ModelWorkLock()
        val ocr = assertNotNull(lock.tryAcquire(ModelWork.OCR))
        val stop = AtomicBoolean(false)
        var result: ModelWorkLock.Lease? = null
        var returned = false
        val waiting = CountDownLatch(1)
        val t = thread { waiting.countDown(); result = lock.acquire(ModelWork.SPEECH, false) { stop.get() }; returned = true }
        waiting.await()
        Thread.sleep(50)
        stop.set(true) // Android stopped the job, or the memory locked
        lock.wake()
        t.join(5_000)
        assertFalse(t.isAlive)
        assertTrue(returned)
        assertNull(result, "nothing is held: the job ends and is run again later")
        assertEquals(ModelWork.OCR, lock.holder)
        ocr.close()
        assertNull(lock.acquire(ModelWork.SPEECH, false) { true }, "a stopped caller never takes the hold")
        assertNull(lock.holder)
    }

    @Test fun theTappedButtonAsksTheOtherJobToGiveWayAndGoesFirst() {
        val lock = ModelWorkLock()
        val job = assertNotNull(lock.acquire(ModelWork.SPEECH, false, shouldStop = never))
        assertFalse(job.giveWay)
        val got = CountDownLatch(1)
        val t = thread { lock.acquire(ModelWork.OCR, onDemand = true, shouldStop = never)!!.use { got.countDown() } }
        val deadline = System.currentTimeMillis() + 5_000
        while (!job.giveWay && System.currentTimeMillis() < deadline) Thread.sleep(5)
        assertTrue(job.giveWay, "the background transcription is asked to stop at its next step")
        // while the person waits, no other background work starts or joins
        assertNull(lock.tryAcquire(ModelWork.SPEECH))
        assertFalse(got.await(50, TimeUnit.MILLISECONDS))
        job.close()
        assertTrue(got.await(5, TimeUnit.SECONDS))
        t.join()
        assertNull(lock.holder)
        // an on-demand holder is never asked to give way
        val now = assertNotNull(lock.acquire(ModelWork.SPEECH, true, shouldStop = never))
        assertFalse(now.giveWay)
        now.close()
    }

    @Test fun aCheckOfNewFilesIsNeverSharedEvenWithItsOwnKind() {
        val lock = ModelWorkLock()
        val job = assertNotNull(lock.acquire(ModelWork.SPEECH, onDemand = false, shouldStop = never)) // tiny is loaded and running
        val probed = CountDownLatch(1)
        val probe = thread { lock.acquire(ModelWork.SPEECH, onDemand = true, exclusive = true, shouldStop = never)!!.use { probed.countDown(); Thread.sleep(50) } }
        assertFalse(probed.await(100, TimeUnit.MILLISECONDS), "the check waits: it would load base next to the running tiny")
        assertNull(lock.tryAcquire(ModelWork.SPEECH), "and no new background hold is given while it waits")
        job.close()
        assertTrue(probed.await(5, TimeUnit.SECONDS))
        // while the check holds, nobody else gets in, not even its own kind
        assertNull(lock.tryAcquire(ModelWork.SPEECH))
        assertNull(lock.tryAcquire(ModelWork.OCR))
        probe.join(5_000)
        assertNull(lock.holder)
        assertNotNull(lock.tryAcquire(ModelWork.SPEECH)).close()
    }

    @Test fun aWaitingCheckAndATapOfTheOtherKindDoNotBlockEachOther() {
        val lock = ModelWorkLock()
        val job = assertNotNull(lock.tryAcquire(ModelWork.SPEECH))
        val order = java.util.Collections.synchronizedList(ArrayList<String>())
        val probe = thread { lock.acquire(ModelWork.SPEECH, onDemand = false, exclusive = true, shouldStop = never)!!.use { order += "check" } }
        Thread.sleep(50)
        val tap = thread { lock.acquire(ModelWork.OCR, onDemand = true, shouldStop = never)!!.use { order += "tap"; Thread.sleep(20) } }
        Thread.sleep(50)
        job.close()
        probe.join(5_000); tap.join(5_000)
        assertFalse(probe.isAlive || tap.isAlive, "neither waits for ever")
        assertEquals(listOf("tap", "check"), order, "the tap goes first, the background check after")
        assertNull(lock.holder)
    }

    @Test fun manyThreadsOfBothKindsNeverOverlap() {
        val lock = ModelWorkLock()
        val inside = HashMap<ModelWork, AtomicInteger>().apply { ModelWork.entries.forEach { put(it, AtomicInteger()) } }
        val overlap = AtomicBoolean(false)
        val exclusiveInside = AtomicBoolean(false)
        val threads = (0 until 16).map { i ->
            val kind = if (i % 2 == 0) ModelWork.SPEECH else ModelWork.OCR
            thread {
                repeat(50) { r ->
                    lock.acquire(kind, onDemand = (i + r) % 3 == 0, exclusive = (i + r) % 7 == 0, shouldStop = never)!!.use { l ->
                        if (exclusiveInside.get() || (l.exclusive && inside.getValue(kind).get() > 0)) overlap.set(true)
                        if (l.exclusive) exclusiveInside.set(true)
                        inside.getValue(kind).incrementAndGet()
                        if (inside.getValue(ModelWork.entries.first { it != kind }).get() > 0) overlap.set(true)
                        Thread.yield()
                        inside.getValue(kind).decrementAndGet()
                        if (l.exclusive) exclusiveInside.set(false)
                    }
                }
            }
        }
        threads.forEach { it.join(30_000) }
        assertTrue(threads.none { it.isAlive })
        assertFalse(overlap.get(), "speech and OCR, or a check and anyone, held the models at the same time")
        assertNull(lock.holder)
    }
}
