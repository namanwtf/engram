package io.github.namanwtf.engram.ui.screens

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.namanwtf.engram.capture.SourceAccess
import io.github.namanwtf.engram.core.model.CardAction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.store.NamingCandidate
import io.github.namanwtf.engram.link.LinkApprovalPage
import io.github.namanwtf.engram.link.LinkNotRealPage
import io.github.namanwtf.engram.link.LinkUnknownPage
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.SourcePromptDialog
import io.github.namanwtf.engram.ui.common.SuggestionCard
import io.github.namanwtf.engram.ui.home.ConfirmCardActionDialog
import io.github.namanwtf.engram.ui.home.NamePlaceCard
import io.github.namanwtf.engram.ui.shell.DraftDialog
import io.github.namanwtf.engram.ui.state.FlowStep
import io.github.namanwtf.engram.ui.state.PendingCardAction
import io.github.namanwtf.engram.ui.state.SourcePrompt
import io.github.namanwtf.engram.ui.theme.EngramTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File
import java.time.LocalDate

/**
 * The last places that had the old look, now calm (D240 to D245): the Home card that asks to name a place, the questions before a
 * source is switched on, the reply draft, the confirmation of a card's action, and the page where another app asks to use the memory.
 * Drawn like [ScreensTest]; a dialog is taken with its window over the page ([captureScreenRoboImage]), so the picture is what the
 * phone shows, dimmed page and all.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class)
class LeftoverScreensTest(private val device: ScreensTest.Device, private val dark: Boolean) {
    init {
        RuntimeEnvironment.setQualifiers(device.size + (if (dark) "-night" else "-notnight") + "-hdpi")
        Format.clock = Fakes.clock
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(Fakes.zone))
    }

    @get:Rule val rule = createComposeRule()

    private val dir = File(System.getProperty("engram.screens") ?: "build/screens")
    private val options = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.6))
    private val phone = listOf(ScreensTest.Device.PHONE)

    private fun shoot(name: String, devices: List<ScreensTest.Device> = phone, fontScale: Float = 1f, content: @Composable () -> Unit) {
        if (device !in devices) return
        // the font size is set on the whole configuration, not only on the page's LocalDensity, so that a dialog's own window
        // (miuix's WindowDialog) is drawn at it too; it is set back afterwards for the next picture
        if (fontScale != 1f) RuntimeEnvironment.setFontScale(fontScale)
        try {
            rule.setContent {
                EngramTheme(dark = dark) {
                    Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface).statusBarsPadding()) { content() }
                }
            }
            rule.waitForIdle()
            val file = File(dir, "$name-${device.name.lowercase()}-${if (dark) "dark" else "light"}.png")
            captureScreenRoboImage(file.path, roborazziOptions = options)
        } finally {
            if (fontScale != 1f) RuntimeEnvironment.setFontScale(1f)
        }
    }

    // ---- Home ---------------------------------------------------------------------------------------------------------------

    /** The place card under another suggestion, so the two can be compared: the same white card, badge and buttons (D240). */
    @Test fun namePlace() = shoot("home-name-place") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SuggestionCard(
                title = "Save your backup words", body = "Without them a new phone cannot open your memory.", actionLabel = "Show the words",
                onAction = {}, dismissLabel = "Later", onDismiss = {}, icon = Icons.Outlined.Key,
            )
            NamePlaceCard(place, onName = { _, _ -> }, onIgnore = {})
        }
    }

    @Test fun namePlaceLarge() = shoot("home-name-place-font-200", fontScale = 2f) {
        Column(Modifier.padding(16.dp)) { NamePlaceCard(place, onName = { _, _ -> }, onIgnore = {}) }
    }

    @Test fun cardConfirm() = shoot("home-card-confirm") {
        ConfirmCardActionDialog(PendingCardAction(card, CardAction("add_to_calendar", "Add to calendar", needsConfirm = true)), onConfirm = {}, onDismiss = {})
    }

    @Test fun draft() = shoot("home-draft") {
        DraftDialog("Hi Riya, yes, Friday dinner works for me. 8 at the usual place?", onShown = {}, onDismiss = {})
    }

    // ---- switching a source on ----------------------------------------------------------------------------------------------

    @Composable
    private fun Prompt(source: CaptureSource, step: FlowStep, stage: Int = SourceAccess.STAGE_FIRST) =
        SourcePromptDialog(SourcePrompt(source, step, stage), onDismiss = {}, onContinue = {}, onOpenAppDetails = {}, onRetry = {})

    @Test fun promptExplain() = shoot("source-explain") { Prompt(CaptureSource.NOTIFICATION, FlowStep.EXPLAIN) }

    @Test fun promptDenied() = shoot("source-denied") { Prompt(CaptureSource.NOTIFICATION, FlowStep.DENIED) }

    @Test fun promptSettings() = shoot("source-settings") { Prompt(CaptureSource.CALENDAR, FlowStep.PERMANENTLY_DENIED) }

    @Test fun promptRestricted() = shoot("source-restricted") { Prompt(CaptureSource.NOTIFICATION, FlowStep.NEEDS_RESTRICTED_SETTINGS) }

    @Test fun promptRestrictedLarge() = shoot("source-restricted-font-200", fontScale = 2f) { Prompt(CaptureSource.CALL_LOG, FlowStep.NEEDS_RESTRICTED_SETTINGS) }

    // ---- another app asks ---------------------------------------------------------------------------------------------------

    @Composable
    private fun Approval(sensitive: Boolean = false, unlocked: Boolean = true, failed: Boolean = false) = LinkApprovalPage(
        label = "Orbit", pkg = "com.example.orbit", certLines = listOf(cert),
        what = if (sensitive) "Read sensitive items (health, money, ID numbers)" else "Read personal items (messages, bookings, people)",
        sensitive = sensitive, unlocked = unlocked, failed = failed, onAllow = {}, onNotNow = {}, onNever = {}, onUnlock = {},
    )

    @Test fun linkApproval() = shoot("link-approval", devices = ScreensTest.Device.entries) { Approval() }

    @Test fun linkLocked() = shoot("link-approval-locked") { Approval(unlocked = false, failed = true) }

    @Test fun linkSensitiveLarge() = shoot("link-approval-font-200", fontScale = 2f) { Approval(sensitive = true) }

    @Test fun linkSensitive() = shoot("link-approval-sensitive") { Approval(sensitive = true) }

    @Test fun linkUnknown() = shoot("link-unknown") { LinkUnknownPage(onClose = {}) }

    @Test fun linkNotReal() = shoot("link-not-real") { LinkNotRealPage("com.example.atom", onClose = {}) }

    private val place = NamingCandidate(
        "stay-1", 28.61, 77.21, listOf(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 10)), 9L * 3600_000 + 40 * 60_000, 4,
    )
    private val card = Fakes.travelCard
    private val cert = listOf("9f2c 41d8 7a0e 33b6 c5e1 08f4 72aa 1d93", "e6b0 5c27 d4f1 806a 3b9e 27c5 f018 4ad2")

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} dark={1}")
        fun params(): List<Array<Any>> = ScreensTest.Device.entries.flatMap { d -> listOf(false, true).map { arrayOf<Any>(d, it) } }
    }
}
