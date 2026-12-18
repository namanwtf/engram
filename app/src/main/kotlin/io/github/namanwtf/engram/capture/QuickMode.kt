package io.github.namanwtf.engram.capture

/** What the capture pill opens for (D293): a note with the keyboard, recording at once, or the photo picker first. */
enum class QuickMode(val wire: String) {
    NOTE("note"), RECORD("record"), PICTURE("picture");

    companion object {
        /** The mode named exactly by [wire] (lower case, nothing around it), or null. */
        fun parse(wire: String?): QuickMode? = entries.firstOrNull { it.wire == wire }
    }
}
