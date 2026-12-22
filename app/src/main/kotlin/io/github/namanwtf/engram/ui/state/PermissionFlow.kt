package io.github.namanwtf.engram.ui.state

/** How Android grants an access. */
enum class AccessKind {
    /** A runtime permission: Android shows its own dialog (photos, calendar). */
    RUNTIME,

    /** A special access that only a settings page can grant (notification access). */
    SETTINGS_PAGE,
}

/** Where a guided permission flow stands. */
enum class FlowStep {
    /** Engram says in its own words why it needs the access; nothing has been asked of Android yet. */
    EXPLAIN,

    /** Android's dialog or settings page is open. */
    REQUESTING,
    GRANTED,

    /** Refused, and Android would ask again. */
    DENIED,

    /**
     * Android blocks this access for an app that did not come from a store until "Allow restricted settings" is chosen in App info:
     * notification access (a settings page) and, on Android 13 and newer, the call log (a runtime permission refused without a dialog).
     */
    NEEDS_RESTRICTED_SETTINGS,

    /** Refused, and Android will not ask again: only the app's settings page can allow it. */
    PERMANENTLY_DENIED,
}

/** What the screen has to do for the flow next. */
enum class FlowAction { NONE, REQUEST_RUNTIME, OPEN_ACCESS_SETTINGS, OPEN_APP_DETAILS }

/**
 * One guided request for one access, as a small state machine with no Android types: explain why, ask Android (its dialog, or its
 * settings page), and then, depending on the answer, done, refused, blocked by restricted settings, or refused for good. A settings
 * page gives no answer, so the flow waits until the app comes back to the front (it must have gone away first) and checks then.
 */
class PermissionFlow(val kind: AccessKind, private val refusalAsMessage: Boolean = false) {
    var step: FlowStep? = null
        private set

    /** A settings page was opened and the app has not yet come back from it. */
    private var awaiting = false
    private var left = false

    val active: Boolean get() = step != null && step != FlowStep.GRANTED

    /**
     * A refusal that Android would ask again about ([FlowStep.DENIED]) is a card with "Try again" (D434), unless this flow was made to
     * say it in a message ([refusalAsMessage]: the first run's photo request, left as it was until the first run is redone).
     */
    val refusalCard: Boolean get() = step == FlowStep.DENIED && !refusalAsMessage

    companion object {
        /**
         * The first run's photo request (D417): its refusal stays a message, not the "Try again" card (D434). The first run waits for
         * the owner; this keeps it as it was until then, and PermissionFlowTest guards it.
         */
        fun firstRunPhotos() = PermissionFlow(AccessKind.RUNTIME, refusalAsMessage = true)
    }

    /** The person switched the source on. Already allowed: done at once; otherwise the explanation comes first. */
    fun start(granted: Boolean): FlowStep {
        reset()
        return (if (granted) FlowStep.GRANTED else FlowStep.EXPLAIN).also { step = it }
    }

    /** Starts at the restricted-settings help (the access is known to be blocked by it), for a "fix" button. */
    fun startBlocked(): FlowStep {
        reset()
        return FlowStep.NEEDS_RESTRICTED_SETTINGS.also { step = it }
    }

    /**
     * The person read the explanation and continued. For a runtime permission that was asked before and that Android will not ask again
     * ([askedBefore] and not [canAskAgain]), its request would return at once without a dialog: go straight to the settings advice.
     */
    fun accept(askedBefore: Boolean = false, canAskAgain: Boolean = true, restrictedPossible: Boolean = false): FlowAction {
        if (step != FlowStep.EXPLAIN) return FlowAction.NONE
        return when (kind) {
            AccessKind.RUNTIME ->
                if (askedBefore && !canAskAgain) { step = if (restrictedPossible) FlowStep.NEEDS_RESTRICTED_SETTINGS else FlowStep.PERMANENTLY_DENIED; FlowAction.NONE }
                else { step = FlowStep.REQUESTING; FlowAction.REQUEST_RUNTIME }
            AccessKind.SETTINGS_PAGE -> { step = FlowStep.REQUESTING; awaitReturn(); FlowAction.OPEN_ACCESS_SETTINGS }
        }
    }

    /**
     * Android's runtime dialog answered. Refused with no way to ask again, on a phone where restricted settings can block this app: the
     * help for those (Android refuses a restricted permission at once, without a dialog, so this looks the same as "never ask again").
     */
    fun onRuntimeResult(granted: Boolean, canAskAgain: Boolean, restrictedPossible: Boolean = false): FlowStep? {
        if (kind != AccessKind.RUNTIME || step != FlowStep.REQUESTING) return step
        step = when {
            granted -> FlowStep.GRANTED
            canAskAgain -> FlowStep.DENIED
            restrictedPossible -> FlowStep.NEEDS_RESTRICTED_SETTINGS
            else -> FlowStep.PERMANENTLY_DENIED
        }
        return step
    }

    /** The app went to the background (a settings page covered it). */
    fun onLeft() { if (awaiting) left = true }

    /**
     * The app is in front again. Counts only after a settings page was opened from the flow and the app really went away; then it checks
     * the access. Not granted after the access page, on a phone where restricted settings can block this app: the help for that.
     */
    fun onResumed(granted: Boolean, restrictedPossible: Boolean): FlowStep? {
        if (!awaiting || !left) return step
        awaiting = false; left = false
        if (granted) { step = FlowStep.GRANTED; return step }
        step = when (step) {
            FlowStep.REQUESTING -> if (kind == AccessKind.SETTINGS_PAGE && restrictedPossible) FlowStep.NEEDS_RESTRICTED_SETTINGS else FlowStep.DENIED
            else -> step // still blocked: the help stays up, with its buttons
        }
        return step
    }

    /** "Open App info" from the restricted-settings help or the refused-for-good advice. */
    fun openAppDetails(): FlowAction {
        if (step != FlowStep.NEEDS_RESTRICTED_SETTINGS && step != FlowStep.PERMANENTLY_DENIED) return FlowAction.NONE
        awaitReturn()
        return FlowAction.OPEN_APP_DETAILS
    }

    /** "Try again": the access page (after restricted settings were allowed) or Android's dialog once more. */
    fun retry(): FlowAction {
        if (step != FlowStep.NEEDS_RESTRICTED_SETTINGS && step != FlowStep.DENIED) return FlowAction.NONE
        step = FlowStep.REQUESTING
        return when (kind) {
            AccessKind.RUNTIME -> FlowAction.REQUEST_RUNTIME
            AccessKind.SETTINGS_PAGE -> { awaitReturn(); FlowAction.OPEN_ACCESS_SETTINGS }
        }
    }

    /** The person backed out, or the flow is finished. */
    fun cancel() = reset()

    private fun awaitReturn() { awaiting = true; left = false }

    private fun reset() { step = null; awaiting = false; left = false }
}
