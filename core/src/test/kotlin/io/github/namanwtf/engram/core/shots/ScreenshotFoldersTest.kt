package io.github.namanwtf.engram.core.shots

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Screenshots from any screenshot folder (D416), in the three forms the media database gives a folder. */
class ScreenshotFoldersTest {
    @Test fun everyPhonesScreenshotFolderCounts() {
        val paths = listOf(
            "Pictures/Screenshots/", // Pixel, Nothing, Motorola, Honor (MagicOS), Huawei
            "DCIM/Screenshots/", // Samsung, Xiaomi (MIUI, HyperOS), OnePlus, Oppo, Realme, Vivo
            "Screenshots/", // some phones keep it at the top of the storage
            "Pictures/Screenshot/",
            "DCIM/screenshots/",
            "Pictures/Screen capture/",
            "Pictures/Screen_Captures/",
            "DCIM/Screenshots/Chrome/", // a folder per app inside it
            "Pictures/Screenshots/WhatsApp/",
        )
        for (p in paths) assertTrue(ScreenshotFolders.matches(relativePath = p, bucket = null), p)
    }

    @Test fun theBucketNameAloneCounts() {
        for (b in listOf("Screenshots", "screenshots", "Screenshot", "Screen Shots", "Screen-captures")) {
            assertTrue(ScreenshotFolders.matches(relativePath = null, bucket = b), b)
        }
    }

    @Test fun beforeAndroid10TheFullPathsFoldersCount() {
        assertTrue(ScreenshotFolders.matches(null, null, "/storage/emulated/0/Pictures/Screenshots/Screenshot_20261220-101500.png"))
        assertTrue(ScreenshotFolders.matches(null, null, "/storage/emulated/0/DCIM/Screenshots/Screenshot_20261220.jpg"))
        assertTrue(ScreenshotFolders.matches(null, null, "/storage/emulated/0/Screenshots/a.png"))
        assertTrue(ScreenshotFolders.matches(null, null, "/storage/1234-ABCD/DCIM/Screenshots/a.png")) // a memory card
    }

    @Test fun otherFoldersDoNot() {
        val paths = listOf(
            "DCIM/Camera/", "Pictures/", "Download/", "Pictures/WhatsApp/", "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/",
            "Pictures/Screen Recorder/", "Movies/Screenrecords/", "Pictures/ScreenshotsOld2019/", "Pictures/MyScreens/", "DCIM/", "",
        )
        for (p in paths) assertFalse(ScreenshotFolders.matches(relativePath = p, bucket = null), p)
        assertFalse(ScreenshotFolders.matches(null, "Camera"))
        assertFalse(ScreenshotFolders.matches(null, "WhatsApp Images"))
        assertFalse(ScreenshotFolders.matches(null, null, null))
        assertFalse(ScreenshotFolders.matches("  ", " ", " "))
    }

    @Test fun theFilesOwnNameNeverCounts() {
        // a screenshot someone sent, saved by a chat app, is not this phone's screenshot
        assertFalse(ScreenshotFolders.matches(null, null, "/storage/emulated/0/Pictures/WhatsApp/Screenshots"))
        assertFalse(ScreenshotFolders.matches(null, null, "/storage/emulated/0/Download/Screenshot_20261220.png"))
        assertFalse(ScreenshotFolders.matches("Download/", "Download", "/storage/emulated/0/Download/Screenshot_1.png"))
    }

    @Test fun theQueryHintFindsEveryName() {
        // the media database is asked for folders containing HINT; a name without it would never come back to be matched
        for (n in ScreenshotFolders.NAMES) assertTrue(ScreenshotFolders.HINT in n, n)
    }

    @Test fun longOrStrangeInputIsNotAScreenshot() {
        assertFalse(ScreenshotFolders.isFolder("s".repeat(200) + "screenshots"))
        assertFalse(ScreenshotFolders.matches("a/".repeat(600) + "Screenshots/", null))
        assertTrue(ScreenshotFolders.matches("DCIM\\Screenshots\\", null))
    }
}
