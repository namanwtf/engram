package io.github.namanwtf.engram.ui.screens

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.namanwtf.engram.core.brief.BriefSettings
import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.setup.MakerPageKind
import io.github.namanwtf.engram.ui.brief.BriefSettingsContent
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.LocalPictureLoader
import io.github.namanwtf.engram.ui.lock.RecoveryContent
import io.github.namanwtf.engram.ui.matters.MattersActions
import io.github.namanwtf.engram.ui.matters.MattersContent
import io.github.namanwtf.engram.ui.onboarding.RestoreContent
import io.github.namanwtf.engram.ui.privacy.ActivityPage
import io.github.namanwtf.engram.ui.privacy.CallsPlacesActions
import io.github.namanwtf.engram.ui.privacy.CallsPlacesPage
import io.github.namanwtf.engram.ui.privacy.ForgetPage
import io.github.namanwtf.engram.ui.privacy.LinkPage
import io.github.namanwtf.engram.ui.privacy.LockPage
import io.github.namanwtf.engram.ui.privacy.ModelsActions
import io.github.namanwtf.engram.ui.privacy.ModelsContent
import io.github.namanwtf.engram.ui.privacy.PrivacyActions
import io.github.namanwtf.engram.ui.privacy.PrivacyPage
import io.github.namanwtf.engram.ui.privacy.SourcesPage
import io.github.namanwtf.engram.ui.settings.AiReadingContent
import io.github.namanwtf.engram.core.ai.DigestCounts
import io.github.namanwtf.engram.ui.settings.SettingsList
import io.github.namanwtf.engram.ui.settings.ExtrasContent
import io.github.namanwtf.engram.ui.settings.SettingsPage
import io.github.namanwtf.engram.ui.state.ExtrasState
import io.github.namanwtf.engram.ui.settings.ShotsActions
import io.github.namanwtf.engram.ui.settings.ScreenshotsContent
import io.github.namanwtf.engram.ui.setup.SetupContent
import io.github.namanwtf.engram.ui.setup.StepActions
import io.github.namanwtf.engram.ui.shell.TwoPaneLayout
import io.github.namanwtf.engram.ui.state.AiStatus
import io.github.namanwtf.engram.ui.state.ImportStep
import io.github.namanwtf.engram.ui.state.RestoreState
import io.github.namanwtf.engram.ui.state.SetupStep
import io.github.namanwtf.engram.ui.state.UnlockProblem
import io.github.namanwtf.engram.ui.theme.EngramTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The pictures of Settings' pages and the word-entry pages (redesign part 3), drawn like [ScreensTest]: light and dark on a phone,
 * and on an unfolded phone where Settings shows the list beside the page. Made-up data ([SettingsFakes]); the real stateless screens.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class)
