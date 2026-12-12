package io.github.namanwtf.engram.vault

import java.io.File
import java.io.FileOutputStream

/** Writes to a temporary file, forces it to disk, then renames (so a power cut leaves the old file or the new one, never half). */
internal fun writeAtomic(target: File, bytes: ByteArray) {
    val tmp = File(target.parentFile, target.name + ".tmp")
    FileOutputStream(tmp).use { it.write(bytes); it.flush(); it.fd.sync() }
    if (!tmp.renameTo(target)) { target.delete(); check(tmp.renameTo(target)) { "could not write ${target.name}" } }
}
