package io.github.namanwtf.engram.ui.lock

/**
 * The one gate "Ask to unlock Engram" governs (D436): opening Engram. Off (the default) the lock screen opens the memory without a
 * prompt; on, it asks for the fingerprint or the screen lock as before. Nothing else depends on it: the memory is encrypted on the
 * phone either way, its key stays in the Keystore, Engram still locks (the keys leave memory) after it is left or the screen turns off,
 * and the backup words, an export and a restore still ask for a fresh check (`checkOwner`).
 */
enum class LockStart {
    /** Open the memory now, without a prompt. */
    OPEN,
    /** Show the system prompt by itself. */
    PROMPT,
    /** Show the lock screen and wait for a tap. */
    WAIT,
}

/** What the lock screen does when it appears: [firstTime] is the first time since the memory locked (a refusal is not asked again). */
fun lockStart(askToUnlock: Boolean, firstTime: Boolean, availability: AuthAvailability): LockStart = when {
    !firstTime -> LockStart.WAIT
    !askToUnlock -> LockStart.OPEN
    availability == AuthAvailability.READY -> LockStart.PROMPT
    else -> LockStart.WAIT // no screen lock at all (D20): the grey "Continue without a lock check"
}

/**
 * The switch itself. Turning it on needs nothing. Turning it off takes the gate away, so the person is checked first like the
 * backup words are ([check] runs `checkOwner`, and calls its argument only once the check passed).
 */
fun changeAskToUnlock(want: Boolean, check: (proceed: () -> Unit) -> Unit, set: (Boolean) -> Unit) {
    if (want) set(true) else check { set(false) }
}
