package com.example.blindassistcompanion.stage5

import com.example.blindassistcompanion.domain.assistant.LocalizedAssistiveMessages
import com.example.blindassistcompanion.domain.performance.PipelineProfiler
import com.example.blindassistcompanion.domain.performance.PipelineStage
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.VoiceCommandIntent
import com.example.blindassistcompanion.domain.speech.VoiceCommandRouter
import com.example.blindassistcompanion.domain.vision.BoundingBoxNormalized
import com.example.blindassistcompanion.domain.vision.DetectedObject
import com.example.blindassistcompanion.domain.vision.HorizontalZone
import com.example.blindassistcompanion.domain.vision.ObstacleTemporalTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage51OptimizationTest {

    @Test
    fun pipelineProfilerComputesColdWarmMedianAndP95() {
        PipelineProfiler.reset()
        PipelineProfiler.record(PipelineStage.AI_INFER, 18000L, isCold = true)
        listOf(9200L, 10500L, 11100L, 9800L, 12400L).forEach {
            PipelineProfiler.record(PipelineStage.AI_INFER, it, isCold = false)
        }
        val stats = PipelineProfiler.statsFor(PipelineStage.AI_INFER)
        assertNotNull(stats)
        assertEquals(18000L, stats!!.coldMs)
        assertEquals(10500L, stats.warmMedianMs)
        assertEquals(12400L, stats.warmP95Ms)
        assertEquals(18000L, stats.overallP95Ms)
        PipelineProfiler.reset()
    }

    @Test
    fun obstacleTrackerTriggersImmediateCenterHazardAndApproachingEscalation() {
        val tracker = ObstacleTemporalTracker()
        val personAhead = DetectedObject(
            label = "person",
            confidence = 0.72f,
            box = BoundingBoxNormalized(0.35f, 0.25f, 0.65f, 0.75f), // area = 0.15
            zone = HorizontalZone.CENTER
        )
        // High-priority large center hazard triggers immediately on frame 1 (<500ms budget)
        val first = tracker.evaluateMotionFrame(listOf(personAhead), 1_000L)
        assertNotNull(first)
        assertEquals("person", first!!.detectedObject.label)

        // Same size within cooldown is suppressed
        val dup = tracker.evaluateMotionFrame(listOf(personAhead), 1_500L)
        assertNull(dup)

        // Significant box growth (>1.35x area) escalates immediately even inside cooldown
        val closerPerson = personAhead.copy(
            box = BoundingBoxNormalized(0.25f, 0.15f, 0.75f, 0.90f) // area = 0.375
        )
        val escalated = tracker.evaluateMotionFrame(listOf(closerPerson), 2_000L)
        assertNotNull(escalated)
        assertTrue(escalated!!.isApproaching)
    }

    @Test
    fun voiceRouterSeparatesClothingColorAndFastObjectDetectionAndWelcomeCopy() {
        val shirtColor = VoiceCommandRouter.route("What colour is this shirt?", SupportedTtsLocale.EN_IN)
        assertTrue(shirtColor is VoiceCommandIntent.DescribeSurroundings)

        val pattern = VoiceCommandRouter.route("What pattern does this kurta have?", SupportedTtsLocale.EN_IN)
        assertTrue(pattern is VoiceCommandIntent.DescribeSurroundings)

        val fastCheck = VoiceCommandRouter.route("Is anyone there in front?", SupportedTtsLocale.EN_IN)
        assertTrue(fastCheck is VoiceCommandIntent.DetectObjects)

        assertTrue(LocalizedAssistiveMessages.welcomeOnce(SupportedTtsLocale.EN_IN).contains("Welcome to NeuroEdge"))
        assertTrue(LocalizedAssistiveMessages.welcomeOnce(SupportedTtsLocale.HI_IN).contains("न्यूरोएज"))
        assertTrue(LocalizedAssistiveMessages.welcomeOnce(SupportedTtsLocale.MR_IN).contains("न्यूरोएजमध्ये"))
    }
}
