package io.github.namanwtf.engram.ui.privacy

import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.ui.state.AiModel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A setting that was changed has no "Allowed" or "Refused" in the activity log, whoever changed it; a request keeps its outcome. */
class AuditOutcomeTest {
    @Test fun aSettingChangeHasNoOutcome() {
        assertFalse(showsOutcome(EXTRA_AUDIT_ACTION), "an extra switched before D420, still read from the activity log")
        assertFalse(showsOutcome(AiModel.SETTING))
    }

    @Test fun aRequestKeepsItsOutcome() {
        assertTrue(showsOutcome(AuditAction.AI_GENERATE))
        assertTrue(showsOutcome(AuditAction.REFUSED))
        assertTrue(showsOutcome("link_allowed"))
    }
}
