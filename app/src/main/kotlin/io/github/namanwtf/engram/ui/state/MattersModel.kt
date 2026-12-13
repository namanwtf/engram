package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.matters.Effect
import io.github.namanwtf.engram.core.matters.FeatureType
import io.github.namanwtf.engram.core.matters.Goal
import io.github.namanwtf.engram.core.matters.ImportantPerson
import io.github.namanwtf.engram.core.matters.Label
import io.github.namanwtf.engram.core.matters.LabelTarget
import io.github.namanwtf.engram.core.matters.Shown
import io.github.namanwtf.engram.core.model.Entity
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.store.MemoryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** An app Engram kept something from, with the name the phone shows and its label (none: personal). */
data class AppLabelRow(val pkg: String, val name: String, val label: Label?)

/** A person on the work-or-personal list: an important person, or one already labelled. */
data class PersonLabelRow(val name: String, val entityId: String?, val label: Label?)

/** One learned effect with the words the screen shows for what it is about (an app's name, a person, a goal, a kind). */
data class EffectRow(val effect: Effect, val subject: String)

data class MattersState(
    val loaded: Boolean = false,
    val failed: Boolean = false,
    val people: List<ImportantPerson> = emptyList(),
    val goals: List<Goal> = emptyList(),
    val apps: List<AppLabelRow> = emptyList(),
    val labelledPeople: List<PersonLabelRow> = emptyList(),
    val effects: List<EffectRow> = emptyList(),
    /** The people Engram knows, most mentioned first: what the picker offers. */
    val known: List<Entity> = emptyList(),
)

/**
 * "What matters to me" (D170 to D174): important people, goals, work and personal labels, and what the taps on For you taught, each
 * with Undo. Everything lives in the encrypted memory (the `matters` and `feedback` tables).
 */
class MattersModel(private val c: AppController, private val scope: CoroutineScope) {

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<MattersState> = c.version.mapLatest { load() }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), MattersState())

    private suspend fun load(): MattersState {
        val r = c.attempt {
            val people = matters.importantPeople()
            val labels = matters.labels()
            val appLabels = labels.filter { it.target == LabelTarget.APP }.associate { it.key to it.label }
            // the apps something came from, and any labelled app that has nothing kept any more
            val pkgs = (matters.knownApps().map { it.first } + appLabels.keys).distinct()
            val personLabels = labels.filter { it.target == LabelTarget.PERSON }
            val labelled = buildList {
                for (p in people) {
                    val l = personLabels.firstOrNull { (p.entityId != null && it.entityId == p.entityId) || it.key in p.names }
                    add(PersonLabelRow(p.name, p.entityId, l?.label))
                }
                for (l in personLabels) if (none { (l.entityId != null && it.entityId == l.entityId) || it.name == l.name }) add(PersonLabelRow(l.name, l.entityId, l.label))
            }
            Triple(
                MattersState(
                    loaded = true, people = people, goals = matters.goals(), labelledPeople = labelled,
                    known = graph.entities(EntityType.PERSON, KNOWN_PEOPLE),
                ),
                pkgs.map { it to appLabels[it] },
                matters.effects(),
            )
        }
        return when (r) {
            is Outcome.Ok -> {
                val (s, apps, effects) = r.value
                s.copy(
                    apps = apps.map { (pkg, label) -> AppLabelRow(pkg, appName(pkg), label) },
                    effects = effects.map { EffectRow(it, subjectOf(it)) },
                )
            }
            is Outcome.Failed -> MattersState(failed = true)
            Outcome.Locked -> MattersState()
        }
    }

    private fun subjectOf(e: Effect): String {
        val res = c.app.resources
        return when (e.feature.type) {
            FeatureType.PERSON -> res.getString(R.string.matters_subject_from, e.name)
            FeatureType.APP -> res.getString(R.string.matters_subject_from, appName(e.feature.value))
            FeatureType.GOAL -> res.getString(R.string.matters_subject_goal, e.name)
            FeatureType.KIND -> res.getString(R.string.matters_subject_kind, res.getString(kindRes(e.feature.value)))
        }
    }

    /** The name the phone shows for [pkg]; the package name itself when Android does not tell. */
    private fun appName(pkg: String): String = runCatching {
        val pm = c.app.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().ifBlank { pkg }
    }.getOrDefault(pkg)

    fun retry() { c.changed() }

    private fun change(block: MemoryStore.() -> Unit) {
        scope.launch { c.changeAndSay(null, R.string.msg_action_failed, block) }
    }

    fun addPerson(name: String, entityId: String?) = change { matters.addPerson(name, entityId) }

    fun removePerson(id: String) = change { matters.removePerson(id) }

    fun addGoal(text: String, endsAt: Long?) = change { matters.addGoal(text, endsAt) }

    fun updateGoal(id: String, text: String, endsAt: Long?) = change { matters.updateGoal(id, text, endsAt) }

    fun removeGoal(id: String) = change { matters.removeGoal(id) }

    fun setAppLabel(pkg: String, label: Label) = change { matters.setAppLabel(pkg, label) }

    fun setPersonLabel(name: String, entityId: String?, label: Label) = change { matters.setPersonLabel(name, entityId, label) }

    /** Undo of one learned effect: no tap teaches it any more. */
    fun undo(e: EffectRow) = change { matters.undo(e.effect.feature) }

    companion object {
        const val KNOWN_PEOPLE = 300
    }
}

/** What a thing on For you was shown as ([Shown]), in words. */
fun kindRes(shown: String): Int = when (shown) {
    Shown.REPLY_OWED -> R.string.matters_kind_reply_owed
    Shown.FOLLOW_UP -> R.string.matters_kind_follow_up
    Shown.TRAVEL -> R.string.matters_kind_travel
    Shown.DATE -> R.string.matters_kind_date
    Shown.PROMISE -> R.string.matters_kind_promise
    else -> R.string.matters_kind_item
}
