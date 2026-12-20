package io.github.namanwtf.engram.core.shots

/**
 * Which pictures in the phone's media database are screenshots (D415): those in a screenshot folder, wherever the phone keeps it. A
 * Pixel and most phones use `Pictures/Screenshots/`, Samsung, Xiaomi (MIUI, HyperOS) and OnePlus `DCIM/Screenshots/`, Honor (MagicOS)
 * and Huawei `Pictures/Screenshots/`, some phones `Screenshots/` at the top of the storage, and a few a folder named "Screenshot" or
 * "Screen capture", or one inside it (a folder per app). The media database gives the folder in three forms: `RELATIVE_PATH` (Android
 * 10 and later, "DCIM/Screenshots/"), `BUCKET_DISPLAY_NAME` (the folder's own name, "Screenshots") and, before Android 10, the file's
 * full path (`DATA`). A picture is a screenshot when any of them names such a folder. The file's own name never counts: a picture
 * someone sent, saved in a chat app's folder, is not a screenshot of this phone.
 */
object ScreenshotFolders {
    /**
     * Every name in [NAMES] contains this, so a query can ask the media database for rows whose folder contains it (`LIKE '%screen%'`,
     * without case) and [matches] decides on what comes back.
     */
    const val HINT = "screen"

    /** Folder names, compared without case and without spaces, '_', '-' or '.': "Screenshots", "screen_shots", "Screen capture". */
    internal val NAMES = setOf("screenshots", "screenshot", "screencapture", "screencaptures", "screencaps")

    /** Whether [name], one folder's name, is a screenshot folder. */
    fun isFolder(name: String?): Boolean {
        if (name.isNullOrBlank() || name.length > MAX_NAME) return false
        val plain = buildString(name.length) { for (ch in name) if (ch != ' ' && ch != '_' && ch != '-' && ch != '.') append(ch.lowercaseChar()) }
        return plain in NAMES
    }

    /**
     * Whether a media row is a screenshot: [relativePath] ("DCIM/Screenshots/", any folder of it counts), [bucket] (the folder's name)
     * or [dataPath] (the full path of the file, before Android 10; its folders count, the file's name does not).
     */
    fun matches(relativePath: String?, bucket: String?, dataPath: String? = null): Boolean =
        isFolder(bucket) || folders(relativePath, dropLast = false).any(::isFolder) || folders(dataPath, dropLast = true).any(::isFolder)

    private fun folders(path: String?, dropLast: Boolean): List<String> {
        if (path.isNullOrBlank() || path.length > MAX_PATH) return emptyList()
        val parts = path.replace('\\', '/').split('/').filter { it.isNotEmpty() }
        return if (dropLast) parts.dropLast(1) else parts
    }

    private const val MAX_NAME = 128
    private const val MAX_PATH = 1024
}
