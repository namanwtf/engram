package io.github.namanwtf.engram.link

import android.content.Context
import io.github.namanwtf.engram.BuildConfig
import io.github.namanwtf.engram.core.link.DataClass
import io.github.namanwtf.engram.core.link.Fingerprint
import io.github.namanwtf.engram.core.link.PinnedApp
import io.github.namanwtf.engram.core.link.TrustPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Loads the pinned allowlist: `config/cosmos-trust.json`, resolved at build time into the asset `cosmos-trust.json`. */
object TrustConfig {
    @Volatile private var cached: TrustPolicy? = null
    @Volatile private var cachedApps: List<PinnedApp>? = null

    fun policy(context: Context): TrustPolicy = cached ?: synchronized(this) { cached ?: load(context).also { cached = it } }

    /** The entries of the config file as built into this APK, without the debug build's own entry. */
    fun pinnedApps(context: Context): List<PinnedApp> = cachedApps ?: synchronized(this) { cachedApps ?: read(context).also { cachedApps = it } }

    private fun read(context: Context): List<PinnedApp> {
        val text = context.assets.open("cosmos-trust.json").use { String(it.readBytes()) }
        return (Json.parseToJsonElement(text).jsonObject["apps"] as? JsonArray).orEmpty().map { it.jsonObject }.map { a ->
            PinnedApp(
                name = a.s("name"), packageName = a.s("package"),
                certSha256 = (a["certs"] as? JsonArray).orEmpty().mapNotNull { Fingerprint.normalize((it as? JsonPrimitive)?.contentOrNull) }.toSet(),
                classes = (a["classes"] as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }.filter { it in DataClass.all }.toSet(),
            )
        }
    }

    private fun load(context: Context): TrustPolicy {
        val apps = pinnedApps(context).toMutableList()
        // A debug build trusts itself, so its own tests can play a client. This branch is a constant false in release builds.
        if (BuildConfig.DEBUG_TRUST) {
            val self = CallerIdentity.certs(context.packageManager, context.packageName).orEmpty()
            apps += PinnedApp("self (debug build)", context.packageName, self, DataClass.all.toSet())
        }
        return TrustPolicy(apps)
    }

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
}
