package io.github.namanwtf.engram.core.setup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The maker table (one data file) and how a page is chosen on a phone. */
class MakerSettingsTest {
    private val table = MakerSettings.table

    @Test fun theShippedTableLoadsAndCoversTheMakersThatStopApps() {
        assertEquals(listOf("honor", "huawei", "xiaomi", "oppo", "vivo", "samsung", "asus", "meizu", "nokia", "transsion"), table.map { it.id })
        // the owner's phone: Honor on MagicOS needs the app-launch page above all
        val honor = table.first { it.id == "honor" }
        assertEquals("com.hihonor.systemmanager", honor.pages(MakerPageKind.LAUNCH).first().packageName)
        for (m in table) assertTrue(m.pages.isNotEmpty(), m.id)
    }

    @Test fun aPhoneIsMatchedByManufacturerThenBrand() {
        assertEquals("honor", MakerSettings.forDevice("HONOR", "HONOR")?.id)
        // an older Honor made by Huawei says HUAWEI as its maker: its settings are Huawei's
        assertEquals("huawei", MakerSettings.forDevice("HUAWEI", "HONOR")?.id)
        assertEquals("xiaomi", MakerSettings.forDevice("Xiaomi", "Redmi")?.id)
        assertEquals("xiaomi", MakerSettings.forDevice("", "POCO")?.id)
        assertEquals("oppo", MakerSettings.forDevice("OnePlus", "OnePlus")?.id)
        assertEquals("oppo", MakerSettings.forDevice("realme", "realme")?.id)
        assertEquals("transsion", MakerSettings.forDevice("TECNO MOBILE LIMITED", "TECNO")?.id)
        assertEquals("nokia", MakerSettings.forDevice("HMD Global", "Nokia")?.id)
        assertEquals("samsung", MakerSettings.forDevice("samsung", "samsung")?.id)
        // makers that add nothing of their own
        assertNull(MakerSettings.forDevice("Google", "google"))
        assertNull(MakerSettings.forDevice("motorola", "motorola"))
        assertNull(MakerSettings.forDevice(null, null))
    }

    @Test fun theFirstPageThatResolvesIsOpenedElseNone() {
        val honor = MakerSettings.forDevice("HONOR", "HONOR")
        // MagicOS has the new package: its page comes first
        assertEquals("com.hihonor.systemmanager", MakerSettings.resolve(honor, MakerPageKind.LAUNCH) { true }?.packageName)
        // an older system has only the Huawei one
        assertEquals("com.huawei.systemmanager", MakerSettings.resolve(honor, MakerPageKind.LAUNCH) { it.packageName == "com.huawei.systemmanager" }?.packageName)
        // nothing resolves (the maker renamed it, or the phone hides it): the caller opens App info
        assertNull(MakerSettings.resolve(honor, MakerPageKind.LAUNCH) { false })
        // a package manager that throws counts as "does not resolve", and the next page is tried
        val oppo = MakerSettings.forDevice("OPPO", "OPPO")
        var asked = 0
        val page = MakerSettings.resolve(oppo, MakerPageKind.LAUNCH) { asked++; if (asked == 1) throw SecurityException("no") else true }
        assertEquals(oppo!!.pages(MakerPageKind.LAUNCH)[1], page)
        // no maker, or no page of that kind
        assertNull(MakerSettings.resolve(null, MakerPageKind.LAUNCH) { true })
        assertNull(MakerSettings.resolve(MakerSettings.forDevice("samsung", "samsung"), MakerPageKind.LAUNCH) { true })
    }

    @Test fun extrasNameThisApp() {
        val battery = table.first { it.id == "xiaomi" }.pages(MakerPageKind.BATTERY).single()
        assertEquals(mapOf("package_name" to "io.github.namanwtf.engram", "package_label" to "Engram"), battery.extrasFor("io.github.namanwtf.engram", "Engram"))
    }

    @Test fun packagesAreEveryPageOfTheTable() {
        val p = MakerSettings.packages()
        assertTrue("com.hihonor.systemmanager" in p && "com.miui.securitycenter" in p && "com.samsung.android.lool" in p)
        assertEquals(table.flatMap { m -> m.pages.map { it.packageName } }.toSet(), p)
    }

    @Test fun aMalformedTableFailsLoudly() {
        assertFailsWith<IllegalArgumentException> { MakerSettings.parse("""{"v": 2, "makers": []}""") }
        assertFailsWith<IllegalArgumentException> {
            MakerSettings.parse("""{"v": 1, "makers": [{"id": "x1", "match": ["x"], "intents": [{"kind": "launch", "package": "com.x", "class": "not a class"}]}]}""")
        }
        assertFailsWith<IllegalStateException> {
            MakerSettings.parse("""{"v": 1, "makers": [{"id": "x1", "match": ["x"], "intents": [{"kind": "reboot", "package": "com.x", "class": "com.x.A"}]}]}""")
        }
        assertFailsWith<IllegalArgumentException> {
            val one = """{"id": "x1", "match": ["x"], "intents": [{"kind": "launch", "package": "com.x", "class": "com.x.A"}]}"""
            MakerSettings.parse("""{"v": 1, "makers": [$one, $one]}""")
        }
    }
}
