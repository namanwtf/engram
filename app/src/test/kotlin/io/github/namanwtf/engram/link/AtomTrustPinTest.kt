package io.github.namanwtf.engram.link

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The suite trusts Atom out of the box (D447). `config/cosmos-trust.json` carries Atom's public signing-certificate fingerprint as a
 * committed `cert`, so a build with no `ATOM_CERT_SHA256` repository variable still pins Atom instead of fail-closing to "cannot check
 * Atom's signature". The repository variable, when set, overrides it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AtomTrustPinTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val atomPackage = "io.github.namanwtf.atom"
    private val atomCert = "d2b83bec14ad2b0ee6a01885461a0a9dbd78a4b3d374d292714de863b47a4578"

    private fun repoFile(rel: String): File {
        var d: File? = File("").absoluteFile
        while (d != null) {
            File(d, rel).let { if (it.exists()) return it }
            d = d.parentFile
        }
        error("could not find $rel from ${File("").absoluteFile}")
    }

    /** The committed source of truth: the file a maintainer edits carries Atom's exact public fingerprint. */
    @Test fun theConfigCommitsAtomsFingerprint() {
        val root = Json.parseToJsonElement(repoFile("config/cosmos-trust.json").readText()).jsonObject
        val atom = root["apps"]!!.jsonArray.map { it.jsonObject }.single { it["package"]?.jsonPrimitive?.content == atomPackage }
        val cert = atom["cert"]?.jsonPrimitive?.content
            ?: error("the Atom entry has no committed `cert`; the suite would not trust Atom without a repository variable")
        assertEquals(atomCert, cert.lowercase())
    }

    /**
     * The built asset the provider actually reads: Atom is pinned even though this build sets no ATOM_CERT_SHA256 variable, so the pin
     * comes from the committed fallback. Skipped (not failed) if a build does set the variable, so it can only pass via the fallback.
     */
    @Test fun atomIsPinnedInTheBuiltAllowlist() {
        assumeTrue("ATOM_CERT_SHA256 is set, so the committed fallback is not the source here", System.getenv("ATOM_CERT_SHA256").isNullOrBlank())
        val atom = TrustConfig.pinnedApps(app).single { it.packageName == atomPackage }
        assertTrue(atom.certSha256.isNotEmpty(), "Atom must be pinned out of the box, not left unverified")
        assertTrue(atomCert in atom.certSha256, "the built pin must hold Atom's committed fingerprint")
    }
}
