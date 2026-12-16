package com.example.blindassistcompanion.domain

import com.example.blindassistcompanion.data.ai.GeminiGenerativeAiRepositoryImpl
import com.example.blindassistcompanion.data.camera.Esp32CameraSourcePlaceholder
import com.example.blindassistcompanion.data.camera.SampleFramePayload
import com.example.blindassistcompanion.data.camera.SampleImageCameraSource
import com.example.blindassistcompanion.data.repository.CameraRepositoryImpl
import com.example.blindassistcompanion.domain.model.CameraSourceType
import com.example.blindassistcompanion.domain.repository.GenerativeAiRepository
import com.example.blindassistcompanion.domain.repository.TtsRepository
import com.example.blindassistcompanion.domain.scene.DescribeSurroundingsUseCase
import com.example.blindassistcompanion.domain.scene.SceneDescriptionState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DescribeSurroundingsAndAiTest {

    private class RecordingTtsRepository : TtsRepository {
        val spoken = mutableListOf<String>()
        override fun speak(text: String) { spoken.add(text) }
        override fun stop() {}
        override fun shutdown() {}
    }

    @Test
    fun describeSurroundings_whenCameraDisconnected_emitsErrorAndAnnouncesDisconnect() = runTest {
        val cameraRepo = CameraRepositoryImpl(
            Esp32CameraSourcePlaceholder(),
            SampleImageCameraSource({ SampleFramePayload(byteArrayOf(1, 2), 10, 10) }),
            backgroundScope
        )
        var aiCalled = false
        val fakeAi = object : GenerativeAiRepository {
            override val isConfigured: Boolean = true
            override suspend fun generateSceneDescription(imageBytes: ByteArray): Result<String> {
                aiCalled = true
                return Result.success("should not run")
            }
            override suspend fun askAssistant(imageBytes: ByteArray, textPrompt: String): Result<String> = Result.success("")
            override suspend fun askAssistantWithAudio(imageBytes: ByteArray, audioBytes: ByteArray, textPrompt: String): Result<String> = Result.success("")
        }
        val tts = RecordingTtsRepository()
        val useCase = DescribeSurroundingsUseCase(cameraRepo, fakeAi, tts)

        val states = useCase().toList()
        assertFalse(aiCalled)
        assertTrue(states.first() is SceneDescriptionState.FetchingImage)
        assertTrue(states.last() is SceneDescriptionState.Error)
        assertTrue(tts.spoken.any { it.contains("Camera is disconnected", ignoreCase = true) })
    }

    @Test
    fun describeSurroundings_withSampleImageAndConfiguredAi_speaksAndSucceeds() = runTest {
        val cameraRepo = CameraRepositoryImpl(
            Esp32CameraSourcePlaceholder(),
            SampleImageCameraSource({ SampleFramePayload(byteArrayOf(1, 2, 3), 320, 240) }),
            backgroundScope
        )
        cameraRepo.selectSource(CameraSourceType.SAMPLE_IMAGE)
        cameraRepo.connect()

        val fakeAi = object : GenerativeAiRepository {
            override val isConfigured: Boolean = true
            override suspend fun generateSceneDescription(imageBytes: ByteArray): Result<String> =
                Result.success("Clear path ahead.")
            override suspend fun askAssistant(imageBytes: ByteArray, textPrompt: String): Result<String> = Result.success("")
            override suspend fun askAssistantWithAudio(imageBytes: ByteArray, audioBytes: ByteArray, textPrompt: String): Result<String> = Result.success("")
        }
        val tts = RecordingTtsRepository()
        val useCase = DescribeSurroundingsUseCase(cameraRepo, fakeAi, tts)

        val states = useCase().toList()
        assertEquals(SceneDescriptionState.Success("Clear path ahead."), states.last())
        assertTrue(tts.spoken.contains("Clear path ahead."))
    }

    @Test
    fun geminiRepository_withoutApiKey_isUnconfiguredAndDoesNotCrash() = runTest {
        val repo = GeminiGenerativeAiRepositoryImpl("")
        assertFalse(repo.isConfigured)
        assertTrue(repo.generateSceneDescription(byteArrayOf(1, 2, 3)).isFailure)
        assertTrue(repo.askAssistant(byteArrayOf(1, 2, 3), "hello").isFailure)
    }
}
