package io.github.namanwtf.engram.ui.screens

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.setup.MakerPageKind
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.LocalPictureLoader
import io.github.namanwtf.engram.ui.lock.RecoveryContent
import io.github.namanwtf.engram.ui.onboarding.RestoreContent
import io.github.namanwtf.engram.ui.privacy.ActivityPage
import io.github.namanwtf.engram.ui.privacy.CallsPlacesActions
import io.github.namanwtf.engram.ui.privacy.CallsPlacesPage
import io.github.namanwtf.engram.ui.privacy.ForgetPage
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.privacy.AccessAiActions
import io.github.namanwtf.engram.ui.privacy.AccessPage
import io.github.namanwtf.engram.ui.privacy.ForgetDatesActions
import io.github.namanwtf.engram.ui.privacy.ForgetDatesDialog
import io.github.namanwtf.engram.ui.privacy.ForgetDatesPage
import io.github.namanwtf.engram.ui.privacy.ModelsActions
import io.github.namanwtf.engram.ui.privacy.ModelsContent
import io.github.namanwtf.engram.ui.privacy.PrivacyActions
import io.github.namanwtf.engram.ui.privacy.PrivacyPage
import io.github.namanwtf.engram.ui.privacy.SourcesPage
import io.github.namanwtf.engram.ui.settings.AboutContent
import io.github.namanwtf.engram.ui.settings.AiReadingContent
import io.github.namanwtf.engram.core.ai.DigestCounts
import io.github.namanwtf.engram.ui.settings.AppearanceContent
import io.github.namanwtf.engram.ui.settings.MorePage
import io.github.namanwtf.engram.ui.settings.RetentionContent
import io.github.namanwtf.engram.ui.settings.SettingsList
import io.github.namanwtf.engram.ui.settings.SettingsPage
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
import java.time.LocalDate

/**
 * The pictures of Settings' pages and the word-entry pages (redesign part 3), drawn like [ScreensTest]: light and dark on a phone,
 * and on an unfolded phone where Settings shows the list beside the page. Made-up data ([SettingsFakes]); the real stateless screens.
 */
