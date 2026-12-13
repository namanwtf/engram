package io.github.namanwtf.engram.ui.item

import io.github.namanwtf.engram.core.store.PlaceLabel
import kotlin.test.Test
import kotlin.test.assertEquals

/** The label a typed place name stands for: the quick label's text in the phone's language, else none. */
class PlaceLabelForTest {
    private val english = mapOf(PlaceLabel.HOME to "Home", PlaceLabel.WORK to "Work", PlaceLabel.GYM to "Gym")
    private val hindi = mapOf(PlaceLabel.HOME to "घर", PlaceLabel.WORK to "काम", PlaceLabel.GYM to "जिम")

    @Test fun theLocalizedLabelTextGivesItsLabel() {
        assertEquals(PlaceLabel.HOME, labelFor(" home ", english))
        assertEquals(PlaceLabel.HOME, labelFor("घर", hindi))
        assertEquals(PlaceLabel.WORK, labelFor("काम", hindi))
        // the English word is not the label where the phone speaks Hindi: it is just a name
        assertEquals(PlaceLabel.OTHER, labelFor("home", hindi))
    }

    @Test fun aRenameKeepsTheLabelOnlyWhileTheNameSaysIt() {
        assertEquals(PlaceLabel.HOME, labelFor("Home", english)) // Home renamed to Home: still HOME
        assertEquals(PlaceLabel.OTHER, labelFor("Office", english)) // Home renamed to Office: HOME is dropped
        assertEquals(PlaceLabel.OTHER, labelFor("Café", english))
    }
}
