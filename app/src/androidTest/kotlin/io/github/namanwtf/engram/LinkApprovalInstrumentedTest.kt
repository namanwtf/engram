package io.github.namanwtf.engram

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.link.LinkApprovalActivity
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** The approval screen only works for an app that started it for a result: opened any other way there is no caller, so no approval. */
@RunWith(AndroidJUnit4::class)
class LinkApprovalInstrumentedTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun withoutAnIdentifiedCallerNothingCanBeApproved() {
        val intent = Intent(ctx, LinkApprovalActivity::class.java).putExtra(LinkApprovalActivity.EXTRA_DATA_CLASS, "memory.read.sensitive")
        // started with startActivity, not for a result: Android names no calling package, so there is nobody to approve
        ActivityScenario.launch<LinkApprovalActivity>(intent).use { s ->
            s.onActivity { a -> assertNull(a.callingPackage); assertNull(a.identifiedCaller) }
        }
    }
}
