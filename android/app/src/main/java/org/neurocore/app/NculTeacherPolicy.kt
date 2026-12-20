package org.neurocore.app

import android.content.Context
import org.json.JSONObject
import kotlin.math.exp
import kotlin.math.tanh

/**
 * Runs the small NCUL policy network shipped in the curriculum package.
 * It selects a teaching strategy only; Qwen remains responsible for language and subject explanations.
 */
object NculTeacherPolicy {
    data class Signals(
        val mastery: Float,
        val recentAccuracy: Float,
        val delayedAccuracy: Float,
        val confidence: Float,
        val errorRate: Float,
        val novelty: Float,
        val complexity: Float,
        val profileDepth: Float
    ) {
        fun normalized() = floatArrayOf(
            mastery, recentAccuracy, delayedAccuracy, confidence,
            errorRate, novelty, complexity, profileDepth
        ).map { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }.toFloatArray()
    }

    fun choose(context: Context, signals: Signals): String? = runCatching {
        val model = NculPackageManager.installedTeacherModel(context) ?: return null
        require(model.optString("model_type") == "feed_forward_mlp")
        require(model.optBoolean("created_from_scratch") && !model.optBoolean("pretrained_weights"))
        require(model.optString("purpose") == "select_next_pedagogical_action_only")
        val architecture = model.getJSONObject("architecture")
        val inputSize = architecture.getInt("input")
        val hiddenSize = architecture.getInt("hidden")
        val outputSize = architecture.getInt("output")
        require(inputSize == 8 && hiddenSize == 16 && outputSize == 6)

        val weights = model.getJSONObject("weights")
        val w1 = matrix(weights.getJSONArray("w1"), inputSize, hiddenSize)
        val b1 = vector(weights.getJSONArray("b1"), hiddenSize)
        val w2 = matrix(weights.getJSONArray("w2"), hiddenSize, outputSize)
        val b2 = vector(weights.getJSONArray("b2"), outputSize)
        val input = signals.normalized()
        val hidden = DoubleArray(hiddenSize) { h ->
            var sum = b1[h]
            for (i in 0 until inputSize) sum += input[i].toDouble() * w1[i][h]
            tanh(sum)
        }
        val logits = DoubleArray(outputSize) { o ->
            var sum = b2[o]
            for (h in 0 until hiddenSize) sum += hidden[h] * w2[h][o]
            sum
        }
        require(logits.all(Double::isFinite))
        val peak = logits.maxOrNull() ?: return null
        val probabilities = logits.map { exp(it - peak) }
        val denominator = probabilities.sum()
        require(denominator.isFinite() && denominator > 0.0)
        val selected = probabilities.indices.maxByOrNull { probabilities[it] / denominator } ?: return null
        val outputs = model.getJSONArray("outputs")
        outputs.optString(selected).takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun matrix(array: org.json.JSONArray, rows: Int, columns: Int): Array<DoubleArray> {
        require(array.length() == rows)
        return Array(rows) { row ->
            val values = array.getJSONArray(row)
            require(values.length() == columns)
            DoubleArray(columns) { column -> values.getDouble(column).also { require(it.isFinite()) } }
        }
    }

    private fun vector(array: org.json.JSONArray, size: Int): DoubleArray {
        require(array.length() == size)
        return DoubleArray(size) { index -> array.getDouble(index).also { require(it.isFinite()) } }
    }
}
