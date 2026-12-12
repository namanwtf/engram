package io.github.namanwtf.engram.core.store

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConsentsTest {
    @Test fun anAppSwitchedOffStaysInTheListToBeSwitchedOnAgain() {
        val f = StoreFixture()
        assertTrue(f.store.consents.notificationAppStates().isEmpty())
        f.store.consents.set("notification:com.example.chat", true)
        f.store.consents.set("notification:com.example.mail", true)
        assertEquals(listOf("com.example.chat" to true, "com.example.mail" to true), f.store.consents.notificationAppStates())

        f.store.consents.set("notification:com.example.chat", false)
        // "enabled" apps no longer list it, the full list does, with its state
        assertEquals(listOf("com.example.mail"), f.store.consents.notificationApps())
        assertEquals(listOf("com.example.chat" to false, "com.example.mail" to true), f.store.consents.notificationAppStates())
        assertFalse(f.store.consents.isEnabled("notification:com.example.chat"))

        f.store.consents.set("notification:com.example.chat", true)
        assertEquals(listOf("com.example.chat" to true, "com.example.mail" to true), f.store.consents.notificationAppStates())
    }

    @Test fun otherSourcesAreNotInTheAppList() {
        val f = StoreFixture()
        f.store.consents.set("screenshot", true)
        f.store.consents.set("share", false)
        assertTrue(f.store.consents.notificationAppStates().isEmpty())
    }
}
