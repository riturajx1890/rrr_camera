package com.rrrcamera.app.camera

import kotlin.math.abs
import kotlin.math.exp

/**
 * Where the skin is in a photo (plan PLAN_SKIN_AND_ZOOM S2), at the
 * segmentation model's resolution. [skin] is face + body skin, [faceSkin]
 * face skin alone and [hair] hair — each 0..1 per pixel, row-major. S3 uses
 * them to treat skin differently from everything else, and must never touch
 * [hair] (or lips, eyes, beard — which the model labels as "others").
 */
class SkinMask(val width: Int, val height: Int, val skin: FloatArray, val faceSkin: FloatArray, val hair: FloatArray) {

    /** Share of pixels that are mostly skin. */
    fun skinCoverage(): Float = skin.count { it >= 0.5f }.toFloat() / skin.size

    fun hairCoverage(): Float = hair.count { it >= 0.5f }.toFloat() / hair.size

    companion object {
        // MediaPipe selfie multiclass labels, in the order of its labels.txt.
        const val CLASSES = 6
        const val BACKGROUND = 0
        const val HAIR = 1
        const val BODY_SKIN = 2
        const val FACE_SKIN = 3
        const val CLOTHES = 4
        const val OTHERS = 5

        /**
         * From the model's output, [width]×[height]×[CLASSES] floats. The
         * model card doesn't say whether these are probabilities or raw
         * scores, so any pixel that isn't already a probability set (each in
         * 0..1, summing to ~1) gets a softmax first.
         */
        fun fromModelOutput(output: FloatArray, width: Int, height: Int): SkinMask {
            require(output.size == width * height * CLASSES) { "expected ${width * height * CLASSES} values, got ${output.size}" }
            val n = width * height
            val skin = FloatArray(n)
            val face = FloatArray(n)
            val hair = FloatArray(n)
            val p = FloatArray(CLASSES)
            for (i in 0 until n) {
                var sum = 0f
                var inRange = true
                for (c in 0 until CLASSES) {
                    val v = output[i * CLASSES + c]
                    p[c] = v
                    sum += v
                    if (v < 0f || v > 1f) inRange = false
                }
                if (!inRange || abs(sum - 1f) > 0.05f) softmax(p)
                face[i] = p[FACE_SKIN]
                skin[i] = (p[FACE_SKIN] + p[BODY_SKIN]).coerceAtMost(1f)
                hair[i] = p[HAIR]
            }
            return SkinMask(width, height, skin, face, hair)
        }

        private fun softmax(values: FloatArray) {
            val max = values.max()
            var sum = 0f
            for (c in values.indices) {
                values[c] = exp(values[c] - max)
                sum += values[c]
            }
            for (c in values.indices) values[c] /= sum
        }
    }
}
