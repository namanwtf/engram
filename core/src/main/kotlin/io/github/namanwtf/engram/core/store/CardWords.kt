package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.extract.SecretWords

/**
 * The words of the reply-owed and follow-up cards and of their drafts ([CardEngine]). A question or a promise never shows a code or a
 * secret's value ([SecretWords.withoutSecret], D411); [sensitive]: the capture it came from is marked sensitive, so any code in it
 * counts as a secret one.
 */
internal object CardWords {
    /** "Riya asked "Is the PIN?" 2 days ago and you have not replied."; not quoted when nothing safe is left of the question. */
    fun replyReason(name: String, question: String, sensitive: Boolean, ago: String): String {
        val asked = SecretWords.withoutSecret(question, sensitive)
        return (if (asked != null) "$name asked \"${asked.take(100)}\" " else "$name asked you something ") + "$ago and you have not replied."
    }

    /** The start of a reply: "Hi Riya, sorry for the late reply. About "…": ". */
    fun replyDraft(hello: String, question: String?, sensitive: Boolean): String {
        val q = question?.let { SecretWords.withoutSecret(it, sensitive) }
        return hello + (if (q != null) "sorry for the late reply. About \"${q.take(120)}\": " else "sorry for the late reply. ")
    }

    /**
     * What was promised, as a card says it: stored without a code since D411, and one stored before is shown without it too; the
     * secret title in the language of [text] (the capture's, when known).
     */
    fun promised(what: String, sensitive: Boolean, text: CharSequence = what): String = SecretWords.shown(what, sensitive, text)

    fun followUpTitle(mine: Boolean, who: String?, what: String): String =
        if (mine) (if (who != null) "Follow up with $who" else "Follow up: $what".take(60)) else (if (who != null) "Check in with $who" else "Waiting on a promise")

    /** [due]: the day it is due, as the card says it. */
    fun followUpReason(mine: Boolean, who: String?, what: String, due: String?, overdue: Boolean): String {
        val reasonWho = if (mine) "You said you would" else (who ?: "They") + " said they would"
        return "$reasonWho $what" + (if (due != null) " ($due)" else "") + (if (overdue) " and it is not marked done." else ".")
    }

    fun followUpDraft(hello: String, mine: Boolean, what: String): String =
        if (mine) hello + "as promised: $what." else hello + "checking in on $what. Any update?"
}
