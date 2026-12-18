package com.example.blindassistcompanion.data.vision

import com.example.blindassistcompanion.domain.vision.BoundingBoxNormalized
import com.example.blindassistcompanion.domain.vision.DetectedObject
import com.example.blindassistcompanion.domain.vision.HorizontalZone
import kotlin.math.max
import kotlin.math.min

data class LetterboxTransform(
    val inputSize: Int,
    val scale: Float,
    val padX: Float,
    val padY: Float,
    val sourceWidth: Int,
    val sourceHeight: Int
) {
    companion object {
        fun compute(sourceWidth: Int, sourceHeight: Int, inputSize: Int): LetterboxTransform {
            val scale = min(
                inputSize.toFloat() / sourceWidth.coerceAtLeast(1).toFloat(),
                inputSize.toFloat() / sourceHeight.coerceAtLeast(1).toFloat()
            )
            val scaledW = sourceWidth * scale
            val scaledH = sourceHeight * scale
            return LetterboxTransform(
                inputSize = inputSize,
                scale = scale,
                padX = (inputSize - scaledW) * 0.5f,
                padY = (inputSize - scaledH) * 0.5f,
                sourceWidth = sourceWidth,
                sourceHeight = sourceHeight
            )
        }
    }

    fun restoreNormalizedBox(cx: Float, cy: Float, w: Float, h: Float, coordsNormalizedToUnit: Boolean): BoundingBoxNormalized {
        val factor = if (coordsNormalizedToUnit) inputSize.toFloat() else 1f
        val x1Input = cx * factor - (w * factor) * 0.5f
        val y1Input = cy * factor - (h * factor) * 0.5f
        val x2Input = cx * factor + (w * factor) * 0.5f
        val y2Input = cy * factor + (h * factor) * 0.5f

        val srcX1 = ((x1Input - padX) / scale).coerceIn(0f, sourceWidth.toFloat())
        val srcY1 = ((y1Input - padY) / scale).coerceIn(0f, sourceHeight.toFloat())
        val srcX2 = ((x2Input - padX) / scale).coerceIn(0f, sourceWidth.toFloat())
        val srcY2 = ((y2Input - padY) / scale).coerceIn(0f, sourceHeight.toFloat())

        return BoundingBoxNormalized(
            left = (srcX1 / sourceWidth.coerceAtLeast(1)).coerceIn(0f, 1f),
            top = (srcY1 / sourceHeight.coerceAtLeast(1)).coerceIn(0f, 1f),
            right = (srcX2 / sourceWidth.coerceAtLeast(1)).coerceIn(0f, 1f),
            bottom = (srcY2 / sourceHeight.coerceAtLeast(1)).coerceIn(0f, 1f)
        )
    }
}

object ObjectDetectionPostProcessor {

    fun zoneForCenterX(centerX: Float): HorizontalZone {
        return when {
            centerX < 0.35f -> HorizontalZone.LEFT
            centerX > 0.65f -> HorizontalZone.RIGHT
            else -> HorizontalZone.CENTER
        }
    }

    /**
     * Parses EfficientDet-Lite / SSD 4-tensor outputs:
     * locations[1, N, 4] (ymin, xmin, ymax, xmax), classes[1, N], scores[1, N], numDetections[1].
     */
    fun parseSsdDetections(
        locations: FloatArray,
        classes: FloatArray,
        scores: FloatArray,
        count: Int,
        labels: List<String>,
        confidenceThreshold: Float = 0.40f,
        maxResults: Int = 6,
        letterbox: LetterboxTransform? = null
    ): List<DetectedObject> {
        val safeCount = count.coerceIn(0, min(scores.size, min(classes.size, locations.size / 4)))
        val out = mutableListOf<DetectedObject>()
        for (i in 0 until safeCount) {
            val score = scores[i]
            if (score < confidenceThreshold) continue
            val classId = classes[i].toInt()
            val label = labels.getOrNull(classId)?.takeIf { it != "???" && it.isNotBlank() } ?: continue
            val base = i * 4
            var ymin = locations[base].coerceIn(0f, 1f)
            var xmin = locations[base + 1].coerceIn(0f, 1f)
            var ymax = locations[base + 2].coerceIn(0f, 1f)
            var xmax = locations[base + 3].coerceIn(0f, 1f)
            if (letterbox != null && letterbox.scale > 0f && letterbox.sourceWidth > 0 && letterbox.sourceHeight > 0) {
                val inputSz = letterbox.inputSize.toFloat()
                xmin = (((xmin * inputSz) - letterbox.padX) / letterbox.scale / letterbox.sourceWidth).coerceIn(0f, 1f)
                ymin = (((ymin * inputSz) - letterbox.padY) / letterbox.scale / letterbox.sourceHeight).coerceIn(0f, 1f)
                xmax = (((xmax * inputSz) - letterbox.padX) / letterbox.scale / letterbox.sourceWidth).coerceIn(0f, 1f)
                ymax = (((ymax * inputSz) - letterbox.padY) / letterbox.scale / letterbox.sourceHeight).coerceIn(0f, 1f)
            }
            if (xmax <= xmin || ymax <= ymin) continue
            val box = BoundingBoxNormalized(left = xmin, top = ymin, right = xmax, bottom = ymax)
            out.add(
                DetectedObject(
                    label = label,
                    confidence = score,
                    box = box,
                    zone = zoneForCenterX(box.centerX)
                )
            )
        }
        return applyNms(out, iouThreshold = 0.45f).take(maxResults)
    }

