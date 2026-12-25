package io.github.namanwtf.engram.ui.today

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.health.HealthFix
import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.store.NamingCandidate
import io.github.namanwtf.engram.core.store.PlaceLabel
import io.github.namanwtf.engram.ui.common.SuggestionCard
import io.github.namanwtf.engram.ui.memory.NamePlaceCard
import io.github.namanwtf.engram.ui.settings.SettingsPage
import io.github.namanwtf.engram.ui.setup.ProblemRow
import io.github.namanwtf.engram.ui.state.CallsPlacesModel
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.state.Suggestion

/** What the one suggestion does (D420), on Today since D432; the screenshot tests pass no-ops. */
interface SuggestionActions {
    fun fixHealth(p: HealthProblem) {}
    fun healthNormal(p: HealthProblem.Quiet) {}
    fun healthLeave(p: HealthProblem.TextFailed) {}
    fun openBackup() {}
    fun dismissBackupCard() {}
    fun namePlace(anchorItemId: String, name: String, label: PlaceLabel) {}
    fun ignorePlace(anchorItemId: String) {}
    /** The question about a place was shown (D424): it is asked that day only. */
    fun placeAsked(anchorItemId: String) {}
}

/**
 * What may sit at the top of Today, one at a time (D420, moved from Memory by D432): a source that looks stopped ([problem], D122,
 * D417, with the apps' names in [labels]), "Save your backup words" ([backupCard], D100), and a regular place to name ([naming], D415).
 */
data class TopSuggestion(
    val problem: HealthProblem? = null,
    val labels: Map<String, String> = emptyMap(),
    val backupCard: Boolean = false,
    val naming: NamingCandidate? = null,
)

/** The suggestion's taps, done by the models: as they were on Memory (D420). */
fun suggestionActions(models: SessionModels, local: CallsPlacesModel?, onOpenPage: (SettingsPage) -> Unit): SuggestionActions = object : SuggestionActions {
    override fun fixHealth(p: HealthProblem) {
        when (p.fix) {
            HealthFix.SOURCE_ACCESS -> models.setup.fixAccess(CaptureSource.parse((p as? HealthProblem.AccessLost)?.source ?: p.key))
            HealthFix.RECONNECT_LISTENER -> models.setup.reconnectListener()
            // "Keep Engram running": battery saving and the maker's own settings, auto-launch among them (D417)
            HealthFix.BACKGROUND, HealthFix.AUTO_LAUNCH -> onOpenPage(SettingsPage.RUNNING)
            HealthFix.READ_NOW -> models.shots.readNow()
            HealthFix.READ_AGAIN -> models.shots.readAgain()
            HealthFix.MODELS -> onOpenPage(SettingsPage.MODELS)
        }
    }
    override fun healthNormal(p: HealthProblem.Quiet) = models.setup.markNormal(p)
    override fun healthLeave(p: HealthProblem.TextFailed) = models.shots.leaveFailed()
    override fun openBackup() = onOpenPage(SettingsPage.BACKUP)
    override fun dismissBackupCard() = models.memory.dismissBackupCard()
    override fun namePlace(anchorItemId: String, name: String, label: PlaceLabel) { local?.namePlace(anchorItemId, name, label) }
    override fun ignorePlace(anchorItemId: String) { local?.ignorePlace(anchorItemId) }
    override fun placeAsked(anchorItemId: String) { local?.placeAsked(anchorItemId) }
}

/** The one suggestion (D420), as the white card it was on Home and Memory (D240, D270). */
@Composable
fun TopSuggestionCard(suggestion: Suggestion, top: TopSuggestion, actions: SuggestionActions, modifier: Modifier) {
    when (suggestion) {
        // a source that looks stopped (D122): the one tap that may fix it
        Suggestion.PROBLEM -> top.problem?.let { p ->
            ProblemRow(
                p, top.labels, onFix = { actions.fixHealth(p) }, modifier = modifier,
                onNormal = (p as? HealthProblem.Quiet)?.let { q -> { actions.healthNormal(q) } },
                onLeave = (p as? HealthProblem.TextFailed)?.let { f -> { actions.healthLeave(f) } },
            )
        }
        Suggestion.BACKUP -> SuggestionCard(
            title = stringResource(R.string.backup_card_title), body = stringResource(R.string.backup_card_body),
            actionLabel = stringResource(R.string.backup_card_open), onAction = actions::openBackup,
            dismissLabel = stringResource(R.string.backup_card_dismiss), onDismiss = actions::dismissBackupCard, icon = Icons.Outlined.Key, modifier = modifier,
        )
        Suggestion.NAME_PLACE -> top.naming?.let { n ->
            NamePlaceCard(
                n, onName = { name, label -> actions.namePlace(n.anchorItemId, name, label) }, onIgnore = { actions.ignorePlace(n.anchorItemId) },
                modifier = modifier, onShown = { actions.placeAsked(n.anchorItemId) },
            )
        }
    }
}