class SettingsScreensTest(private val device: ScreensTest.Device, private val dark: Boolean) {
    init {
        RuntimeEnvironment.setQualifiers(device.size + (if (dark) "-night" else "-notnight") + "-hdpi")
        Format.clock = Fakes.clock
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(Fakes.zone))
    }

    @get:Rule val rule = createComposeRule()

    private val dir = File(System.getProperty("engram.screens") ?: "build/screens")
    private val options = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.6))
    private val phone = listOf(ScreensTest.Device.PHONE)

    private fun shoot(name: String, devices: List<ScreensTest.Device> = phone, fontScale: Float = 1f, content: @Composable (twoPane: Boolean) -> Unit) {
        if (device !in devices) return
        rule.setContent {
            val density = LocalDensity.current
            EngramTheme(dark = dark) {
                CompositionLocalProvider(LocalPictureLoader provides Fakes.pictures, LocalDensity provides Density(density.density, density.fontScale * fontScale)) {
                    PhoneFrame { content(device == ScreensTest.Device.UNFOLDED) }
                }
            }
        }
        rule.waitForIdle()
        val file = File(dir, "$name-${device.name.lowercase()}-${if (dark) "dark" else "light"}.png")
        rule.onRoot().captureRoboImage(file.path, roborazziOptions = options)
    }

    /** A page of Settings: alone on a phone, beside the list (with its row selected) on an unfolded phone. */
    @Composable
    private fun InSettings(page: SettingsPage, twoPane: Boolean, content: @Composable () -> Unit) {
        if (twoPane) TwoPaneLayout(list = { SettingsList(page, {}, {}) }, detail = content, fab = null) else content()
    }

    private val privacyActions = object : PrivacyActions {}
    private val steps = object : StepActions {
        override fun step(s: SetupStep) = Unit
        override fun makerPage(kind: MakerPageKind) = Unit
        override fun makerDone(done: Boolean) = Unit
        override fun fix(p: HealthProblem) = Unit
    }

    @Test fun sources() = shoot("settings-sources", devices = ScreensTest.Device.entries) { two ->
        InSettings(SettingsPage.SOURCES, two) { SourcesPage(SettingsFakes.privacy, SettingsFakes.access, privacyActions, onBack = if (two) null else ({}), onOpenCallsPlaces = {}) }
    }

    @Test fun sourcesLargeFont() = shoot("settings-sources-font-200", fontScale = 2f) {
        SourcesPage(SettingsFakes.privacy, SettingsFakes.access, privacyActions, onBack = {}, onOpenCallsPlaces = {})
    }

    @Test fun privacy() = shoot("settings-privacy", devices = ScreensTest.Device.entries) { two ->
        InSettings(SettingsPage.PRIVACY, two) {
            PrivacyPage(SettingsFakes.privacy, SettingsFakes.lock, privacyActions, onBack = if (two) null else ({}), onOpenPage = {})
        }
    }

    @Test fun privacyWithoutOtherApps() = shoot("settings-privacy-no-apps") {
        PrivacyPage(SettingsFakes.privacy.copy(linkApps = emptyList(), pending = emptyList(), callers = emptyList()), SettingsFakes.lock, privacyActions, onBack = {}, onOpenPage = {})
    }

    @Test fun extras() = shoot("settings-extras", devices = ScreensTest.Device.entries) { two ->
        InSettings(SettingsPage.EXTRAS, two) { ExtrasContent(ExtrasState(), onBriefs = {}, onMatters = {}, onBack = if (two) null else ({}), onOpenPage = {}) }
    }

    @Test fun extrasOn() = shoot("settings-extras-on") {
        ExtrasContent(ExtrasState(briefs = true, matters = true), onBriefs = {}, onMatters = {}, onBack = {}, onOpenPage = {})
    }

    @Test fun lockSettings() = shoot("settings-lock") { LockPage(SettingsFakes.lock, privacyActions, onBack = {}) }

    @Test fun otherApps() = shoot("settings-other-apps") { LinkPage(SettingsFakes.privacy, privacyActions, onBack = {}) }

    @Test fun activity() = shoot("settings-activity") { ActivityPage(SettingsFakes.privacy, onRetry = {}, onBack = {}) }

    @Test fun forget() = shoot("settings-forget") { ForgetPage(SettingsFakes.privacy, privacyActions, onBack = {}) }

    @Test fun callsPlaces() = shoot("settings-calls-places") {
        CallsPlacesPage(SettingsFakes.callsPlaces, callsOn = false, placesOn = true, actions = object : CallsPlacesActions {}, onBack = {})
    }

    @Test fun screenshots() = shoot("settings-screenshots") {
        ScreenshotsContent(SettingsFakes.shots, reading = false, actions = object : ShotsActions {}, onBack = {})
    }

    @Test fun briefs() = shoot("settings-briefs") {
        BriefSettingsContent(BriefSettings(), canPost = true, makerSettings = false, onSave = {}, onOpenSetup = {}, onBack = {})
    }

    // "Keep Engram running" (D416): the phone stopped the watcher, on an Honor phone with a brief whose notifications are blocked
    @Test fun keepRunning() = shoot("settings-running", devices = ScreensTest.Device.entries) { two ->
        InSettings(SettingsPage.RUNNING, two) { SetupContent(SettingsFakes.setup, steps, onBack = if (two) null else ({})) }
    }

    @Test fun matters() = shoot("settings-matters") { MattersContent(SettingsFakes.matters, object : MattersActions {}, onBack = {}) }

    // AI and reading (D370, D373): Atom ready on this phone, installed but not set up for on-device AI, and not installed

    @Test fun aiReadingReady() = shoot("settings-ai-reading-ready", devices = ScreensTest.Device.entries) { two ->
        InSettings(SettingsPage.AI_READING, two) { aiReading(AiStatus.Ready(SettingsFakes.atomInfo), onBack = if (two) null else ({}), summaries = DigestCounts(12, 3)) }
    }

    @Test fun aiReadingNotSetUp() = shoot("settings-ai-reading-not-set-up") { aiReading(AiStatus.Ready(SettingsFakes.atomCloudOnly)) }

    @Test fun aiReadingNotInstalled() = shoot("settings-ai-reading-not-installed") { aiReading(AiStatus.NotInstalled) }

    @Composable
    private fun aiReading(status: AiStatus, onBack: (() -> Unit)? = {}, summaries: DigestCounts? = null) = AiReadingContent(
        SettingsFakes.aiSettings, status, SettingsFakes.reading, onUse = {}, onCheck = {}, onApproval = {}, onOpenFiles = {}, onBack = onBack,
        summaries = summaries,
    )

    @Test fun models() = shoot("settings-models") { ModelsContent(SettingsFakes.models, ImportStep.Idle, object : ModelsActions {}, onBack = {}) }

    @Test fun restore() = shoot("restore") {
        RestoreContent(RestoreState(file = "content://export", fileName = "engram-2026-12-01.engram"), phrase = "", onPhrase = {}, onChoose = {}, onStart = {}, onCancel = {}, onBack = {})
    }

    @Test fun recovery() = shoot("recovery") {
        RecoveryContent(busy = false, wrong = false, problem = UnlockProblem.KEY_LOST, phrase = "", onPhrase = {}, onOpen = {}, onBack = {})
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} dark={1}")
        fun params(): List<Array<Any>> = ScreensTest.Device.entries.flatMap { d -> listOf(false, true).map { arrayOf<Any>(d, it) } }
    }
}
