package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `open(uri)` with a one-time `?once=` token (D360): the token is the whole grant and is checked first; a bad, used, expired, other-app
 * or other-file token answers exactly as an unknown id (NotFound), or Locked while Engram is locked. No data class is looked at.
 */
class LinkOnceTokenTest {
    private val atom = "io.github.namanwtf.atom"
    private val atomCert = "ab".repeat(32)
    private val app = Caller(10002, listOf(CallerPackage(atom, setOf(atomCert))))
    private val tokens = CapabilityTokens()

    private class Host(val f: StoreFixture, var locked: Boolean = false) : LinkHost {
        override fun store(): MemoryStore? = if (locked) null else f.store
        override fun enqueue(capture: NewCapture) {}
        override fun now() = f.clock
    }

    private lateinit var f: StoreFixture
    private lateinit var host: Host
    private lateinit var handler: LinkHandler
    private lateinit var itemId: String

    private fun setUp(): String {
        f = StoreFixture()
        host = Host(f)
        handler = LinkHandler(host, TrustPolicy(emptyList()), "0.1.0", tokens = tokens)
        f.store.consents.set(CaptureSource.SCREENSHOT.wire, true)
        itemId = f.note("", source = CaptureSource.SCREENSHOT, kind = ItemKind.SCREENSHOT, attachments = listOf(NewAttachment("image", "image/png", ByteArray(500) { 1 })))
        return f.store.getItem(itemId)!!.attachments.single().id
    }

    private fun uri(att: String, token: String) = "engram://file/$att${CapabilityTokens.ONCE_PARAM}$token"

    @Test fun aValidTokenServesWithoutAnyGrant() {
        val att = setUp()
        // the app holds no read grant at all: without a token it is denied
        assertTrue(handler.openFile("engram://file/$att", app) is LinkHandler.FileResult.Denied, "no grant, no token: denied")
        // with a token it is served, the token being the whole grant
        val token = tokens.mint(att, atom, atomCert, 60_000, f.clock)
        val ok = handler.openFile(uri(att, token), app)
        assertTrue(ok is LinkHandler.FileResult.Ok, "a valid token serves the file: $ok")
        assertEquals(500, (ok as LinkHandler.FileResult.Ok).size)
        ok.close()
    }

    @Test fun aUsedTokenThenFailsAsAnUnknownId() {
        val att = setUp()
        val token = tokens.mint(att, atom, atomCert, 60_000, f.clock)
        (handler.openFile(uri(att, token), app) as LinkHandler.FileResult.Ok).close()
        assertEquals(LinkHandler.FileResult.NotFound, handler.openFile(uri(att, token), app), "a used token is gone")
    }

    @Test fun aBadOrOtherAppOrExpiredTokenIsNotFound() {
        val att = setUp()
        // unknown token
        assertEquals(LinkHandler.FileResult.NotFound, handler.openFile(uri(att, "3q2-7wE1Ylm0Kd9xQe4ZJw"), app))
        // malformed token characters
        assertEquals(LinkHandler.FileResult.NotFound, handler.openFile(uri(att, "bad token!"), app))
        // another app's attempt does not even consume the token
        val token = tokens.mint(att, atom, atomCert, 60_000, f.clock)
        val other = Caller(10003, listOf(CallerPackage("com.evil.app", setOf("cd".repeat(32)))))
        assertEquals(LinkHandler.FileResult.NotFound, handler.openFile(uri(att, token), other))
        // expired
        val short = tokens.mint(att, atom, atomCert, 1_000, f.clock)
        f.clock += 2_000
        assertEquals(LinkHandler.FileResult.NotFound, handler.openFile(uri(att, short), app))
        // and the real app's still-live token continues to work
        assertTrue(handler.openFile(uri(att, token), app) is LinkHandler.FileResult.Ok)
    }

    @Test fun aTokenWhileLockedIsLockedNotFound() {
        val att = setUp()
        val token = tokens.mint(att, atom, atomCert, 60_000, f.clock)
        host.locked = true
        assertEquals(LinkHandler.FileResult.Locked, handler.openFile(uri(att, token), app), "a token while locked answers Locked, as any id does")
    }

    @Test fun aTokenForAnAbsentFileIsNotFound() {
        setUp()
        val token = tokens.mint("NOSUCHATTACHMENT", atom, atomCert, 60_000, f.clock)
        assertEquals(LinkHandler.FileResult.NotFound, handler.openFile(uri("NOSUCHATTACHMENT", token), app))
    }

    @Test fun aValidTokenServesEvenASensitiveItem() {
        // the token is the whole grant; sensitivity is decided by the caller at mint time, not re-checked in open (M3 / D448). A sensitive
        // item — which the data-class path would refuse without READ_SENSITIVE — is served on a valid token. The caller must gate the mint.
        val att = setUp()
        f.store.setImageText(itemId, null, "zebrapass Your OTP is 482913. Do not share it.", 0.9f, "t")
        assertEquals(Sensitivity.SENSITIVE, f.store.getItem(itemId)!!.sensitivity)
        // no grant of any class is given to the app
        val token = tokens.mint(att, atom, atomCert, 60_000, f.clock)
        val ok = handler.openFile(uri(att, token), app)
        assertTrue(ok is LinkHandler.FileResult.Ok, "a valid token serves a sensitive item: gating is at mint time: $ok")
        (ok as LinkHandler.FileResult.Ok).close()
    }
}
