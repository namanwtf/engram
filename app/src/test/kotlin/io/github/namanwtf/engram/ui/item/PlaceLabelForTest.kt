package io.github.namanwtf.engram.ui.item

import io.github.namanwtf.engram.core.store.PlaceLabel
import kotlin.test.Test
import kotlin.test.assertEquals

/** The label a typed place name stands for: the quick label's text in the phone's language, else the label the place had. */
class PlaceLabelForTest {
    private val english = mapOf(PlaceLabel.HOME to "Home", PlaceLabel.WORK to "Work", PlaceLabel.GYM to "Gym")
    private val hindi = mapOf(PlaceLabel.HOME to "घर", PlaceLabel.WORK to "काम", PlaceLabel.GYM to "जिम")

    @Test fun theLocalizedLabelTextGivesItsLabel() {
        assertEquals(PlaceLabel.HOME, labelFor(" home ", english, PlaceLabel.OTHER))
        assertEquals(PlaceLabel.HOME, labelFor("घर", hindi, PlaceLabel.OTHER))
        assertEquals(PlaceLabel.WORK, labelFor("काम", hindi, PlaceLabel.HOME))
        // the English word is not the label where the phone speaks Hindi: it is just a name
        assertEquals(PlaceLabel.OTHER, labelFor("home", hindi, PlaceLabel.OTHER))
    }

    @Test fun aRenameKeepsTheLabelThePlaceHad() {
        assertEquals(PlaceLabel.HOME, labelFor("Mum's flat", english, PlaceLabel.HOME))
        assertEquals(PlaceLabel.GYM, labelFor("Iron Temple", english, PlaceLabel.GYM))
        assertEquals(PlaceLabel.OTHER, labelFor("Café", english, PlaceLabel.OTHER))
    }
}
