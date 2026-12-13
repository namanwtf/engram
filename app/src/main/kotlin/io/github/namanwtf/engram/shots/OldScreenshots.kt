package io.github.namanwtf.engram.shots

import android.content.Context
import android.content.Intent
import io.github.namanwtf.engram.MainActivity
import io.github.namanwtf.engram.ui.settings.SettingsPage

/**
 * The way to "Old screenshots you may not need" (D190) from elsewhere. **The night review (program part 5)** shows
 * `ExpiryCandidates(store, Shots.importance(context)).count(now, cap)` ("23 old screenshots can go"; a result equal to the cap, say
 * 100, reads as "100 or more", and stops the count there) and links here: inside the app with
 * `NavState.openSettings(PAGE)` (the saved route is [ROUTE]), from its notification with [intent]. The intent carries the page's name
 * only; it opens once the memory is open, and only these pages can be opened this way.
 */
object OldScreenshots {
    val PAGE = SettingsPage.OLD_SCREENSHOTS
    /** The page as the navigation saves it (`Detail.Settings(PAGE).encode()`). */
    const val ROUTE = "s:OLD_SCREENSHOTS"
    const val EXTRA_PAGE = "io.github.namanwtf.engram.extra.OPEN_PAGE"

    /** The pages an intent may open: the screenshot pages, nothing that acts by itself. */
    private val OPENABLE = setOf(SettingsPage.OLD_SCREENSHOTS, SettingsPage.SCREENSHOTS)

    fun intent(context: Context, page: SettingsPage = PAGE): Intent =
        Intent(context, MainActivity::class.java).putExtra(EXTRA_PAGE, page.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** The page an intent asks for, if it is one that may be opened this way. */
    fun pageOf(intent: Intent?): SettingsPage? {
        val name = intent?.getStringExtra(EXTRA_PAGE)?.takeIf { it.length <= 64 } ?: return null
        return SettingsPage.entries.firstOrNull { it.name == name }?.takeIf { it in OPENABLE }
    }
}
