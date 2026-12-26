package io.github.namanwtf.engram.core.link

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The one-time capability tokens (D360): once, in time, from the right app, for the file it names, and nothing else. */
class CapabilityTokensTest {
    private val atom = "io.github.namanwtf.atom"
    private val atomCert = "ab".repeat(32)
    private fun caller(pkg: String = atom, cert: String = atomCert) = Caller(10101, listOf(CallerPackage(pkg, setOf(cert))))

    @Test fun aTokenWorksOnceFromTheRightAppForItsFile() {
        val t = CapabilityTokens()
        val token = t.mint("att1", atom, atomCert, 60_000, now = 0)
        assertTrue(t.redeem(token, "att1", caller(), now = 10), "first redeem should work")
        assertFalse(t.redeem(token, "att1", caller(), now = 20), "a token is used up after the first redeem")
        assertEquals(0, t.size())
    }

    @Test fun anotherAppDoesNotUseTheTokenUp() {
        val t = CapabilityTokens()
        val token = t.mint("att1", atom, atomCert, 60_000, now = 0)
        assertFalse(t.redeem(token, "att1", caller("com.evil.app", "cd".repeat(32)), now = 5), "wrong package is refused")
        assertFalse(t.redeem(token, "att1", caller(atom, "cd".repeat(32)), now = 6), "right package wrong certificate is refused")
        assertEquals(1, t.size(), "a refused other-app redeem leaves the token for the right app")
        assertTrue(t.redeem(token, "att1", caller(), now = 7), "the right app can still use it")
    }

    @Test fun anExpiredTokenIsRefused() {
        val t = CapabilityTokens()
        val token = t.mint("att1", atom, atomCert, ttlMs = 1_000, now = 0)
        assertFalse(t.redeem(token, "att1", caller(), now = 1_001), "a token past its deadline is refused")
    }

    @Test fun aTokenForAnotherFileIsRefusedAndStillUsedUp() {
        val t = CapabilityTokens()
        val token = t.mint("att1", atom, atomCert, 60_000, now = 0)
        assertFalse(t.redeem(token, "att2", caller(), now = 10), "a token is only for the file it names")
        assertFalse(t.redeem(token, "att1", caller(), now = 11), "the right-app attempt used it up whatever the outcome")
    }

    @Test fun clearDropsEveryToken() {
        val t = CapabilityTokens()
        val a = t.mint("att1", atom, atomCert, 60_000, now = 0)
        t.mint("att2", atom, atomCert, 60_000, now = 0)
        assertEquals(2, t.size())
        t.clear()
        assertEquals(0, t.size())
        assertFalse(t.redeem(a, "att1", caller(), now = 10), "a cleared token is gone")
    }

    @Test fun anUnknownTokenIsRefused() {
        val t = CapabilityTokens()
        assertFalse(t.redeem("3q2-7wE1Ylm0Kd9xQe4ZJw", "att1", caller(), now = 0))
    }

    @Test fun anExpiredRightAppRedeemStillUsesTheTokenUp() {
        val t = CapabilityTokens()
        val token = t.mint("att1", atom, atomCert, ttlMs = 1_000, now = 0)
        assertFalse(t.redeem(token, "att1", caller(), now = 2_000), "expired")
        assertEquals(0, t.size(), "the right-app attempt consumed the token even though it had expired")
    }

    @Test fun onlyOneOfManyConcurrentRedeemsWins() {
        // the one-time rule must hold under a race: ConcurrentHashMap.remove is the single atomic gate
        repeat(40) {
            val t = CapabilityTokens()
            val token = t.mint("att1", atom, atomCert, 60_000, now = 0)
            val threads = 64
            val start = java.util.concurrent.CountDownLatch(1)
            val done = java.util.concurrent.CountDownLatch(threads)
            val wins = java.util.concurrent.atomic.AtomicInteger(0)
            val pool = java.util.concurrent.Executors.newFixedThreadPool(threads)
            repeat(threads) {
                pool.submit {
                    start.await()
                    if (t.redeem(token, "att1", caller(), now = 1)) wins.incrementAndGet()
                    done.countDown()
                }
            }
            start.countDown()
            done.await()
            pool.shutdown()
            assertEquals(1, wins.get(), "exactly one concurrent redeem may win")
        }
    }

    @Test fun mintedTokensAreTwentyTwoCharsBase64Url() {
        val t = CapabilityTokens()
        val token = t.mint("att1", atom, atomCert, 60_000, now = 0)
        assertEquals(CapabilityTokens.TOKEN_CHARS, token.length)
        assertTrue(token.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }, "base64url, no padding: $token")
    }
}
