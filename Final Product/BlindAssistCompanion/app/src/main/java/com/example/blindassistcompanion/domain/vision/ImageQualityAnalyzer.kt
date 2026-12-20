package com.example.blindassistcompanion.domain.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.blindassistcompanion.domain.model.ImageLightingClass
import com.example.blindassistcompanion.domain.model.ImageQualityAssessment
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Pure image usability & low-light evaluator measuring actual brightness, contrast,
 * highlight clipping, dark fraction, and gradient sharpness.
 */
object ImageQualityAnalyzer {

    fun analyzeJpegOrBitmapBytes(imageBytes: ByteArray): ImageQualityAssessment? {
        if (imageBytes.isEmpty()) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = 4
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, opts) ?: return null
        return try {
            val w = bmp.width
            val h = bmp.height
            if (w <= 1 || h <= 1) return null
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            val luma = FloatArray(pixels.size)
            for (i in pixels.indices) {
                val p = pixels[i]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                luma[i] = 0.299f * r + 0.587f * g + 0.114f * b
            }
            evaluateLuminanceGrid(luma, w, h)
        } finally {
            bmp.recycle()
        }
    }

    /**
     * Pure JVM-testable pixel-luminance usability classifier.
     */
    fun evaluateLuminanceGrid(
        luminance: FloatArray,
        width: Int,
        height: Int
    ): ImageQualityAssessment {
        if (luminance.isEmpty() || width <= 0 || height <= 0) {
            return ImageQualityAssessment(
                lightingClass = ImageLightingClass.SEVERELY_LIMITED,
                meanLuminance = 0f,
                contrastStdDev = 0f,
                clippedHighlightFraction = 0f,
                darkFraction = 1f,
                sharpnessScore = 0f,
                isUsableForVision = false
            )
        }

        var sum = 0.0
        var darkCount = 0
        var clipCount = 0
        for (v in luminance) {
            sum += v
            if (v <= 20f) darkCount++
            if (v >= 247f) clipCount++
        }
        val n = luminance.size.toDouble()
        val mean = (sum / n).toFloat()

        var sqDiffSum = 0.0
        for (v in luminance) {
            val d = v - mean
            sqDiffSum += d * d
        }
        val stdDev = sqrt(sqDiffSum / n).toFloat()

        var edgeSum = 0.0
        var edgeSamples = 0
        if (width >= 3 && height >= 3) {
            for (y in 1 until height - 1 step 2) {
                val row = y * width
                for (x in 1 until width - 1 step 2) {
                    val idx = row + x
                    val dx = abs(luminance[idx + 1] - luminance[idx - 1])
                    val dy = abs(luminance[idx + width] - luminance[idx - width])
                    edgeSum += (dx + dy)
                    edgeSamples++
                }
            }
        }
        val sharpness = if (edgeSamples > 0) (edgeSum / edgeSamples).toFloat() else 0f
        val darkFrac = (darkCount / n).toFloat()
        val clipFrac = (clipCount / n).toFloat()

        val lightingClass = when {
            mean < 16f || (darkFrac > 0.88f && stdDev < 12f) || (clipFrac > 0.85f && stdDev < 14f) ->
                ImageLightingClass.SEVERELY_LIMITED
            mean < 52f || (darkFrac > 0.58f && stdDev < 28f) || (clipFrac > 0.45f && mean > 205f) ->
                ImageLightingClass.LOW_LIGHT
            else ->
                ImageLightingClass.ADEQUATE
        }

        return ImageQualityAssessment(
            lightingClass = lightingClass,
            meanLuminance = mean,
            contrastStdDev = stdDev,
            clippedHighlightFraction = clipFrac,
            darkFraction = darkFrac,
            sharpnessScore = sharpness,
            isUsableForVision = lightingClass != ImageLightingClass.SEVERELY_LIMITED
        )
    }

    fun localizedWarning(lightingClass: ImageLightingClass, locale: SupportedTtsLocale): String? {
        return when (lightingClass) {
            ImageLightingClass.ADEQUATE -> null
            ImageLightingClass.LOW_LIGHT -> when (locale) {
                SupportedTtsLocale.EN_IN -> "Low light detected. Visual accuracy may be reduced; move carefully."
                SupportedTtsLocale.HI_IN -> "कम रोशनी है। पहचान की सटीकता कम हो सकती है, कृपया सावधानी से चलें।"
                SupportedTtsLocale.MR_IN -> "कमी प्रकाश आहे. दृश्याची अचूकता कमी असू शकते, कृपया सावधपणे चाला."
            }
            ImageLightingClass.SEVERELY_LIMITED -> when (locale) {
                SupportedTtsLocale.EN_IN -> "Visibility is severely limited due to darkness or glare. I cannot inspect the path safely; use caution."
                SupportedTtsLocale.HI_IN -> "बहुत अंधेरा या तेज चमक होने से स्पष्ट दिखाई नहीं दे रहा है। मैं रास्ता सुरक्षित नहीं बता सकता, कृपया सावधान रहें।"
                SupportedTtsLocale.MR_IN -> "खूप अंधार किंवा तीव्र प्रकाशामुळे स्पष्ट दिसत नाही. मी मार्ग सुरक्षित असल्याचे सांगू शकत नाही, कृपया काळजी घ्या."
            }
        }
    }
}
