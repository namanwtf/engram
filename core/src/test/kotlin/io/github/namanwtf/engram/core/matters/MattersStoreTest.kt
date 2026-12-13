package io.github.namanwtf.engram.core.matters

import io.github.namanwtf.engram.core.Timing
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MattersStoreTest {
    private fun StoreFixture.personId(name: String) = store.graph.entities(EntityType.PERSON).first { it.name == name }.id

    @Test fun importantPeopleArePickedOrTypedAndMatchEveryNameOfTheirs() {
        val f = StoreFixture()
        f.note("Can we meet on Monday?", sender = "Asha Sharma")
        val asha = f.personId("Asha Sharma")
        val picked = f.store.matters.addPerson("", asha)!!
        // the same person again is the same row, picked or typed
        assertEquals(picked, f.store.matters.addPerson("asha  SHARMA"))
        assertEquals(picked, f.store.matters.addPerson("x", asha))
        // a typed name Engram does not know yet is kept as typed
        f.store.matters.addPerson("  Dr. Rao ")
        val people = f.store.matters.importantPeople()
        assertEquals(listOf("Asha Sharma", "Dr. Rao"), people.map { it.name })
        assertEquals(asha, people[0].entityId)
        assertEquals(setOf("dr rao"), people[1].names)
        assertNull(f.store.matters.addPerson("   "))
        // a rename keeps the old name as an alias: both still mean her
        f.store.graph.renameEntity(asha, "Asha S")
        assertEquals(setOf("asha sharma", "asha s"), f.store.matters.importantPeople()[0].names)
        f.store.matters.removePerson(picked)
        assertEquals(listOf("Dr. Rao"), f.store.matters.importantPeople().map { it.name })
    }

    @Test fun goalsKeepTheirWordsAndEnd() {
        val f = StoreFixture()
        val g = f.store.matters.addGoal("  Finish the   Q1 launch ", endsAt = f.at(2027, 3, 31, 23, 59))!!
        assertEquals("Finish the Q1 launch", f.store.matters.goals().single().text)
        assertTrue(f.store.matters.goals().single().activeAt(f.clock))
        assertTrue(f.store.matters.updateGoal(g, "Q1 launch", null))
        assertEquals(null, f.store.matters.goals().single().endsAt)
        assertNull(f.store.matters.addGoal(" "))
        f.store.matters.addGoal("x".repeat(500))
        assertEquals(Matters.MAX_GOAL_CHARS, f.store.matters.goals().last().text.length)
    }

    @Test fun labelsMatchAppsAndPeopleAndPersonalWins() {
        val f = StoreFixture()
        f.store.consents.set("notification", true); f.store.consents.set("notification:com.slack", true)
        val slack = f.note("Standup moved to 11", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = "com.slack", sender = "Priya")
        val friend = f.note("Movie tonight?", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = "com.slack", sender = "Kabir")
        val own = f.note("Buy milk")
        f.store.matters.setAppLabel("com.slack", Label.WORK)
        f.store.matters.setPersonLabel("Kabir", null, Label.PERSONAL)
        val labels = f.store.matters.workLabels()
        assertTrue(labels.isWork(f.store.getItem(slack)!!))
        assertEquals(Label.PERSONAL, labels.of(f.store.getItem(friend)!!))
        assertEquals(Label.PERSONAL, labels.of(f.store.getItem(own)!!)) // nothing labelled: personal
        assertEquals(listOf("com.slack" to 2), f.store.matters.knownApps())
        // one label per thing: setting it again changes it, null removes it
        f.store.matters.setAppLabel("com.slack", Label.PERSONAL)
        assertEquals(Label.PERSONAL, f.store.matters.workLabels().apps["com.slack"])
        f.store.matters.setAppLabel("com.slack", null)
        assertTrue(f.store.matters.workLabels().apps.isEmpty())
        assertEquals(listOf("Kabir"), f.store.matters.labels().map { it.name })
    }

    @Test fun forgettingAnItemTakesItsTaps() {
        val f = StoreFixture()
        val a = f.note("Flat 20% off today", app = "in.swiggy.android")
        val b = f.note("Another offer", app = "in.swiggy.android")
        f.store.matters.record(Candidates.ofItem(f.store.getItem(a)!!), Signal.LESS)
        f.store.matters.record(Candidates.ofItem(f.store.getItem(b)!!), Signal.LESS)
        f.store.forgetter.forgetItem(a)
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM feedback WHERE item_id = ?", listOf(a)))
        assertEquals(1, f.store.matters.events().size)
        assertEquals(-1, f.store.matters.effects().first { it.feature.type == FeatureType.APP }.net)
    }

    @Test fun forgettingAPersonTakesThemOffEveryListWithTheTapsAboutThem() {
        val f = StoreFixture()
        val msg = f.note("Are we still on for Friday?", sender = "Asha Sharma")
        val other = f.note("Groceries list")
        val asha = f.personId("Asha Sharma")
        val row = f.store.matters.addPerson("", asha)
        assertEquals(row, f.store.matters.addPerson("Asha")) // typed: a bare first name only she is known by is her
        f.store.matters.setPersonLabel("", asha, Label.WORK)
        f.store.matters.record(Candidates.ofItem(f.store.getItem(msg)!!), Signal.MORE)
        f.store.matters.record(Candidates.ofItem(f.store.getItem(other)!!), Signal.LESS)
        f.store.forgetter.forgetEntity(asha)
        assertTrue(f.store.matters.importantPeople().isEmpty())
        assertTrue(f.store.matters.labels().isEmpty())
        assertTrue(f.store.matters.workLabels().people.isEmpty())
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM feedback WHERE person = 'asha sharma'"))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM matters WHERE name LIKE '%Sharma%' OR target LIKE '%sharma%'"))
        // what was not about her stays
        assertEquals(1, f.store.matters.events().size)
    }

    @Test fun forgettingAPersonWithTheirItemsTakesEverythingAboutThem() {
        val f = StoreFixture()
        val msg = f.note("Call me back", sender = "Ravi Kumar")
        val ravi = f.personId("Ravi Kumar")
        f.store.matters.addPerson("", ravi)
        f.store.matters.record(Candidates.ofItem(f.store.getItem(msg)!!), Signal.MORE)
        f.store.forgetter.forgetEntity(ravi, withItems = true)
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM matters"))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM feedback"))
    }

    @Test fun forgettingASourceTakesTheLabelsOfAppsNothingIsLeftFrom() {
        val f = StoreFixture()
        f.store.consents.set("notification", true); f.store.consents.set("notification:com.slack", true)
        f.note("Standup at 11", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = "com.slack")
        f.note("Shared from Chrome", source = CaptureSource.SHARE, app = "com.android.chrome")
        f.store.matters.setAppLabel("com.slack", Label.WORK)
        f.store.matters.setAppLabel("com.android.chrome", Label.PERSONAL)
        f.store.forgetter.forgetSource(CaptureSource.NOTIFICATION)
        assertEquals(mapOf("com.android.chrome" to Label.PERSONAL), f.store.matters.workLabels().apps)
    }

    @Test fun forgettingAnAppsLastItemOneAtATimeDropsItsLabel() {
        val f = StoreFixture()
        f.store.consents.set("notification", true)
        f.store.consents.set("notification:com.slack", true); f.store.consents.set("notification:com.whatsapp", true)
        val a = f.note("Standup at 11", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = "com.slack")
        val b = f.note("Retro moved", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = "com.slack")
        f.note("Dinner?", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, app = "com.whatsapp")
        f.store.matters.setAppLabel("com.slack", Label.WORK)
        f.store.matters.setAppLabel("com.whatsapp", Label.PERSONAL)
        f.store.forgetter.forgetItem(a)
        assertEquals(Label.WORK, f.store.matters.workLabels().apps["com.slack"]) // one is still kept
        f.store.forgetter.forgetItem(b)
        assertEquals(mapOf("com.whatsapp" to Label.PERSONAL), f.store.matters.workLabels().apps)
    }

    /** The labels of gone apps are looked for once per forget, not once per item: a labelled app costs about nothing more. */
    @Test fun forgettingManyLabelledNotificationsCostsAboutTheSameAsUnlabelled() {
        fun timeForget(labelled: Boolean, n: Int): Long {
            val f = StoreFixture()
            val ids = (0 until n).map { "01BULK" + it.toString().padStart(20, '0') }
            f.db.transaction {
                for (id in ids) f.db.execute(
                    "INSERT INTO items(id, kind, source, created_at, updated_at, text, sensitivity, app, event_id) VALUES(?,?,?,?,?,?,?,?,?)",
                    listOf(id, ItemKind.MESSAGE.wire, CaptureSource.NOTIFICATION.wire, f.clock, f.clock, "Standup at 11", Sensitivity.GENERAL.wire, "com.slack", id),
                )
            }
            if (labelled) { f.store.matters.setAppLabel("com.slack", Label.WORK); f.store.matters.setAppLabel("com.whatsapp", Label.PERSONAL) }
            // the thread's CPU time (D187): another build on the machine slowing one of the two runs does not fail it
            val ms = Timing.ms { f.store.forgetter.forgetItems(ids, compactNow = false) }.second.toLong()
            assertEquals(0L, f.db.count("SELECT COUNT(*) FROM items"))
            if (labelled) assertTrue(f.store.matters.workLabels().apps.isEmpty())
            return ms
        }
        timeForget(true, 500); timeForget(false, 500) // warm up both paths
        val plain = timeForget(false, 12_000)
        val labelled = timeForget(true, 12_000)
        assertTrue(labelled < 2 * plain + 500, "labelled $labelled ms, unlabelled $plain ms")
    }

    @Test fun forgettingEverythingLeavesNothingThatMatters() {
        val f = StoreFixture()
        val a = f.note("x", sender = "Asha")
        f.store.matters.addPerson("Asha"); f.store.matters.addGoal("Health"); f.store.matters.setAppLabel("com.slack", Label.WORK)
        f.store.matters.record(Candidates.ofItem(f.store.getItem(a)!!), Signal.LESS)
        f.store.forgetter.forgetAll()
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM matters"))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM feedback"))
        assertTrue(f.store.matters.isEmpty())
    }

    @Test fun aMergeKeepsWhatWasSaidAboutEither() {
        val f = StoreFixture()
        f.note("hi", sender = "Asha Sharma"); f.note("hello", sender = "A. Sharma")
        val keep = f.personId("Asha Sharma"); val drop = f.personId("A. Sharma")
        f.store.matters.addPerson("", keep); f.store.matters.addPerson("", drop)
        f.store.matters.setPersonLabel("", drop, Label.WORK)
        f.store.graph.mergeEntities(keep, drop)
        val people = f.store.matters.importantPeople()
        assertEquals(1, people.size)
        assertTrue("a sharma" in people.single().names)
        assertEquals(Label.WORK, f.store.matters.workLabels().people["asha sharma"])
        assertFalse(f.store.matters.isEmpty())
    }
}