    /**
     * Parses YOLOv8n TFLite output tensor [1, 4+numClasses, numBoxes] (channelsFirst = true)
     * or [1, numBoxes, 4+numClasses] (channelsFirst = false), restores coordinates through letterbox, and runs NMS.
     */
    fun parseYoloDetections(
        output: FloatArray,
        numChannels: Int,
        numAnchors: Int,
        channelsFirst: Boolean,
        labels: List<String>,
        letterbox: LetterboxTransform,
        confidenceThreshold: Float = 0.40f,
        iouThreshold: Float = 0.45f,
        maxResults: Int = 6
    ): List<DetectedObject> {
        val numClasses = (numChannels - 4).coerceAtMost(labels.size)
        if (numClasses <= 0) return emptyList()

        // Peek max box coordinate to auto-detect whether exported tensor outputs [0..1] or [0..inputSize]
        var maxCoord = 0f
        for (a in 0 until min(numAnchors, 200)) {
            val wVal = if (channelsFirst) output[2 * numAnchors + a] else output[a * numChannels + 2]
            if (wVal > maxCoord) maxCoord = wVal
        }
        val normalizedCoords = maxCoord <= 2.0f

        val candidates = mutableListOf<DetectedObject>()
        for (a in 0 until numAnchors) {
            var bestScore = 0f
            var bestClass = -1
            for (c in 0 until numClasses) {
                val score = if (channelsFirst) {
                    output[(4 + c) * numAnchors + a]
                } else {
                    output[a * numChannels + 4 + c]
                }
                if (score > bestScore) {
                    bestScore = score
                    bestClass = c
                }
            }
            if (bestScore < confidenceThreshold || bestClass < 0) continue
            val label = labels.getOrNull(bestClass)?.takeIf { it != "???" && it.isNotBlank() } ?: continue

            val cx = if (channelsFirst) output[0 * numAnchors + a] else output[a * numChannels + 0]
            val cy = if (channelsFirst) output[1 * numAnchors + a] else output[a * numChannels + 1]
            val bw = if (channelsFirst) output[2 * numAnchors + a] else output[a * numChannels + 2]
            val bh = if (channelsFirst) output[3 * numAnchors + a] else output[a * numChannels + 3]

            val box = letterbox.restoreNormalizedBox(cx, cy, bw, bh, normalizedCoords)
            if (box.right <= box.left || box.bottom <= box.top) continue
            candidates.add(
                DetectedObject(
                    label = label,
                    confidence = bestScore,
                    box = box,
                    zone = zoneForCenterX(box.centerX)
                )
            )
        }
        return applyNms(candidates, iouThreshold = iouThreshold).take(maxResults)
    }

    fun applyNms(detections: List<DetectedObject>, iouThreshold: Float = 0.45f): List<DetectedObject> {
        val sorted = detections.sortedByDescending { it.confidence }
        val kept = mutableListOf<DetectedObject>()
        for (cand in sorted) {
            val suppressed = kept.any { existing ->
                existing.label == cand.label && intersectionOverUnion(existing.box, cand.box) >= iouThreshold
            }
            if (!suppressed) kept.add(cand)
        }
        return kept
    }

    fun intersectionOverUnion(a: BoundingBoxNormalized, b: BoundingBoxNormalized): Float {
        val x1 = max(a.left, b.left)
        val y1 = max(a.top, b.top)
        val x2 = min(a.right, b.right)
        val y2 = min(a.bottom, b.bottom)
        val interW = (x2 - x1).coerceAtLeast(0f)
        val interH = (y2 - y1).coerceAtLeast(0f)
        val interArea = interW * interH
        val areaA = (a.right - a.left).coerceAtLeast(0f) * (a.bottom - a.top).coerceAtLeast(0f)
        val areaB = (b.right - b.left).coerceAtLeast(0f) * (b.bottom - b.top).coerceAtLeast(0f)
        val unionArea = (areaA + areaB - interArea).coerceAtLeast(1e-6f)
        return interArea / unionArea
    }
}
