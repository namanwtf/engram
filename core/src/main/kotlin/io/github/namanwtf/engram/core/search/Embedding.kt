package io.github.namanwtf.engram.core.search

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Turns text into a unit-length vector. The model id is stored with every vector so a better model can replace the built-in one. */
interface Embedder {
    val modelId: String
    val dim: Int
    fun embed(text: String): FloatArray
}

/**
 * The built-in embedder: feature hashing of words and character 3-grams (with word boundaries) into 256 signed buckets.
 * No model file, deterministic, works offline in any language, and tolerates the spelling variation of Hinglish
 * ("tomorrow", "tmrw", "kal"/"kl") better than exact word search. It matches on shape, not meaning: the optional sentence model
 * (docs/models.md) adds meaning when it is imported.
 */
class HashingEmbedder(override val dim: Int = 256) : Embedder {
    override val modelId: String = "hash-ngram-v1-$dim"

    override fun embed(text: String): FloatArray {
        val v = FloatArray(dim)
        val words = Text.tokens(text)
        for (w in words) {
            add(v, "w:$w", 1.0f)
            val padded = "^$w$"
            if (padded.length >= 3) for (i in 0..padded.length - 3) add(v, "g:" + padded.substring(i, i + 3), 0.5f)
        }
        // adjacent word pairs give a little word-order signal
        for (i in 0 until words.size - 1) add(v, "b:${words[i]} ${words[i + 1]}", 0.7f)
        return normalize(v)
    }

    private fun add(v: FloatArray, feature: String, weight: Float) {
        val h = fnv1a(feature)
        val idx = (h ushr 1).toInt().mod(dim)
        v[idx] += if (h and 1L == 0L) weight else -weight
    }

    private fun fnv1a(s: String): Long {
        var h = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
        for (b in s.toByteArray(Charsets.UTF_8)) { h = h xor (b.toLong() and 0xff); h *= 0x100000001b3L }
        return h
    }

    companion object {
        fun normalize(v: FloatArray): FloatArray {
            var s = 0.0
            for (x in v) s += x * x
            if (s > 0) { val inv = (1.0 / sqrt(s)).toFloat(); for (i in v.indices) v[i] *= inv }
            return v
        }
    }
}

object VectorCodec {
    fun encode(v: FloatArray): ByteArray {
        val b = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (x in v) b.putFloat(x)
        return b.array()
    }

    fun decode(bytes: ByteArray): FloatArray {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(bytes.size / 4) { b.getFloat() }
    }
}

/** Brute-force cosine search over vectors held in memory. Cleared on lock; forgetting an item removes its vector at once. */
class VectorIndex {
    private val ids = ArrayList<String>()
    private val vecs = ArrayList<FloatArray>()
    private val position = HashMap<String, Int>()

    @Synchronized fun put(id: String, v: FloatArray) {
        val at = position[id]
        if (at != null) { vecs[at] = v; return }
        position[id] = ids.size; ids.add(id); vecs.add(v)
    }

    @Synchronized fun remove(id: String) {
        val at = position.remove(id) ?: return
        val last = ids.size - 1
        if (at != last) { ids[at] = ids[last]; vecs[at] = vecs[last]; position[ids[at]] = at }
        ids.removeAt(last); vecs.removeAt(last)
    }

    @Synchronized fun contains(id: String) = position.containsKey(id)

    /** The vector of [id], or null (a copy, so the caller cannot change the index). */
    @Synchronized fun get(id: String): FloatArray? = position[id]?.let { vecs[it].copyOf() }
    val size: Int @Synchronized get() = ids.size

    /** The [k] nearest ids by cosine similarity (vectors are unit length, so a dot product), best first, with their scores. */
    @Synchronized fun topK(query: FloatArray, k: Int, minScore: Float = 0.05f): List<Pair<String, Float>> {
        val scored = ArrayList<Pair<String, Float>>()
        for (i in ids.indices) {
            val v = vecs[i]
            if (v.size != query.size) continue
            var dot = 0f
            for (j in v.indices) dot += v[j] * query[j]
            if (dot >= minScore) scored.add(ids[i] to dot)
        }
        scored.sortByDescending { it.second }
        return if (scored.size > k) scored.subList(0, k).toList() else scored
    }

    /** Overwrites every vector and drops all references (called on lock and after a forget-all). */
    @Synchronized fun clear() {
        for (v in vecs) v.fill(0f)
        ids.clear(); vecs.clear(); position.clear()
    }
}
