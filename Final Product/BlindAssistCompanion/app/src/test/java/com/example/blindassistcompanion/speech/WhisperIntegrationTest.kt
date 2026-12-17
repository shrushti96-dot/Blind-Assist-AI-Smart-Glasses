package com.example.blindassistcompanion.speech

import com.example.blindassistcompanion.data.audio.WavHeaderUtil
import com.example.blindassistcompanion.data.speech.AndroidWhisperModelManager
import com.example.blindassistcompanion.data.speech.DefaultSpeechRecognitionManager
import com.example.blindassistcompanion.data.speech.MemorySampler
import com.example.blindassistcompanion.data.speech.NativeTranscribeOutcome
import com.example.blindassistcompanion.data.speech.NativeTranscribeStatus
import com.example.blindassistcompanion.data.speech.ProcessMemorySnapshot
import com.example.blindassistcompanion.data.speech.WavPcmReader
import com.example.blindassistcompanion.data.speech.WhisperCppSpeechRecognitionEngine
import com.example.blindassistcompanion.data.speech.WhisperNativeApi
import com.example.blindassistcompanion.data.speech.WhisperNativeBridge
import com.example.blindassistcompanion.domain.repository.WhisperModelManager
import com.example.blindassistcompanion.domain.speech.ActiveMicOwner
import com.example.blindassistcompanion.domain.speech.SpeechEngineRouter
import com.example.blindassistcompanion.domain.speech.SpeechEngineSelection
import com.example.blindassistcompanion.domain.speech.SpeechEngineStatus
import com.example.blindassistcompanion.domain.speech.SpeechEngineType
import com.example.blindassistcompanion.domain.speech.WhisperModelLifecycleState
import com.example.blindassistcompanion.domain.speech.WhisperModelState
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import com.example.blindassistcompanion.domain.speech.WhisperSpeechLanguage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class WhisperIntegrationTest {

    @Test
    fun whisperModelCatalog_excludesEnglishOnlyTinyEn_andIncludesVerifiedChecksums() {
        val variants = WhisperModelVariant.entries
        assertTrue(variants.none { it.fileName.contains(".en") || it.id.contains(".en") })
        assertTrue(variants.any { it == WhisperModelVariant.TINY_Q5_1 })
        assertTrue(variants.any { it == WhisperModelVariant.BASE_Q5_1 })
        variants.forEach { variant ->
            assertEquals(64, variant.sha256.length)
            assertTrue(variant.expectedBytes > 30_000_000L)
        }
    }

    @Test
    fun androidWhisperModelManager_validatesMissingSizeAndChecksumMismatch() {
        val tempDir = Files.createTempDirectory("whisper_mgr_test").toFile()
        try {
            val manager = AndroidWhisperModelManager(tempDir)
            assertEquals(WhisperModelLifecycleState.NOT_DOWNLOADED, manager.modelState.value.lifecycleState)
            assertTrue(manager.verifyModelFile(WhisperModelVariant.TINY_Q5_1).isFailure)

            // Wrong byte count -> rejected
            val badSizeFile = File(tempDir, WhisperModelVariant.TINY_Q5_1.fileName)
            badSizeFile.writeBytes(byteArrayOf(1, 2, 3, 4))
            val sizeCheck = manager.verifyModelFile(WhisperModelVariant.TINY_Q5_1)
            assertTrue(sizeCheck.isFailure)
            assertTrue(sizeCheck.exceptionOrNull()?.message?.contains("size mismatch") == true)

            // Exact expected byte count with wrong SHA-256 -> rejected
            RandomAccessFile(badSizeFile, "rw").use { raf ->
                raf.setLength(WhisperModelVariant.TINY_Q5_1.expectedBytes)
            }
            val shaCheck = manager.verifyModelFile(WhisperModelVariant.TINY_Q5_1)
            assertTrue(shaCheck.isFailure)
            assertTrue(shaCheck.exceptionOrNull()?.message?.contains("checksum mismatch") == true)

            assertTrue(manager.deleteModel(WhisperModelVariant.TINY_Q5_1).isSuccess)
            assertFalse(badSizeFile.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun speechEngineRouter_routesEnglishHindiMarathiWithoutSilentCloudFallback() {
        val enNativeReady = SpeechEngineRouter.resolveRoute(
            selection = SpeechEngineSelection.AUTO_ROUTED,
            localeTag = "en-IN",
            isNativeOnDeviceVerifiedForLocale = true,
            isWhisperModelReady = true
        )
        assertEquals(SpeechEngineType.ANDROID_ON_DEVICE, enNativeReady.engineType)
        assertTrue(enNativeReady.allowed)

        val enNativeMissingWhisperFallback = SpeechEngineRouter.resolveRoute(
            selection = SpeechEngineSelection.AUTO_ROUTED,
            localeTag = "en-IN",
            isNativeOnDeviceVerifiedForLocale = false,
            isWhisperModelReady = true
        )
        assertEquals(SpeechEngineType.WHISPER_OFFLINE, enNativeMissingWhisperFallback.engineType)
        assertTrue(enNativeMissingWhisperFallback.allowed)

        val hiAuto = SpeechEngineRouter.resolveRoute(
            selection = SpeechEngineSelection.AUTO_ROUTED,
            localeTag = "hi-IN",
            isNativeOnDeviceVerifiedForLocale = false,
            isWhisperModelReady = true
        )
        assertEquals(SpeechEngineType.WHISPER_OFFLINE, hiAuto.engineType)
        assertEquals(WhisperSpeechLanguage.HI, hiAuto.whisperLanguage)
        assertTrue(hiAuto.allowed)

        val mrAutoNoModel = SpeechEngineRouter.resolveRoute(
            selection = SpeechEngineSelection.AUTO_ROUTED,
            localeTag = "mr-IN",
            isNativeOnDeviceVerifiedForLocale = false,
            isWhisperModelReady = false
        )
        assertEquals(SpeechEngineType.WHISPER_OFFLINE, mrAutoNoModel.engineType)
        assertFalse(mrAutoNoModel.allowed)

        val nativeOnlyUnsupported = SpeechEngineRouter.resolveRoute(
            selection = SpeechEngineSelection.NATIVE_ANDROID_ONLY,
            localeTag = "hi-IN",
            isNativeOnDeviceVerifiedForLocale = false,
            isWhisperModelReady = true
        )
        assertEquals(SpeechEngineType.ANDROID_ON_DEVICE, nativeOnlyUnsupported.engineType)
        assertFalse(nativeOnlyUnsupported.allowed)
    }

    @Test
    fun whisperNativeBridge_decodeOutcomeHandlesUtf8DevanagariCancelBusyError() {
        val devanagari = "आगे सीढ़ियाँ हैं"
        val okBytes = byteArrayOf(NativeTranscribeStatus.OK.code) +
            devanagari.toByteArray(StandardCharsets.UTF_8)
        val ok = WhisperNativeBridge.decodeOutcome(okBytes)
        assertTrue(ok is NativeTranscribeOutcome.Success)
        assertEquals(devanagari, (ok as NativeTranscribeOutcome.Success).text)

        val cancelBytes = byteArrayOf(NativeTranscribeStatus.CANCELLED.code) +
            "cancelled".toByteArray(StandardCharsets.UTF_8)
        assertTrue(WhisperNativeBridge.decodeOutcome(cancelBytes) is NativeTranscribeOutcome.Cancelled)

        val busyBytes = byteArrayOf(NativeTranscribeStatus.BUSY.code) +
            "busy".toByteArray(StandardCharsets.UTF_8)
        assertTrue(WhisperNativeBridge.decodeOutcome(busyBytes) is NativeTranscribeOutcome.Busy)

        val errBytes = byteArrayOf(NativeTranscribeStatus.ERROR.code) +
            "decode fail".toByteArray(StandardCharsets.UTF_8)
        val err = WhisperNativeBridge.decodeOutcome(errBytes)
        assertTrue(err is NativeTranscribeOutcome.Failure)
        assertEquals("decode fail", (err as NativeTranscribeOutcome.Failure).reason)
    }

    @Test
    fun whisperEngine_modelLifecycleTranscriptionCancellation_andErrorHandling() = runTest {
        val tempFile = File.createTempFile("fake_model", ".bin")
        val fakeManager = FakeWhisperModelManager(tempFile)
        val fakeNative = FakeWhisperNativeApi()
        val engine = WhisperCppSpeechRecognitionEngine(
            modelManager = fakeManager,
            nativeApi = fakeNative,
            memorySampler = MemorySampler { ProcessMemorySnapshot(pssKb = 102_400L, rssKb = 140_000L) },
            threadCount = 4
        )

        // Before real inference succeeds, status is not prematurely operational
        assertEquals(SpeechEngineStatus.INITIALIZING, engine.status.value)

        // Attempt transcription before model loaded -> fails cleanly
        val unloadedRes = engine.transcribePcm16(ShortArray(16_000), 16_000, WhisperSpeechLanguage.EN)
        assertTrue(unloadedRes.isFailure)

        // Invalid sample rate -> fails cleanly
        val badRate = engine.transcribePcm16(ShortArray(1600), 8_000, WhisperSpeechLanguage.EN)
        assertTrue(badRate.isFailure)

        // Load verified model
        val loadRes = engine.loadSelectedModel()
        assertTrue(loadRes.isSuccess)
        assertEquals(WhisperModelLifecycleState.READY, engine.lifecycleState.value)
        assertEquals(WhisperModelVariant.TINY_Q5_1, engine.loadedVariant.value)
        assertEquals(SpeechEngineStatus.INITIALIZING, engine.status.value)

        // Cold transcription in Marathi -> succeeds and flips status to READY + cold flag
        fakeNative.nextOutcome = NativeTranscribeOutcome.Success("पुढे दरवाजा आहे")
        val coldRes = engine.transcribePcm16(ShortArray(16_000), 16_000, WhisperSpeechLanguage.MR)
        assertTrue(coldRes.isSuccess)
        val cold = coldRes.getOrThrow()
        assertEquals("पुढे दरवाजा आहे", cold.transcript)
        assertEquals("mr", cold.languageCode)
        assertTrue(cold.isColdRun)
        assertEquals(140_000L, cold.processRssKb)
        assertEquals(SpeechEngineStatus.READY, engine.status.value)

        // Warm transcription -> isColdRun is false
        fakeNative.nextOutcome = NativeTranscribeOutcome.Success("What is in front of me?")
        val warmRes = engine.transcribePcm16(ShortArray(16_000), 16_000, WhisperSpeechLanguage.EN)
        assertTrue(warmRes.isSuccess)
        assertFalse(warmRes.getOrThrow().isColdRun)

        // Cancellation path
        fakeNative.nextOutcome = NativeTranscribeOutcome.Cancelled("Aborted by user")
        val cancelRes = engine.transcribePcm16(ShortArray(16_000), 16_000, WhisperSpeechLanguage.HI)
        assertTrue(cancelRes.isFailure)
        assertTrue(cancelRes.exceptionOrNull() is InterruptedException)
        assertEquals(WhisperModelLifecycleState.READY, engine.lifecycleState.value)

        // Unload cleanly releases native context and clears stale transcripts
        engine.unloadModel()
        assertTrue(fakeNative.freedHandles.contains(fakeNative.allocatedHandle))
        assertNull(engine.loadedVariant.value)
        assertNull(engine.lastResult.value)
        tempFile.delete()
    }

    @Test
    fun speechRecognitionManager_enforcesMicrophoneOwnershipAndTtsMutualExclusion() {
        val tempFile = File.createTempFile("fake_model_mgr", ".bin")
        val fakeManager = FakeWhisperModelManager(tempFile)
        val engine = WhisperCppSpeechRecognitionEngine(fakeManager, FakeWhisperNativeApi())
        val manager = DefaultSpeechRecognitionManager(engine)

        assertEquals(ActiveMicOwner.NONE, manager.activeMicOwner.value)
        assertTrue(manager.acquireMicForPcmRecorder().isSuccess)
        assertEquals(ActiveMicOwner.LOCAL_PCM_RECORDER, manager.activeMicOwner.value)

        // Native STT cannot steal mic while PCM recorder holds it
        assertTrue(manager.acquireMicForNativeStt().isFailure)
        assertFalse(manager.canStartTts())

        manager.releasePcmRecorder()
        assertEquals(ActiveMicOwner.NONE, manager.activeMicOwner.value)
        assertTrue(manager.canStartTts())

        // While TTS is speaking, microphone recording is blocked
        manager.notifyTtsSpeaking(true)
        assertEquals(ActiveMicOwner.TTS_SPEAKING, manager.activeMicOwner.value)
        assertTrue(manager.acquireMicForPcmRecorder().isFailure)
        assertTrue(manager.acquireMicForNativeStt().isFailure)

        manager.notifyTtsSpeaking(false)
        assertTrue(manager.acquireMicForNativeStt().isSuccess)
        manager.releaseNativeStt()
        assertEquals(ActiveMicOwner.NONE, manager.activeMicOwner.value)
        tempFile.delete()
    }

    @Test
    fun wavPcmReader_readsValid16kMonoWav() {
        val wavFile = File.createTempFile("sample_diag", ".wav")
        try {
            val samples = ShortArray(320) { i -> (i * 10).toShort() }
            val pcmBytes = ByteArray(samples.size * 2)
            ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(samples)
            val header = WavHeaderUtil.buildWavHeader(pcmBytes.size.toLong(), 16_000, 1, 16)
            wavFile.writeBytes(header + pcmBytes)

            val decoded = WavPcmReader.readPcm16MonoWav(wavFile)
            assertTrue(decoded.isSuccess)
            val wav = decoded.getOrThrow()
            assertEquals(16_000, wav.sampleRateHz)
            assertEquals(1, wav.channelCount)
            assertEquals(320, wav.samples.size)
            assertEquals(samples[10], wav.samples[10])
        } finally {
            wavFile.delete()
        }
    }

    private class FakeWhisperNativeApi : WhisperNativeApi {
        val allocatedHandle = 999L
        val freedHandles = mutableListOf<Long>()
        var nextOutcome: NativeTranscribeOutcome = NativeTranscribeOutcome.Success("ok")

        override fun ensureLoaded(): Result<Unit> = Result.success(Unit)
        override fun initFromFile(modelPath: String): Long = allocatedHandle
        override fun free(handlePtr: Long) { freedHandles.add(handlePtr) }
        override fun cancel(handlePtr: Long) {}
        override fun transcribePcm(
            handlePtr: Long,
            pcmSamples: FloatArray,
            languageCode: String,
            numThreads: Int
        ): NativeTranscribeOutcome = nextOutcome

        override fun getSystemInfo(): String = "NEON = 1 | FP16 = 1"
    }

    private class FakeWhisperModelManager(private val backingFile: File) : WhisperModelManager {
        private val stateFlow = kotlinx.coroutines.flow.MutableStateFlow(
            WhisperModelState(
                selectedVariant = WhisperModelVariant.TINY_Q5_1,
                lifecycleState = WhisperModelLifecycleState.MODEL_VERIFIED,
                localFilePath = backingFile.absolutePath,
                installedVariants = setOf(WhisperModelVariant.TINY_Q5_1)
            )
        )
        override val modelState = stateFlow

        override fun selectVariant(variant: WhisperModelVariant) {
            stateFlow.value = stateFlow.value.copy(selectedVariant = variant)
        }

        override fun refreshInstalledModels() {}
        override suspend fun downloadSelectedModel(): Result<File> = Result.success(backingFile)
        override fun cancelDownload() {}
        override fun verifyModelFile(variant: WhisperModelVariant): Result<File> = Result.success(backingFile)
        override fun deleteModel(variant: WhisperModelVariant): Result<Unit> = Result.success(Unit)
        override fun reportModelLoading(variant: WhisperModelVariant) {
            stateFlow.value = stateFlow.value.copy(lifecycleState = WhisperModelLifecycleState.LOADING)
        }

        override fun reportModelReady(variant: WhisperModelVariant, initLatencyMs: Long) {
            stateFlow.value = stateFlow.value.copy(
                lifecycleState = WhisperModelLifecycleState.READY,
                initLatencyMs = initLatencyMs
            )
        }

        override fun reportModelTranscribing(variant: WhisperModelVariant) {
            stateFlow.value = stateFlow.value.copy(lifecycleState = WhisperModelLifecycleState.TRANSCRIBING)
        }

        override fun reportModelUnloaded() {
            stateFlow.value = stateFlow.value.copy(lifecycleState = WhisperModelLifecycleState.MODEL_VERIFIED)
        }

        override fun reportModelError(message: String) {
            stateFlow.value = stateFlow.value.copy(
                lifecycleState = WhisperModelLifecycleState.ERROR,
                errorMessage = message
            )
        }
    }
}
