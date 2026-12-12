package io.github.namanwtf.engram.core.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** How an installed file came to be trusted. */
enum class Trust(val wire: String) {
    /** Its SHA-256 equals the pin compiled into the app. */
    PINNED("pinned"),
    /** No pin existed: the person compared the hash with the publisher's page and typed its first 8 characters. */
    CONFIRMED("confirmed");

    companion object { fun parse(s: String) = entries.firstOrNull { it.wire == s } ?: CONFIRMED }
}

/** The record kept for each installed file (plain JSON next to the files: models are public, so nothing here is secret). */
@Serializable
data class InstalledModel(
    val id: String,
    /** Engram's own name for the stored file: `<id>-<first 16 hex of the hash>.<format>`. */
    val storedName: String,
    val sha256: String,
    val size: Long,
    val trust: String,
    /** What the person typed when they accepted an unpinned file (the first 8 characters of the hash). */
    val confirmedPrefix: String? = null,
    val installedAt: Long,
)

@Serializable
private data class InventoryFile(val version: Int = 1, val installed: List<InstalledModel> = emptyList())

sealed interface ModelStatus {
    data object NotInstalled : ModelStatus
    data class Ready(val record: InstalledModel, val file: File) : ModelStatus
    /** The app now pins a different file than the one the person accepted earlier: it is not used until imported again. */
    data class PinChanged(val record: InstalledModel) : ModelStatus
    /** The stored file is gone, has another size than when it was checked, or its bytes no longer have the recorded SHA-256. */
    data class Damaged(val record: InstalledModel) : ModelStatus
}

/** A checked file waiting in the models directory to be switched on. */
class StagedModel internal constructor(val spec: ModelSpec, internal val file: File, val sha256: String, val size: Long) {
    /** True when the file matched the pin: it can be switched on without asking. */
    val pinned: Boolean get() = spec.sha256 != null
    /** What the person must type to accept an unpinned file. */
    val prefix: String get() = sha256.take(ModelInventory.CONFIRM_CHARS)
}

sealed interface StageResult {
    data class Ready(val staged: StagedModel) : StageResult
    data class Rejected(val reason: Reason, val detail: String = "") : StageResult
    enum class Reason { UNKNOWN_MODEL, EMPTY, TOO_LARGE, SIZE_MISMATCH, HASH_MISMATCH, NOT_ONNX, NOT_TEXT, READ_FAILED, DISK }
}

sealed interface ActivateResult {
    data class Installed(val record: InstalledModel) : ActivateResult
    /** The typed characters did not match: nothing changed, the file stays staged so the person can try again. */
    data object WrongConfirmation : ActivateResult
    data class Failed(val why: String) : ActivateResult
}

/**
 * The imported model files of one phone: a directory (on Android, under `noBackupFilesDir`, so never in a backup) with the files and a
 * small `installed.json`. Generic: any feature asks [fileFor] with a model id from [ModelCatalog].
 *
 * Import is two steps. [stage] streams the picked file into the directory while hashing it (64 KiB at a time, so memory stays bounded
 * whatever the size), stops at the entry's `maxBytes`, checks the size and the SHA-256 against the pin when there is one, and a cheap
 * format check (an ONNX file starts with protobuf field 1, `ir_version`; a dictionary is valid UTF-8). [activate] then moves the file
 * into place with an atomic rename and writes the record: at once for a pinned file; for an unpinned one only when the person typed
 * the first 8 characters of the hash they compared on the publisher's page (that decision is recorded with the file).
 *
 * Stored files have content-addressed names, so the record is the only switch: a crash between the rename and the record leaves an
 * unused file that [cleanUp] removes, never a half-written or mismatched model.
 */
class ModelInventory(val dir: File, val catalog: ModelCatalog, private val now: () -> Long = System::currentTimeMillis) {
    private val recordFile = File(dir, "installed.json")
    private val json = Json { ignoreUnknownKeys = true }
    /** Stored file name -> its modification time when [verifiedFileFor] last hashed it in this process and found the recorded hash. */
    private val rechecked = HashMap<String, Long>()
    /** Stored files whose bytes no longer hash to their record (found by [verifiedFileFor]); damaged until imported again. */
    private val corrupt = HashSet<String>()

    @Synchronized fun installed(): List<InstalledModel> = read().installed

    @Synchronized fun status(id: String): ModelStatus = statusIn(read(), corrupt, id)

    private fun statusIn(inv: InventoryFile, corrupt: Set<String>, id: String): ModelStatus {
        val spec = catalog[id] ?: return ModelStatus.NotInstalled
        val r = inv.installed.firstOrNull { it.id == id } ?: return ModelStatus.NotInstalled
        if (!sane(r, spec)) return ModelStatus.Damaged(r) // installed.json was edited, or written by something else
        if (spec.sha256 != null && spec.sha256 != r.sha256) return ModelStatus.PinChanged(r)
        val f = File(dir, r.storedName)
        if (!f.isFile || f.length() != r.size || r.storedName in corrupt) return ModelStatus.Damaged(r)
        return ModelStatus.Ready(r, f)
    }

