package io.github.namanwtf.engram.vault

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InboxQuotaTest {
    private fun notif(i: Int, size: Long = 2_000) = InboxFile("%08d".format(i) + InboxQuota.NOTIFICATION_SUFFIX, size)
    private fun share(i: Int, size: Long = 2_000) = InboxFile("%08d".format(i) + InboxQuota.SUFFIX, size)

    @Test fun notificationsHaveTheirOwnShareAndTheOldestGoesFirst() {
        val full = (1..InboxQuota.MAX_NOTIFICATION_FILES).map { notif(it) }
        assertEquals(listOf(notif(1).name), InboxQuota.admit(full, 2_000, notification = true))
        // below its share nothing is dropped
        assertEquals(emptyList(), InboxQuota.admit(full.drop(1), 2_000, notification = true))
    }

    @Test fun aNotificationStormNeverBlocksTheUsersOwnCapture() {
        val others = (1..(InboxQuota.MAX_FILES - InboxQuota.MAX_NOTIFICATION_FILES)).map { share(it) }
        val notifications = (1..InboxQuota.MAX_NOTIFICATION_FILES).map { notif(1_000 + it) }
        val inbox = others + notifications
        assertEquals(InboxQuota.MAX_FILES, inbox.size)
        val drop = InboxQuota.admit(inbox, 5_000, notification = false)!!
        assertEquals(listOf(notif(1_001).name), drop, "the oldest notification makes room")
        // a big share that needs more room takes as many notifications as it needs
        val big = InboxQuota.admit(inbox, InboxQuota.MAX_BYTES - others.sumOf { it.size } - 100L * 2_000, notification = false)!!
        assertTrue(big.size >= 200 && big.all { InboxQuota.isNotification(it) })
    }

    @Test fun whenOnlyOtherCapturesFillItNothingIsDropped() {
        val inbox = (1..InboxQuota.MAX_FILES).map { share(it) }
        assertNull(InboxQuota.admit(inbox, 100, notification = false))
        assertNull(InboxQuota.admit(inbox, 100, notification = true))
    }

    @Test fun bytesCountToo() {
        val inbox = listOf(notif(1, InboxQuota.MAX_NOTIFICATION_BYTES - 10), share(2))
        assertEquals(listOf(notif(1).name), InboxQuota.admit(inbox, 100, notification = true))
        assertEquals(emptyList(), InboxQuota.admit(inbox, 100, notification = false))
    }
}
