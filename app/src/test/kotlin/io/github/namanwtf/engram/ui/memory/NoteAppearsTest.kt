package io.github.namanwtf.engram.ui.memory

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.AtomDigest
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Link
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.screens.FakeItemActions
import io.github.namanwtf.engram.ui.state.ItemDetail
import io.github.namanwtf.engram.ui.state.ItemLoad
import io.github.namanwtf.engram.ui.state.LinkView
import io.github.namanwtf.engram.ui.state.RelatedView
import io.github.namanwtf.engram.ui.state.relatedViews
import io.github.namanwtf.engram.core.store.RelatedNote
import io.github.namanwtf.engram.ui.theme.EngramTheme
import io.github.namanwtf.engram.ui.theme.NoteTokens
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * D430: "Appears in" shows what the note is linked to, each once, people first, with how many notes it is in; a tap searches for it.
 * "Related notes" lists the newest notes sharing something with it; a tap opens one. A cut link or a rejected entity never shows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class NoteAppearsTest {
    @get:Rule val rule = createComposeRule()

    private fun text(id: Int, vararg args: Any) = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)
    private fun plural(id: Int, n: Int, vararg args: Any) = ApplicationProvider.getApplicationContext<Application>().resources.getQuantityString(id, n, *args)

    private val at = 1_765_000_000_000L

    private fun note(id: String = "i1", title: String = "Dinner at Toit", type: NoteType = NoteType.NOTE, createdAt: Long = at) = Item(
        id = id, kind = ItemKind.NOTE, source = CaptureSource.MANUAL, createdAt = createdAt, updatedAt = createdAt, title = "",
        text = "Words of $id\nand more", dueAt = null, sensitivity = Sensitivity.PERSONAL, direction = Direction.SELF, sender = null,
        app = null, thread = null, state = "active", type = type, atom = AtomDigest(title, "", "m"),
    )

    private fun link(entity: String, name: String?, type: EntityType?, state: UserState = UserState.AUTO) = LinkView(
        Link("l-$entity-$state", "item", "i1", "mentions", "entity", entity, 0.9f, "i1", null, "extractor:rules", state), name, entity, type,
    )

    private fun detail(links: List<LinkView> = emptyList(), counts: Map<String, Int> = emptyMap(), related: List<RelatedView> = emptyList()) =
        ItemDetail(note(), emptyList(), links, emptyList(), entityCounts = counts, related = related)

    // ---- what is listed ---------------------------------------------------------------------------------------------------------

    @Test fun eachOncePeopleFirstWithTheirCounts() {
        val d = detail(
            links = listOf(
                link("e-proj", "Flat move", EntityType.PROJECT), link("e-toit", "Toit", EntityType.ORG), link("e-place", "Indiranagar", EntityType.PLACE),
                link("e-riya", "Riya Sharma", EntityType.PERSON), link("e-riya", "Riya Sharma", EntityType.PERSON), link("e-asha", "Asha", EntityType.PERSON),
            ),
            counts = mapOf("e-riya" to 9, "e-toit" to 2, "e-place" to 0),
        )
        assertEquals(
            listOf(
                Appearance("e-riya", "Riya Sharma", EntityType.PERSON, 9), Appearance("e-asha", "Asha", EntityType.PERSON, 1),
                Appearance("e-place", "Indiranagar", EntityType.PLACE, 1), Appearance("e-toit", "Toit", EntityType.ORG, 2),
                Appearance("e-proj", "Flat move", EntityType.PROJECT, 1),
            ),
            NoteAppears.of(d),
        )
    }

    @Test fun aCutLinkARejectedEntityOrANamelessOneNeverShows() {
        val d = detail(
            links = listOf(
                link("e-riya", "Riya", EntityType.PERSON, UserState.REJECTED), link("e-gone", null, EntityType.ORG), link("e-blank", "  ", EntityType.PLACE),
                link("e-untyped", "Thing", null), LinkView(Link("l-x", "item", "i1", "mentions", "entity", "e-x", 0.9f, "i1", null, "rules", UserState.AUTO), "No id", null, EntityType.ORG),
                link("e-toit", " Toit ", EntityType.ORG),
            ),
        )
        assertEquals(listOf(Appearance("e-toit", "Toit", EntityType.ORG, 1)), NoteAppears.of(d))
    }

    // ---- on the screen ----------------------------------------------------------------------------------------------------------

    private val searched = ArrayList<String>()
    private val opened = ArrayList<String>()

    private fun show(d: ItemDetail) = rule.setContent {
        EngramTheme(dark = false) {
            NoteContent(d.item.id, ItemLoad.Ready(d), FakeItemActions(), onBack = {}, onSearch = { searched += it }, onGone = {}, onOpenNote = { opened += it })
        }
    }

    @Test fun appearsInSaysHowManyNotesAndATapSearches() {
        show(detail(links = listOf(link("e-riya", "Riya Sharma", EntityType.PERSON), link("e-toit", "Toit", EntityType.ORG)), counts = mapOf("e-riya" to 9, "e-toit" to 1)))
        rule.onNodeWithText(text(R.string.note_appears_in)).performScrollTo().assertExists()
        rule.onNodeWithText(plural(R.plurals.note_appears_notes, 9, text(R.string.note_link_person), 9)).performScrollTo().assertExists()
        rule.onNodeWithText(text(R.string.note_appears_only_here, text(R.string.note_link_org))).performScrollTo().assertExists()
        // any of them searches, not only a person
        // (the facts table names them too; the rows of "Appears in" are the ones that do something)
        rule.onNode(hasText("Toit") and hasClickAction()).performScrollTo().performClick()
        rule.onNode(hasText("Riya Sharma") and hasClickAction()).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf("Toit", "Riya Sharma"), searched)
    }

    @Test fun manyAreCutWithACount() {
        val links = (1..NoteTokens.MaxAppearsIn + 2).map { link("e-$it", "Person $it", EntityType.PERSON) }
        show(detail(links = links))
        rule.onNodeWithText("Person ${NoteTokens.MaxAppearsIn}").performScrollTo().assertExists()
        rule.onNodeWithText("Person ${NoteTokens.MaxAppearsIn + 1}").assertDoesNotExist()
        rule.onNodeWithText(plural(R.plurals.note_appears_more, 2, 2)).performScrollTo().assertExists()
    }

    @Test fun relatedNotesSayWhatTheyShareAndATapOpensOne() {
        val dinner = note("i2", "Riya asks about Friday", createdAt = at - 86_400_000)
        val lease = note("i3", "Lease for flat 4B", type = NoteType.DOCUMENT, createdAt = at - 2 * 86_400_000)
        show(detail(links = listOf(link("e-riya", "Riya Sharma", EntityType.PERSON)), related = listOf(RelatedView(dinner, listOf("Riya Sharma", "Toit")), RelatedView(lease, emptyList()))))
        rule.onNodeWithText(text(R.string.note_related)).performScrollTo().assertExists()
        rule.onNodeWithText(text(R.string.note_related_line, "Riya Sharma, Toit", Format.date(dinner.createdAt))).performScrollTo().assertExists()
        rule.onNodeWithText(Format.date(lease.createdAt)).performScrollTo().assertExists()
        rule.onNodeWithText("Lease for flat 4B").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf("i3"), opened)
        assertEquals(emptyList(), searched)
    }

    @Test fun nothingWhenThereIsNothing() {
        show(detail())
        rule.onAllNodesWithText(text(R.string.note_appears_in)).assertCountEquals(0)
        rule.onAllNodesWithText(text(R.string.note_related)).assertCountEquals(0)
    }

    /** The model's last check (D430): a sensitive note is never a related note, even if the store's read let one through. */
    @Test fun aSensitiveNoteIsNeverARelatedNote() {
        val open = note("i2", "Riya asks about Friday")
        val code = note("i3", "Sign-in code").copy(sensitivity = Sensitivity.SENSITIVE)
        val rel = listOf(RelatedNote("i3", listOf("e-bank")), RelatedNote("i2", listOf("e-riya", "e-gone")), RelatedNote("i9", listOf("e-riya")))
        assertEquals(
            listOf(RelatedView(open, listOf("Riya Sharma"))),
            relatedViews(rel, listOf(open, code), mapOf("e-riya" to "Riya Sharma", "e-bank" to "HDFC Bank")),
        )
    }
}