    /** The checked file for [id], or null when it is not installed, damaged, or no longer matches the pin. Cheap: size only. */
    fun fileFor(id: String): File? = (status(id) as? ModelStatus.Ready)?.file

    /**
     * [fileFor], with the file's SHA-256 computed again from its bytes, for a caller about to open it (decisions D82): what the runtime
     * parses is what was checked at import. Once per stored file per process (and again if its modification time changes), streamed
     * so memory stays bounded; a large model takes a second or two, so call it off the main thread. A file whose bytes no longer match
     * its record is not returned and shows as [ModelStatus.Damaged] until it is imported again.
     */
    fun verifiedFileFor(id: String): File? {
        val ready = status(id) as? ModelStatus.Ready ?: return null
        val f = ready.file
        val stamp = f.lastModified()
        synchronized(this) { if (rechecked[f.name] == stamp) return f }
        // hashed outside the lock, so other calls go on; a read error is the disk, not the file: nothing is recorded, the next open retries
        val ok = try { sha256(f) == ready.record.sha256 } catch (_: IOException) { return null }
        synchronized(this) {
            // the record or the file may have changed while hashing (a re-import, a removal): a verdict is kept only for the very file
            // that was hashed, still named by the record, unchanged since
            val same = (status(id) as? ModelStatus.Ready)?.record == ready.record && f.lastModified() == stamp && f.length() == ready.record.size
            if (!same) return null
            if (ok) rechecked[f.name] = stamp else corrupt += f.name
        }
        return if (ok) f else null
    }

    /**
     * The status of every id from one reading of `installed.json`, for a caller that asks about many ids at once (a speech model's
     * files): they all see the same record, even if an import switches a file on meanwhile.
     */
    @Synchronized fun snapshot(): (String) -> ModelStatus {
        val inv = read()
        val bad = corrupt.toSet()
        return { id -> statusIn(inv, bad, id) }
    }

    fun stage(id: String, input: InputStream): StageResult {
        val spec = catalog[id] ?: return StageResult.Rejected(StageResult.Reason.UNKNOWN_MODEL)
        if (!dir.isDirectory && !dir.mkdirs()) return StageResult.Rejected(StageResult.Reason.DISK)
        val part = File(dir, ".staging-" + UUID.randomUUID() + ".part")
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        var first = -1
        val limit = spec.sizeBytes ?: spec.maxBytes
        try {
            FileOutputStream(part).use { out ->
                val buf = ByteArray(BUFFER)
                while (true) {
                    val n = try { input.read(buf) } catch (e: IOException) { return reject(part, StageResult.Reason.READ_FAILED, e.javaClass.simpleName) }
                    if (n < 0) break
                    if (n == 0) continue
                    if (first < 0) first = buf[0].toInt() and 0xff
                    size += n
                    if (size > limit) return reject(part, if (spec.sizeBytes != null) StageResult.Reason.SIZE_MISMATCH else StageResult.Reason.TOO_LARGE)
                    digest.update(buf, 0, n)
                    out.write(buf, 0, n)
                }
                out.flush()
                out.fd.sync()
            }
        } catch (e: IOException) {
            return reject(part, StageResult.Reason.DISK, e.javaClass.simpleName)
        }
        if (size == 0L) return reject(part, StageResult.Reason.EMPTY)
        if (spec.sizeBytes != null && size != spec.sizeBytes) return reject(part, StageResult.Reason.SIZE_MISMATCH, "$size")
        val sha = hex(digest.digest())
        if (spec.sha256 != null && sha != spec.sha256) return reject(part, StageResult.Reason.HASH_MISMATCH, sha)
        when (spec.format) {
            "onnx" -> if (first != ONNX_FIRST_BYTE) return reject(part, StageResult.Reason.NOT_ONNX)
            "text" -> if (!isUtf8(part)) return reject(part, StageResult.Reason.NOT_TEXT)
        }
        return StageResult.Ready(StagedModel(spec, part, sha, size))
    }

