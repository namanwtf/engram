package io.github.namanwtf.engram.core.extract

/**
 * Where a word or a number starts and ends, written so that the JVM (the tests) and Android (ICU, the phone) read it the same way
 * (D410). `\b` is not used: the JDK decides it from ASCII letters and digits but counts a Devanagari vowel sign after a letter as part
 * of a word, while ICU counts every Unicode letter, mark and digit, so "हैOTP" and "OTPहै" split differently on the two. These
 * lookarounds name their characters, which both engines read alike.
 */
object WordEdge {
    /**
     * Before a word, in any script: no letter, combining mark, digit or underscore just before it. For telling words apart, never for a
     * privacy check: a mark or an underscore here would let "\u0301otp" or "_otp" slip past (use the Latin edges there).
     */
    const val BEFORE = """(?<![\p{L}\p{M}\p{N}_])"""

    /** After a word, in any script: no letter, combining mark, digit or underscore just after it. */
    const val AFTER = """(?![\p{L}\p{M}\p{N}_])"""

    /**
     * Before a Latin keyword: no ASCII letter or digit just before it. Anything else is an edge (Devanagari, an accented letter, a mark,
     * "-" or "_"), so "हैOTP", "-otp", "_otp" and "otp-code" still name an OTP: the edge only stops a keyword inside a longer Latin
     * word ("hotpot"). Used where missing a word costs privacy (the sensitivity rules, a call's name).
     */
    const val LATIN_BEFORE = "(?<![A-Za-z0-9])"

    /** After a Latin keyword: no ASCII letter or digit just after it ("OTPहै 482913" is an OTP). */
    const val LATIN_AFTER = "(?![A-Za-z0-9])"

    /**
     * A decimal digit in any script (ASCII, Devanagari, Bengali …), the same on both engines. `\d` is ASCII on the JVM and every
     * decimal digit on ICU, so "कोड ४८२९" was a code on the phone only. Read a run of them with `Character.digit`, not `c - '0'`.
     */
    const val DIGIT = """\p{Nd}"""

    /** Before a number: no ASCII letter and no digit of any script just before it. */
    const val NUMBER_BEFORE = """(?<![A-Za-z\p{Nd}])"""

    /** After a number: no ASCII letter and no digit of any script just after it. */
    const val NUMBER_AFTER = """(?![A-Za-z\p{Nd}])"""
}