@OptIn(ExperimentalRoborazziApi::class)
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

    private fun shoot(
        name: String, devices: List<ScreensTest.Device> = phone, fontScale: Float = 1f, scrollTo: Int? = null, screen: Boolean = false,
        content: @Composable (twoPane: Boolean) -> Unit,
    ) {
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
        // a picture of the lower part of a long page: scrolled until the text is on screen
        if (scrollTo != null) {
            rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(RuntimeEnvironment.getApplication().getString(scrollTo)))
            rule.waitForIdle()
        }
        val file = File(dir, "$name-${device.name.lowercase()}-${if (dark) "dark" else "light"}.png")
        // [screen]: a dialog is a window of its own, so the whole screen is taken, dimmed page and all
        if (screen) captureScreenRoboImage(file.path, roborazziOptions = options)
        else rule.onRoot().captureRoboImage(file.path, roborazziOptions = options)
    }

    /** A page of Settings: alone on a phone, beside the list (with its row selected) on an unfolded phone. */
    @Composable
    private fun InSettings(page: SettingsPage, twoPane: Boolean, content: @Composable () -> Unit) {
        if (twoPane) TwoPaneLayout(list = { SettingsList(page, {}, {}) }, detail = content, bottomBar = null) else content()
    }

    private val privacyActions = object : PrivacyActions {}
    private val steps = object : StepActions {
        override fun step(s: SetupStep) = Unit
        override fun makerPage(kind: MakerPageKind) = Unit
        override fun makerDone(done: Boolean) = Unit
        override fun fix(p: HealthProblem) = Unit
    }

    // Sources (plan screen 4, D422): what the phone stopped on top, the switches, the screenshots' text, the apps and calendars
    @Test fun sources() = shoot("settings-sources", devices = ScreensTest.Device.entries) { two ->
        InSettings(SettingsPage.SOURCES, two) { PopulatedSources(onBack = if (two) null else ({})) }
    }

    // the lower part: the screenshots' text waiting and failed, the apps and calendars, and Keep Engram running
    @Test fun sourcesLower() = shoot("settings-sources-lower", scrollTo = R.string.running_row_body) { PopulatedSources() }

    // the screenshots' text, folded in from the old Screenshots page (D416, D422): what waits to be read, what could not be read
    @Test fun sourcesScreenshots() = shoot("settings-sources-screenshots", scrollTo = R.string.shots_read_now) { PopulatedSources() }

    // what the retention of originals would free (D427): a trial run with the default rule; nothing is deleted in this build. On
    // More since D434 (it was a group of Sources)
    @Test fun moreRetention() = shoot("settings-more-retention") { RetentionContent(SettingsFakes.shotsOriginals.originals, onBack = {}) }

    // Appearance (D446): the "Translucent bars" switch
    @Test fun appearance() = shoot("settings-appearance") { AppearanceContent(blurBars = true, onBlurBars = {}, onBack = {}) }

    // More (D434): everything most people never need, one row each, beside the list with More lit on an unfolded phone
    @Test fun more() = shoot("settings-more", devices = ScreensTest.Device.entries) { two ->
        InSettings(SettingsPage.MORE, two) { MorePage({}, onBack = if (two) null else ({})) }
    }

    // the list while an app's request waits for an answer: Apps and AIs on top (D434)
    @Test fun listWaiting() = shoot("settings-list-waiting") { SettingsList(null, {}, {}, waiting = 1) }

    @Test fun sourcesLargeFont() = shoot("settings-sources-font-200", fontScale = 2f) { PopulatedSources() }

    // a new memory with every source off: nothing stopped, nothing waits, no apps or calendars to list
    @Test fun sourcesEmpty() = shoot("settings-sources-empty", devices = ScreensTest.Device.entries) { two ->
        InSettings(SettingsPage.SOURCES, two) {
            SourcesPage(
                SettingsFakes.privacyEmpty, SettingsFakes.accessAllowed, privacyActions, onBack = if (two) null else ({}), onOpenCallsPlaces = {},
                health = null, shots = SettingsFakes.shotsEmpty,
            )
        }
    }

    @Composable
    private fun PopulatedSources(onBack: (() -> Unit)? = {}) = SourcesPage(
        SettingsFakes.privacy, SettingsFakes.access, privacyActions, onBack = onBack, onOpenCallsPlaces = {},
        health = SettingsFakes.setup.health, shots = SettingsFakes.shots,
    )

    // Apps and AIs that can read your memory (plan screen 5, D422): a request waiting, an app allowed, Atom's AI, and the newest reads
    @Test fun access() = shoot("settings-access", devices = ScreensTest.Device.entries) { two ->
        InSettings(SettingsPage.LINK, two) {
            AccessPage(SettingsFakes.privacy, privacyActions, onBack = if (two) null else ({}), ai = SettingsFakes.aiSettings,
                aiStatus = AiStatus.Ready(SettingsFakes.atomInfo), aiActions = object : AccessAiActions {}, onOpenActivity = {})
        }
    }

    // the lower part: Atom's AI, and the newest reads with the whole log one tap away
    @Test fun accessLower() = shoot("settings-access-lower", scrollTo = R.string.access_full_log) {
        AccessPage(SettingsFakes.privacy, privacyActions, onBack = {}, ai = SettingsFakes.aiSettings,
            aiStatus = AiStatus.Ready(SettingsFakes.atomInfo), aiActions = object : AccessAiActions {}, onOpenActivity = {})
    }

    // no app was ever allowed or read, and Atom is not on the phone
    @Test fun accessEmpty() = shoot("settings-access-empty", devices = ScreensTest.Device.entries) { two ->
        InSettings(SettingsPage.LINK, two) {
            AccessPage(SettingsFakes.privacyEmpty, privacyActions, onBack = if (two) null else ({}), ai = SettingsFakes.aiSettings,
                aiStatus = AiStatus.NotInstalled, aiActions = object : AccessAiActions {}, onOpenActivity = {})
        }
    }

    // the most an app and Atom can be given: an app that may read sensitive memories, and Atom allowed a cloud model
    @Test fun accessSensitive() = shoot("settings-access-sensitive", scrollTo = R.string.access_ai) {
        AccessPage(SettingsFakes.privacySensitive, privacyActions, onBack = {}, ai = SettingsFakes.aiSettings.copy(allowCloud = true),
            aiStatus = AiStatus.Ready(SettingsFakes.atomInfo), aiActions = object : AccessAiActions {}, onOpenActivity = {})
    }

    // Lock and security (D423, D436): "Ask to unlock Engram" (off), when it locks (the Lock page folded in), the screenshot switch; lower down the numbers and the key
    @Test fun security() = shoot("settings-security", devices = ScreensTest.Device.entries) { two ->
        InSettings(SettingsPage.PRIVACY, two) {
            PrivacyPage(SettingsFakes.privacy, SettingsFakes.lock, privacyActions, onBack = if (two) null else ({}))
        }
    }

    // "Ask to unlock Engram" turned on (D436): Lock now comes back
    @Test fun securityAsk() = shoot("settings-security-ask") {
        PrivacyPage(SettingsFakes.privacy, SettingsFakes.lock.copy(askToUnlock = true), privacyActions, onBack = {})
    }

    @Test fun securityLower() = shoot("settings-security-lower", scrollTo = R.string.privacy_promise) {
        PrivacyPage(SettingsFakes.privacy, SettingsFakes.lock, privacyActions, onBack = {})
    }

    @Test fun activity() = shoot("settings-activity") { ActivityPage(SettingsFakes.privacy, onRetry = {}, onBack = {}) }

    // Forget (plan screen 7, D423): a source, by date, everything, the memory itself
    @Test fun forget() = shoot("settings-forget", devices = ScreensTest.Device.entries) { two ->
        InSettings(SettingsPage.FORGET, two) { ForgetPage(SettingsFakes.privacy, privacyActions, onBack = if (two) null else ({})) }
    }

    // Forget by date (D423): November chosen, and how many things were kept in it
    @Test fun forgetDates() = shoot("settings-forget-dates", devices = ScreensTest.Device.entries) { two ->
        InSettings(SettingsPage.FORGET, two) { ForgetDates(two) }
    }

    // nothing was kept on the days chosen: no red row to tap
    @Test fun forgetDatesNone() = shoot("settings-forget-dates-none") {
        ForgetDatesPage(from = LocalDate.of(2026, 12, 9), to = LocalDate.of(2026, 12, 10), count = 0, today = today, actions = object : ForgetDatesActions {}, onBack = {})
    }

    // the day picker of "From", on November with the 1st picked; days after "To" cannot be picked
    @Test fun forgetDatesPicker() = shoot("settings-forget-dates-picker", devices = ScreensTest.Device.entries, screen = true) { two ->
        InSettings(SettingsPage.FORGET, two) { ForgetDates(two, ForgetDatesDialog.FROM) }
    }

    // the question, with the number that goes and the two days
    @Test fun forgetDatesConfirm() = shoot("settings-forget-dates-confirm", devices = ScreensTest.Device.entries, screen = true) { two ->
        InSettings(SettingsPage.FORGET, two) { ForgetDates(two, ForgetDatesDialog.CONFIRM) }
    }

    private val today = LocalDate.of(2026, 12, 11)

    @Composable
    private fun ForgetDates(two: Boolean, dialog: ForgetDatesDialog = ForgetDatesDialog.NONE) = ForgetDatesPage(
        from = LocalDate.of(2026, 11, 1), to = LocalDate.of(2026, 11, 30), count = 214, today = today,
        actions = object : ForgetDatesActions {}, onBack = if (two) null else ({}), dialog = dialog,
    )

    // About (D423): the version, the Cosmos suite, the licence and the source; lower down the open-source parts
    @Test fun about() = shoot("settings-about", devices = ScreensTest.Device.entries) { two ->
        InSettings(SettingsPage.ABOUT, two) { AboutContent(version = "0.9.0 (9)", onOpen = {}, onBack = if (two) null else ({})) }
    }

    @Test fun aboutLower() = shoot("settings-about-lower", scrollTo = R.string.about_notices_body) {
        AboutContent(version = "0.9.0 (9)", onOpen = {}, onBack = {})
    }

    @Test fun callsPlaces() = shoot("settings-calls-places") {
        CallsPlacesPage(SettingsFakes.callsPlaces, callsOn = false, actions = object : CallsPlacesActions {}, onBack = {})
    }

    // "Keep Engram running" (D417): the phone stopped the watcher, on an Honor phone
    @Test fun keepRunning() = shoot("settings-running", devices = ScreensTest.Device.entries) { two ->
        InSettings(SettingsPage.RUNNING, two) { SetupContent(SettingsFakes.setup, steps, onBack = if (two) null else ({})) }
    }

    // AI and reading (D370, D373): Atom ready on this phone, installed but not set up for on-device AI, and not installed

    @Test fun aiReadingReady() = shoot("settings-ai-reading-ready", devices = ScreensTest.Device.entries) { two ->
        InSettings(SettingsPage.AI_READING, two) { AiReadingPicture(AiStatus.Ready(SettingsFakes.atomInfo), onBack = if (two) null else ({}), summaries = DigestCounts(12, 3)) }
    }

    @Test fun aiReadingNotSetUp() = shoot("settings-ai-reading-not-set-up") { AiReadingPicture(AiStatus.Ready(SettingsFakes.atomCloudOnly)) }

    @Test fun aiReadingNotInstalled() = shoot("settings-ai-reading-not-installed") { AiReadingPicture(AiStatus.NotInstalled) }

    @Composable
    private fun AiReadingPicture(status: AiStatus, onBack: (() -> Unit)? = {}, summaries: DigestCounts? = null) = AiReadingContent(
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
