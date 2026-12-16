package com.example.blindassistcompanion.domain.repository

import com.example.blindassistcompanion.domain.speech.WhisperModelState
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import kotlinx.coroutines.flow.StateFlow
import java.io.File

interface WhisperModelManager {
    val modelState: StateFlow<WhisperModelState>

    fun selectVariant(variant: WhisperModelVariant)
    fun refreshInstalledModels()
    fun hasVerifiedModel(variant: WhisperModelVariant = WhisperModelVariant.TINY_Q5_1): Boolean =
        variant in modelState.value.installedVariants
    suspend fun downloadSelectedModel(): Result<File>
    fun cancelDownload()
    fun verifyModelFile(variant: WhisperModelVariant): Result<File>
    fun deleteModel(variant: WhisperModelVariant): Result<Unit>

    fun reportModelLoading(variant: WhisperModelVariant)
    fun reportModelReady(variant: WhisperModelVariant, initLatencyMs: Long)
    fun reportModelTranscribing(variant: WhisperModelVariant)
    fun reportModelUnloaded()
    fun reportModelError(message: String)
}
