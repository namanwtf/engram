package io.github.namanwtf.engram.core.setup

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** What a maker's settings page is about: letting the app start and stay (app launch, auto-start) or its battery limits. */
enum class MakerPageKind(val wire: String) {
    LAUNCH("launch"), BATTERY("battery");

    companion object { fun parse(s: String?): MakerPageKind? = entries.firstOrNull { it.wire == s } }
}

/**
 * One settings screen of a maker's own app, by component. [extras] are put into the intent; the values "@package" and "@label" stand
 * for Engram's package name and its label.
 */
data class MakerPage(val kind: MakerPageKind, val packageName: String, val className: String, val extras: Map<String, String> = emptyMap()) {
    fun extrasFor(packageName: String, label: String): Map<String, String> =
        extras.mapValues { (_, v) -> when (v) { PACKAGE -> packageName; LABEL -> label; else -> v } }

    companion object {
        const val PACKAGE = "@package"
        const val LABEL = "@label"
    }
}

/** One maker (or a family of brands that share a system): [id] names its words in the app's resources, [match] its manufacturer or brand names. */
data class Maker(val id: String, val match: List<String>, val pages: List<MakerPage>) {
    fun pages(kind: MakerPageKind): List<MakerPage> = pages.filter { it.kind == kind }
}

/**
 * The table of phone makers whose own software stops apps in the background, and where their settings for that live. It is one data file,
 * `engram/maker-settings.json` in this module's resources, so the table, its test and the build's package-visibility check read the same
 * thing. None of it is verified on a phone (no device here); every page is resolved before it is started, and when none resolves the
 * app opens its own App info page instead.
 */
object MakerSettings {
    const val RESOURCE = "/engram/maker-settings.json"

    /** The table shipped with the app. */
    val table: List<Maker> by lazy {
        val text = MakerSettings::class.java.getResourceAsStream(RESOURCE)?.use { it.readBytes().decodeToString() }
            ?: error("$RESOURCE is missing")
        parse(text)
    }

    /** Reads the table. Throws on anything malformed: the file is part of the build, so a mistake must fail the tests, not hide a maker. */
    fun parse(text: String): List<Maker> {
        val root = Json.parseToJsonElement(text).jsonObject
        require(root["v"]?.jsonPrimitive?.contentOrNull == "1") { "maker table: unknown version" }
        return (root["makers"] as JsonArray).map { m ->
            val o = m.jsonObject
            val id = o.str("id")
            require(ID.matches(id)) { "maker table: bad id $id" }
            val match = o["match"]!!.jsonArray.map { it.jsonPrimitive.content.lowercase().trim() }.filter { it.isNotEmpty() }
            require(match.isNotEmpty()) { "maker table: $id matches nothing" }
            val pages = o["intents"]!!.jsonArray.map { p ->
                val po = p.jsonObject
                val kind = MakerPageKind.parse(po.str("kind")) ?: error("maker table: $id has an unknown kind")
                val extras = (po["extras"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content } ?: emptyMap()
                MakerPage(kind, po.str("package"), po.str("class"), extras)
            }
            require(pages.isNotEmpty()) { "maker table: $id has no page" }
            pages.forEach { require(NAME.matches(it.packageName) && NAME.matches(it.className)) { "maker table: $id has a malformed component" } }
            Maker(id, match, pages)
        }.also { makers -> require(makers.map { it.id }.toSet().size == makers.size) { "maker table: an id is listed twice" } }
    }

    /**
     * The maker of this phone from Android's `Build.MANUFACTURER` and `Build.BRAND`, or null for a phone whose maker adds no limits of
     * its own that Engram knows of (Pixel, Motorola, Sony, Fairphone and others). A name matches when it starts with one of a maker's names.
     */
    fun forDevice(manufacturer: String?, brand: String?, makers: List<Maker> = table): Maker? {
        val names = listOfNotNull(manufacturer, brand).map { it.lowercase().trim() }.filter { it.isNotEmpty() }
        // the manufacturer first: an Honor phone that says "HUAWEI" as its brand (older ones) is still found by its maker
        for (n in names) makers.firstOrNull { m -> m.match.any { n.startsWith(it) } }?.let { return it }
        return null
    }

    /** Every package the table may open: the app must be allowed to see them (Android 11+ package visibility) or none would resolve. */
    fun packages(makers: List<Maker> = table): Set<String> = makers.flatMap { m -> m.pages.map { it.packageName } }.toSortedSet()

    /**
     * The first page of [kind] that [resolves] says exists on this phone, in table order, or null: the caller then opens its App info page.
     * [resolves] is the package manager's answer for a component; it must not throw (a failure counts as "does not resolve").
     */
    fun resolve(maker: Maker?, kind: MakerPageKind, resolves: (MakerPage) -> Boolean): MakerPage? =
        maker?.pages(kind)?.firstOrNull { runCatching { resolves(it) }.getOrDefault(false) }

    private fun JsonObject.str(k: String): String = this[k]?.jsonPrimitive?.contentOrNull ?: error("maker table: \"$k\" is missing")

    private val ID = Regex("[a-z][a-z0-9_]{1,30}")
    private val NAME = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_$]*)+")
}
