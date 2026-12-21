package io.github.namanwtf.engram.ui.memory

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.namanwtf.engram.core.store.NamingCandidate
import io.github.namanwtf.engram.core.store.PlaceLabel
import io.github.namanwtf.engram.ui.theme.EngramTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** D424: the place card says once that it was shown, and its quick names are Home, Office (the `work` label), Gym and Hotel. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class NamePlaceCardTest {
    @get:Rule val rule = createComposeRule()

    private val place = NamingCandidate("stay-1", 28.61, 77.21, listOf(1, 4, 8, 10).map { LocalDate.of(2026, 12, it) }, 20L * 3_600_000, 4)

    @Test fun itSaysOnceThatItWasShownAndEachQuickNameCarriesItsLabel() {
        var shown = 0
        val named = mutableListOf<Pair<String, PlaceLabel>>()
        rule.setContent { EngramTheme(dark = false) { NamePlaceCard(place, onName = { n, l -> named += n to l }, onIgnore = {}, onShown = { shown++ }) } }
        rule.waitForIdle()
        for (word in listOf("Home", "Office", "Gym", "Hotel")) rule.onNodeWithText(word).performClick()
        rule.waitForIdle()
        assertEquals(1, shown)
        assertEquals(listOf("Home" to PlaceLabel.HOME, "Office" to PlaceLabel.WORK, "Gym" to PlaceLabel.GYM, "Hotel" to PlaceLabel.HOTEL), named)
    }
}