    /** Switches a staged file on. [typed] is what the person typed; it is required (and must match) only when the entry has no pin. */
    @Synchronized fun activate(staged: StagedModel, typed: String? = null): ActivateResult {
        val spec = staged.spec
        val confirmed = typed?.trim()?.lowercase()
        if (!staged.pinned && confirmed != staged.prefix) return ActivateResult.WrongConfirmation
        // checked again just before it is switched on: the hash that was shown (or matched the pin) is the hash of what gets used
        if (!staged.file.isFile || staged.file.length() != staged.size || sha256(staged.file) != staged.sha256) {
            staged.file.delete()
            return ActivateResult.Failed("the checked file changed")
        }
        val stored = storedName(spec, staged.sha256)
        val target = File(dir, stored)
        try {
            Files.move(staged.file.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            return ActivateResult.Failed(e.javaClass.simpleName)
        }
        val record = InstalledModel(
            spec.id, stored, staged.sha256, staged.size,
            if (staged.pinned) Trust.PINNED.wire else Trust.CONFIRMED.wire,
            if (staged.pinned) null else confirmed, now(),
        )
        val old = read().installed.firstOrNull { it.id == spec.id }
        write(InventoryFile(installed = read().installed.filter { it.id != spec.id } + record))
        corrupt -= stored; rechecked -= stored // the same bytes imported again over a damaged copy are checked afresh
        if (old != null && old.storedName != stored) fileOf(old)?.delete()
        return ActivateResult.Installed(record)
    }

    /** Throws a staged file away (the person cancelled, or typed wrongly and gave up). */
    fun discard(staged: StagedModel) { staged.file.delete() }

    @Synchronized fun remove(id: String): Boolean {
        val inv = read()
        val r = inv.installed.firstOrNull { it.id == id } ?: return false
        write(inv.copy(installed = inv.installed.filter { it.id != id }))
        fileOf(r)?.delete()
        corrupt -= r.storedName; rechecked -= r.storedName
        return true
    }

    /** Deletes every model file and the record (part of "delete the vault"): OCR and speech alike, and anything else in the folder. */
    @Synchronized fun deleteAll() {
        dir.listFiles()?.forEach { it.deleteRecursively() }
        corrupt.clear(); rechecked.clear()
    }

    /**
     * Removes staging leftovers and files no record points at (a crash in the middle of an import). Call once at start. Only plain
     * files: a directory in the folder (the `<model id>/` speech folders that builds before D79 looked in) is never touched here;
     * [deleteAll] removes everything.
     */
    @Synchronized fun cleanUp() {
        val keep = read().installed.map { it.storedName }.toSet() + recordFile.name
        dir.listFiles()?.forEach { f -> if (f.isFile && f.name !in keep) f.delete() }
    }

    /** The record's file, only when its name has the form this class gives (so a bad record can never point outside [dir]). */
    private fun fileOf(r: InstalledModel): File? = if (STORED_NAME.matches(r.storedName)) File(dir, r.storedName) else null

    private fun sane(r: InstalledModel, spec: ModelSpec) =
        SHA.matches(r.sha256) && r.storedName == storedName(spec, r.sha256) && STORED_NAME.matches(r.storedName)

    private fun storedName(spec: ModelSpec, sha: String) = "${spec.id}-${sha.take(16)}.${spec.format}"

    private fun reject(part: File, reason: StageResult.Reason, detail: String = ""): StageResult.Rejected {
        part.delete()
        return StageResult.Rejected(reason, detail)
    }

    private fun read(): InventoryFile = try {
        if (recordFile.isFile) json.decodeFromString(InventoryFile.serializer(), recordFile.readText()) else InventoryFile()
    } catch (_: Exception) { InventoryFile() } // a damaged record means "nothing installed": the files are then cleaned up and imported again

    private fun write(inv: InventoryFile) {
        dir.mkdirs()
        val tmp = File(dir, recordFile.name + ".tmp")
        FileOutputStream(tmp).use { it.write(json.encodeToString(InventoryFile.serializer(), inv).toByteArray()); it.flush(); it.fd.sync() }
        Files.move(tmp.toPath(), recordFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun isUtf8(f: File): Boolean {
        val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        return try { decoder.decode(ByteBuffer.wrap(f.readBytes())); true } catch (_: CharacterCodingException) { false }
    }

    companion object {
        const val CONFIRM_CHARS = 8
        /** `<model id>-<first 16 hex digits of the SHA-256>.<format>`: no path separators, no dots but the one before the format. */
        val STORED_NAME = Regex("[a-z0-9][a-z0-9-]{1,63}-[0-9a-f]{16}\\.(onnx|text)")
        private val SHA = Regex("[0-9a-f]{64}")
        private const val BUFFER = 64 * 1024
        /** Protobuf tag of field 1 (ModelProto.ir_version, varint): every ONNX file written by the usual exporters starts with it. */
        private const val ONNX_FIRST_BYTE = 0x08

        fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it.toInt() and 0xff) }

        /** SHA-256 of a file, streamed. */
        fun sha256(f: File): String {
            val d = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { s -> val buf = ByteArray(BUFFER); while (true) { val n = s.read(buf); if (n < 0) break; d.update(buf, 0, n) } }
            return hex(d.digest())
        }
    }
}
