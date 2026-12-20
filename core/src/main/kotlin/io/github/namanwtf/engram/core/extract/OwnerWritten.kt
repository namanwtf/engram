package io.github.namanwtf.engram.core.extract

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item

/**
 * What the owner wrote themselves (D182): a typed note, the quick tile, a voice note. A question in it that names someone ("asked Asha
 * to send the deck") is the owner's own ask ([ExtractionContext.ownerWrote]). A share is not in the list: the share sheet cannot tell
 * text the owner typed from text copied out of someone else's message. (Moved here from the open loops, which D421 removed.)
 */
object OwnerWritten {
    val sources: Set<CaptureSource> = setOf(CaptureSource.MANUAL, CaptureSource.TILE, CaptureSource.VOICE)

    fun of(item: Item): Boolean = item.source in sources && item.direction != Direction.INCOMING
}
