package io.github.namanwtf.engram.link

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GppBad
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.CalmPage
import io.github.namanwtf.engram.ui.common.CalmText
import io.github.namanwtf.engram.ui.common.CalmTitle
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.MainButton
import io.github.namanwtf.engram.ui.common.QuietTextButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/*
 * The pages of [LinkApprovalActivity], in the calm look of the lock screen (D244): a round badge, a big title, the facts in white
 * cards, and the buttons at the foot. They only draw; who is asking, the checks and the answers stay in the activity.
 */

/** The system named no caller (or one without a certificate), or the request named no known data class: nothing to approve. */
@Composable
internal fun LinkUnknownPage(onClose: () -> Unit) {
    CalmPage(
        badge = Icons.Outlined.Shield,
        top = { CalmText(stringResource(R.string.link_unknown_caller), color = MiuixTheme.colorScheme.onSurface) },
        bottom = { MainButton(stringResource(R.string.link_close), onClose) },
    )
}

/** The package has the name of one of the suite's apps but not its signing key: it is refused, and there is nothing to allow. */
@Composable
internal fun LinkNotRealPage(pkg: String, onClose: () -> Unit) {
    CalmPage(
        badge = Icons.Outlined.GppBad,
        badgeWarning = true,
        top = {
            Text(
                stringResource(R.string.link_not_real_title), fontSize = 32.sp, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.error,
                modifier = Modifier.semantics { heading() },
            )
            CalmText(stringResource(R.string.link_not_real_body, pkg))
        },
        bottom = { MainButton(stringResource(R.string.link_close), onClose) },
    )
}

/**
 * The question itself. [label] is what the app calls itself (already made safe, shown on one line), [pkg] and [certLines] (each signer's
 * whole digest, in groups of four) say who it really is, [what] is the data class in words, [sensitive] adds the warning of the
 * sensitive class. [unlocked]: Allow, Not now and Don't allow; otherwise Unlock and Not now, and [failed] says the unlock did not work.
 */
@Composable
internal fun LinkApprovalPage(
    label: String,
    pkg: String,
    certLines: List<List<String>>,
    what: String,
    sensitive: Boolean,
    unlocked: Boolean,
    failed: Boolean,
    onAllow: () -> Unit,
    onNotNow: () -> Unit,
    onNever: () -> Unit,
    onUnlock: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    CalmPage(
        badge = Icons.Outlined.Shield,
        top = {
            CalmTitle(stringResource(R.string.link_title))
            GroupCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(label, fontSize = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.link_package, pkg), fontSize = 15.sp, color = colors.onSurface)
                    Text(stringResource(R.string.link_cert), fontSize = 13.sp, color = colors.onSurfaceVariantSummary, modifier = Modifier.padding(top = 6.dp))
                    for (lines in certLines) {
                        // the whole digest, never cut: at a large font size a line wraps between groups of four
                        Column { for (line in lines) Text(line, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = colors.onSurface) }
                    }
                    Text(stringResource(R.string.link_cert_note), fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
                }
            }
            GroupCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.link_wants), fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
                    Text(what, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                    if (sensitive) Text(stringResource(R.string.link_class_sensitive_warning), fontSize = 14.sp, color = colors.error)
                }
            }
            Text(stringResource(R.string.link_change_note), fontSize = 14.sp, color = colors.onSurfaceVariantSummary, modifier = Modifier.padding(horizontal = 4.dp))
        },
        bottom = {
            if (unlocked) {
                MainButton(stringResource(R.string.link_allow), onAllow)
                MainButton(stringResource(R.string.link_not_now), onNotNow, primary = false)
                QuietTextButton(stringResource(R.string.link_never), onNever)
            } else {
                CalmText(stringResource(R.string.link_unlock_first))
                if (failed) CalmText(stringResource(R.string.link_unlock_failed), color = colors.error, live = true)
                MainButton(stringResource(R.string.link_unlock), onUnlock)
                MainButton(stringResource(R.string.link_not_now), onNotNow, primary = false)
            }
        },
    )
}
