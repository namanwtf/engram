package io.github.namanwtf.engram.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import io.github.namanwtf.engram.BuildConfig
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.Footnote
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.Monogram
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.common.ValueRow
import io.github.namanwtf.engram.ui.state.SessionModels
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * About in the app (D423): this build's version and number, and the two addresses opened by the app the person uses for links. Engram
 * asks for no permission for this: the browser fetches the page, Engram never does.
 */
@Composable
fun AboutScreen(models: SessionModels, onBack: (() -> Unit)?) {
    val context = LocalContext.current
    AboutContent(
        version = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        onBack = onBack,
        onOpen = { url ->
            val view = Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
            try { context.startActivity(view) } catch (_: ActivityNotFoundException) { models.controller.message(R.string.msg_no_link_app) }
        },
    )
}

/**
 * About (D423): Engram's monogram, its version, and the Cosmos suite it belongs to; the licence, GPL-3.0, with where to read it; the
 * source code; and the open-source parts inside the app with their licences, as `docs/licenses.md` lists them. Each address is also
 * written out, for a phone with no browser.
 */
@Composable
fun AboutContent(version: String, onOpen: (String) -> Unit, onBack: (() -> Unit)?) {
    val colors = MiuixTheme.colorScheme
    val licenceUrl = stringResource(R.string.about_license_url)
    val sourceUrl = stringResource(R.string.about_source_url)
    LazyTitlePage(title = stringResource(R.string.settings_about), onBack = onBack) {
        item(key = "who") {
            Column(
                Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp).semantics(mergeDescendants = true) {},
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Monogram(stringResource(R.string.app_name), size = 64.dp)
                Text(stringResource(R.string.app_name), fontSize = 20.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
                Text(stringResource(R.string.about_version, version), fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
                Text(
                    stringResource(R.string.about_cosmos), fontSize = 14.sp, color = colors.onSurfaceVariantSummary, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp),
                )
            }
        }
        item(key = "licence") {
            SettingsGroup(title = stringResource(R.string.about_license), first = true) {
                TextRow(stringResource(R.string.about_license_body))
                ArrowRow(
                    title = stringResource(R.string.about_license_read), summary = stringResource(R.string.about_license_url_short),
                    onClick = { onOpen(licenceUrl) },
                )
            }
        }
        item(key = "source") {
            SettingsGroup(footer = stringResource(R.string.about_source_body)) {
                ArrowRow(
                    title = stringResource(R.string.about_source), summary = stringResource(R.string.about_source_url_short),
                    onClick = { onOpen(sourceUrl) },
                )
            }
        }
        item(key = "notices") {
            val names = stringArrayResource(R.array.about_notice_names)
            val licences = stringArrayResource(R.array.about_notice_licences)
            SettingsGroup(title = stringResource(R.string.about_notices), footer = stringResource(R.string.about_notices_body)) {
                names.forEachIndexed { i, name -> ValueRow(name, licences.getOrElse(i) { "" }) }
            }
        }
        item(key = "promise") { Footnote(stringResource(R.string.privacy_promise), center = true) }
    }
}
