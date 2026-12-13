package io.github.namanwtf.engram.ui.setup

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.health.HealthFix
import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.health.Rhythm
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.labelRes

/** The name of a watched source on screen: the app's name for one app's notifications, else the source's own name. */
@Composable
fun sourceName(source: String, app: String?, labels: Map<String, String>): String =
    if (app != null) labels[app] ?: app else stringResource(CaptureSource.parse(source).labelRes())

/** One plain line for a problem of the health report (D122). */
@Composable
fun problemText(p: HealthProblem, labels: Map<String, String>): String {
    val resources = LocalResources.current
    return when (p) {
        is HealthProblem.AccessLost -> stringResource(R.string.health_access_lost, sourceName(p.source, null, labels))
        is HealthProblem.ListenerStopped -> stringResource(R.string.health_listener_stopped)
        is HealthProblem.JobStopped ->
            if (p.overdue) stringResource(R.string.health_job_overdue, Format.when_(resources, p.since))
            else stringResource(R.string.health_job_stopped, Format.when_(resources, p.since))
        is HealthProblem.BootMissed -> stringResource(R.string.health_boot_missed)
        // "12 screenshots have waited 5 days for their text; plug in while Engram is open, or Read now" (D191): the late ones
        is HealthProblem.TextWaiting ->
            if (p.canRead) pluralStringResource(R.plurals.health_text_waiting, p.count, p.count)
            else pluralStringResource(R.plurals.health_text_waiting_models, p.count, p.count)
        is HealthProblem.TextFailed ->
            if (p.canRead) pluralStringResource(R.plurals.health_text_failed, p.count, p.count)
            else pluralStringResource(R.plurals.health_text_failed_models, p.count, p.count)
        is HealthProblem.Quiet -> {
            val name = sourceName(p.source, p.app, labels)
            val last = p.rhythm.lastAt
            if (p.rhythm.rhythm == Rhythm.SILENT_LONG || last == null) stringResource(R.string.health_silent_long_line, name)
            else stringResource(R.string.health_quiet_line, name, Format.when_(resources, last))
        }
    }
}

/** What a problem is about, for the content description of its buttons ("Check, for WhatsApp"). */
@Composable
fun problemSubject(p: HealthProblem, labels: Map<String, String>): String = when (p) {
    is HealthProblem.AccessLost -> sourceName(p.source, null, labels)
    is HealthProblem.ListenerStopped -> sourceName(CaptureSource.NOTIFICATION.wire, null, labels)
    is HealthProblem.JobStopped -> sourceName(p.key, null, labels)
    is HealthProblem.BootMissed -> stringResource(R.string.health_boot_name)
    is HealthProblem.TextWaiting, is HealthProblem.TextFailed -> stringResource(R.string.health_text_waiting_name)
    is HealthProblem.Quiet -> sourceName(p.source, p.app, labels)
}

/** The words on the one button that may fix it. */
@StringRes
fun fixLabel(fix: HealthFix): Int = when (fix) {
    HealthFix.SOURCE_ACCESS -> R.string.action_allow_again
    HealthFix.RECONNECT_LISTENER -> R.string.action_reconnect
    HealthFix.BACKGROUND -> R.string.action_check
    HealthFix.AUTO_LAUNCH -> R.string.action_open_auto_launch
    HealthFix.READ_NOW -> R.string.shots_read_now
    HealthFix.MODELS -> R.string.shots_open_models
    HealthFix.READ_AGAIN -> R.string.shots_read_again
}

/** The words of each maker of the table (D123): its name and the steps on its own settings. Null for an id the app has no words for. */
object MakerText {
    fun of(id: String): Pair<Int, Int>? = when (id) {
        "honor" -> R.string.maker_honor_name to R.string.maker_honor_steps
        "huawei" -> R.string.maker_huawei_name to R.string.maker_huawei_steps
        "xiaomi" -> R.string.maker_xiaomi_name to R.string.maker_xiaomi_steps
        "oppo" -> R.string.maker_oppo_name to R.string.maker_oppo_steps
        "vivo" -> R.string.maker_vivo_name to R.string.maker_vivo_steps
        "samsung" -> R.string.maker_samsung_name to R.string.maker_samsung_steps
        "asus" -> R.string.maker_asus_name to R.string.maker_asus_steps
        "meizu" -> R.string.maker_meizu_name to R.string.maker_meizu_steps
        "nokia" -> R.string.maker_nokia_name to R.string.maker_nokia_steps
        "transsion" -> R.string.maker_transsion_name to R.string.maker_transsion_steps
        else -> null
    }
}
