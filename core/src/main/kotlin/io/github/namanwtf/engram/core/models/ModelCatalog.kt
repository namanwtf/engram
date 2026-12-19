package io.github.namanwtf.engram.core.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One file Engram can import, as pinned in `models.json` (a resource of this module, compiled into the app). See docs/models.md.
 *
 * [sha256] and [sizeBytes] are the pin. While they are null (the owner has not yet published and pinned the file), an import is
 * accepted only after the person compares the file's SHA-256 with the publisher's page and types its first 8 characters.
 */
@Serializable
data class ModelSpec(
    /** Stable id the code asks for (`ModelInventory.fileFor(id)`). Lowercase letters, digits and dashes. */
    val id: String,
    /** What the file is for, for grouping: "ocr", "speech", later "embedding". */
    val feature: String,
    /**
     * For a model made of several files (a Whisper model: encoder, decoder, tokenizer...): the id of that model, e.g.
     * `speech-whisper-base`. Each file is still its own entry with its own pin; the entry's id is `<model>-<role>`.
     */
    val model: String? = null,
    /** Its part in the feature, e.g. "detector", "recognizer", "dictionary", "encoder", "tokenizer". */
    val role: String,
    /** For OCR recognisers and dictionaries: the script they read ("latin", "devanagari"). */
    val script: String? = null,
    /** One plain sentence for the Models screen (English; the screen shows its own translated label for the role). */
    val purpose: String,
    /** "onnx" (parsed only by ONNX Runtime) or "text" (a dictionary, read as UTF-8 lines). */
    val format: String,
    /** The file name the publisher uses, so the person can find it. Engram stores it under its own name. */
    val fileName: String,
    /** SPDX id of the file's licence; only OSI-approved licences are allowed (the test checks [OsiLicences]). */
    val licence: String,
    /** Where the file comes from: the publisher's repository at the revision the candidate was taken from. */
    val sourceUrl: String,
    /**
     * The direct link to the file's bytes at a fixed revision (a 40-hex commit in the path), for the person's browser and for the
     * Models workflow (`.github/workflows/models.yml`), which downloads it, measures it and proposes the pin. Engram never fetches it.
     */
    val downloadUrl: String,
    /** The page that shows the file's SHA-256 (to compare while it is not pinned). */
    val publisherPage: String,
    /** Exact size in bytes once pinned; null until then. */
    val sizeBytes: Long? = null,
    /** An import that grows past this is stopped (bounded disk use for an unpinned file). */
    val maxBytes: Long,
    /** Lowercase hex SHA-256 once pinned; null until then. */
    val sha256: String? = null,
    /** Total RAM the phone needs for this model to be offered. */
    val minRamMb: Int,
    /** Lowest Android API level the model is offered on. */
    val minSdk: Int = 26,
    /** Anything the owner must still check (shown in docs, not in the app). */
    val note: String = "",
) {
    val pinned: Boolean get() = sha256 != null
}

@Serializable
data class ModelCatalogFile(val version: Int, val models: List<ModelSpec>)

/** OSI-approved licences that model files may carry (SPDX ids). A model under any other licence is never added. */
object OsiLicences {
    val ALLOWED = setOf("Apache-2.0", "MIT", "BSD-2-Clause", "BSD-3-Clause", "MPL-2.0", "ISC", "Zlib")
}

class ModelCatalog(val models: List<ModelSpec>) {
    private val byId = models.associateBy { it.id }

    operator fun get(id: String): ModelSpec? = byId[id]

    fun forFeature(feature: String) = models.filter { it.feature == feature }

    /** The files of the multi-file model [modelId], in table order. */
    fun filesOf(modelId: String) = models.filter { it.model == modelId }

    /** Problems with the table itself; an empty list means it is sound. Checked by a unit test and again when the app loads it. */
    fun problems(): List<String> = buildList {
        val ids = HashSet<String>()
        for (m in models) {
            if (!ids.add(m.id)) add("${m.id}: duplicate id")
            if (!ID.matches(m.id)) add("${m.id}: id must be lowercase letters, digits and dashes")
            if (m.licence !in OsiLicences.ALLOWED) add("${m.id}: licence ${m.licence} is not on the OSI list")
            if (m.format !in FORMATS) add("${m.id}: unknown format ${m.format}")
            if (m.sha256 != null && !SHA.matches(m.sha256)) add("${m.id}: sha256 must be 64 lowercase hex characters")
            if (m.sizeBytes != null && (m.sizeBytes <= 0 || m.sizeBytes > m.maxBytes)) add("${m.id}: size must be positive and at most maxBytes")
            if (m.maxBytes <= 0 || m.maxBytes > HARD_MAX_BYTES) add("${m.id}: maxBytes out of range")
            if ((m.sha256 == null) != (m.sizeBytes == null)) add("${m.id}: pin the size together with the hash")
            if (!m.sourceUrl.startsWith("https://") || !m.publisherPage.startsWith("https://")) add("${m.id}: URLs must be https")
            if (!DOWNLOAD.matches(m.downloadUrl)) add("${m.id}: downloadUrl must be an https link to the file at a 40-hex revision")
            if (m.fileName != m.downloadUrl.substringAfterLast('/')) add("${m.id}: downloadUrl must end with the file name")
            if (m.fileName.contains('/') || m.fileName.contains('\\') || m.fileName.startsWith(".")) add("${m.id}: bad file name")
            if (m.minRamMb <= 0 || m.minSdk < 26) add("${m.id}: bad minimums")
            if (m.model != null && (!ID.matches(m.model) || m.id != "${m.model}-${m.role}")) add("${m.id}: a file of a model must have the id <model>-<role>")
        }
    }

    companion object {
        const val RESOURCE = "/io/github/namanwtf/engram/core/models/models.json"
        /** No model file Engram knows is anywhere near this; it bounds the disk an import can use. */
        const val HARD_MAX_BYTES = 1L shl 30
        private val ID = Regex("[a-z0-9][a-z0-9-]{1,63}")
        private val SHA = Regex("[0-9a-f]{64}")
        private val FORMATS = setOf("onnx", "text")
        /**
         * Direct links on the two hosts the candidates come from, pinned to a commit: `huggingface.co/<owner>/<repo>/resolve/<rev>/...`
         * and `raw.githubusercontent.com/<owner>/<repo>/<rev>/...`. A branch or tag name could move under the pin, so it is refused.
         */
        private val DOWNLOAD = Regex(
            "https://(huggingface\\.co/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/resolve|raw\\.githubusercontent\\.com/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)" +
                "/[0-9a-f]{40}(/[A-Za-z0-9_.-]+)+",
        )
        private val json = Json { ignoreUnknownKeys = false }

        fun parse(text: String): ModelCatalog = ModelCatalog(json.decodeFromString(ModelCatalogFile.serializer(), text).models)

        /** The table compiled into the app. */
        fun builtIn(): ModelCatalog {
            val text = ModelCatalog::class.java.getResourceAsStream(RESOURCE)?.use { it.readBytes().toString(Charsets.UTF_8) }
                ?: error("models.json is missing from the build")
            return parse(text).also { c -> c.problems().let { check(it.isEmpty()) { it.joinToString("; ") } } }
        }
    }
}

/** What the phone has, for deciding whether a model is offered at all. */
data class DeviceFit(val totalRamMb: Long, val sdk: Int) {
    fun fits(m: ModelSpec): Boolean = totalRamMb >= m.minRamMb && sdk >= m.minSdk
}
