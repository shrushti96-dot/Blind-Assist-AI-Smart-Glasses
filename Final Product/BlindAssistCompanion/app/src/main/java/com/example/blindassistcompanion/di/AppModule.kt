package com.example.blindassistcompanion.di

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.blindassistcompanion.BuildConfig
import com.example.blindassistcompanion.data.ai.GeminiGenerativeAiRepositoryImpl
import com.example.blindassistcompanion.data.audio.AndroidFeedbackCuePlayer
import com.example.blindassistcompanion.data.audio.AndroidLocalPcmRecorder
import com.example.blindassistcompanion.data.audio.BluetoothAudioRecorderImpl
import com.example.blindassistcompanion.data.audio.CentralAudioArbitrator
import com.example.blindassistcompanion.data.cloud.SharedPreferencesCloudUsageRepository
import com.example.blindassistcompanion.data.hardware.AndroidMediaButtonGlassesHandler
import com.example.blindassistcompanion.data.camera.AndroidSampleFrameProvider
import com.example.blindassistcompanion.data.camera.SampleFrameProvider
import com.example.blindassistcompanion.data.local.AppDatabase
import com.example.blindassistcompanion.data.local.FamilyDao
import com.example.blindassistcompanion.data.ml.FaceEmbeddingPipeline
import com.example.blindassistcompanion.data.ml.FaceEmbeddingPipelineImpl
import com.example.blindassistcompanion.data.navigation.AndroidNavigationCoordinator
import com.example.blindassistcompanion.data.navigation.SharedPreferencesSavedPlacesRepository
import com.example.blindassistcompanion.data.repository.CameraRepositoryImpl
import com.example.blindassistcompanion.data.repository.FamilyRepositoryImpl
import com.example.blindassistcompanion.data.sarvam.SarvamApiService
import com.example.blindassistcompanion.data.sos.AndroidSosPlatformGateway
import com.example.blindassistcompanion.data.sos.SharedPreferencesEmergencySettingsRepository
import com.example.blindassistcompanion.data.speech.AndroidNativeEnglishRecognizer
import com.example.blindassistcompanion.data.speech.AndroidNetworkConnectivityChecker
import com.example.blindassistcompanion.data.speech.AndroidSpeechDiagnosticsRepository
import com.example.blindassistcompanion.data.speech.AndroidWhisperModelManager
import com.example.blindassistcompanion.data.speech.DefaultSpeechRecognitionManager
import com.example.blindassistcompanion.data.speech.NativeEnglishRecognizer
import com.example.blindassistcompanion.data.speech.NetworkConnectivityChecker
import com.example.blindassistcompanion.data.speech.WhisperCppSpeechRecognitionEngine
import com.example.blindassistcompanion.data.vision.AndroidLocalColorAnalyzer
import com.example.blindassistcompanion.data.vision.GemmaVisualAiEngine
import com.example.blindassistcompanion.data.vision.LiteRtObjectDetector
import com.example.blindassistcompanion.data.vision.MlKitOcrEngine
import com.example.blindassistcompanion.data.tts.AndroidTtsRepositoryImpl
import com.example.blindassistcompanion.data.tts.SharedPreferencesTtsPreferencesRepository
import com.example.blindassistcompanion.domain.audio.AudioArbitrator
import com.example.blindassistcompanion.domain.audio.FeedbackCuePlayer
import com.example.blindassistcompanion.domain.cloud.CloudUsageRepository
import com.example.blindassistcompanion.domain.hardware.BluetoothControlHandler
import com.example.blindassistcompanion.domain.hardware.UnintegratedWakeWordEngine
import com.example.blindassistcompanion.domain.hardware.WakeWordEngine
import com.example.blindassistcompanion.domain.navigation.NavigationCoordinator
import com.example.blindassistcompanion.domain.navigation.SavedPlacesRepository
import com.example.blindassistcompanion.domain.repository.AudioRecorder
import com.example.blindassistcompanion.domain.repository.CameraRepository
import com.example.blindassistcompanion.domain.repository.EmergencySettingsRepository
import com.example.blindassistcompanion.domain.repository.FamilyRepository
import com.example.blindassistcompanion.domain.repository.GenerativeAiRepository
import com.example.blindassistcompanion.domain.repository.LocalPcmRecorder
import com.example.blindassistcompanion.domain.repository.SosPlatformGateway
import com.example.blindassistcompanion.domain.repository.SpeechDiagnosticsRepository
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.repository.TtsRepository
import com.example.blindassistcompanion.domain.repository.WhisperModelManager
import com.example.blindassistcompanion.domain.speech.OfflineSpeechToTextEngine
import com.example.blindassistcompanion.domain.speech.SpeechRecognitionManager
import com.example.blindassistcompanion.domain.speech.WhisperSpeechRecognitionEngine
import com.example.blindassistcompanion.domain.vision.LocalColorAnalyzer
import com.example.blindassistcompanion.domain.vision.LocalObjectDetector
import com.example.blindassistcompanion.domain.vision.OfflineOcrEngine
import com.example.blindassistcompanion.domain.vision.OfflineVisualAiEngine
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE family_members ADD COLUMN phoneNumber TEXT NOT NULL DEFAULT ''")
            }
        }

        return Room.databaseBuilder(
            context,
            AppDatabase::class.java,
            "blind_assist_db"
        )
            .addMigrations(MIGRATION_1_2)
            .build()
    }

    @Provides
    @Singleton
    fun provideFamilyDao(database: AppDatabase): FamilyDao {
        return database.familyDao()
    }

    @Provides
    @Singleton
    fun provideBluetoothAdapter(@ApplicationContext context: Context): BluetoothAdapter? {
        val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager?
        return bluetoothManager?.adapter
    }

    @Provides
    @Singleton
    fun provideSarvamApiService(): SarvamApiService {
        val json = Json { ignoreUnknownKeys = true }
        val contentType = "application/json".toMediaType()

        val proxyBaseUrl = BuildConfig.SARVAM_PROXY_URL.trim()
        val useProxy = proxyBaseUrl.startsWith("https://") || proxyBaseUrl.startsWith("http://")
        val normalizedBaseUrl = if (useProxy) {
            if (proxyBaseUrl.endsWith("/")) proxyBaseUrl else "$proxyBaseUrl/"
        } else {
            "https://api.sarvam.ai/"
        }

        // No HTTP body or header logging and no automatic transport retries so billable audio is never double-charged.
        val client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val requestBuilder = chain.request().newBuilder()
                if (useProxy) {
                    val token = BuildConfig.SARVAM_PROXY_TOKEN.trim()
                    if (token.isNotBlank()) {
                        requestBuilder.addHeader("Authorization", "Bearer $token")
                    }
                } else {
                    val key = BuildConfig.SARVAM_API_KEY
                    if (key.isNotBlank()) {
                        requestBuilder.addHeader("api-subscription-key", key)
                    }
                }
                chain.proceed(requestBuilder.build())
            }
            .build()

        return Retrofit.Builder()
            .baseUrl(normalizedBaseUrl)
            .client(client)
            .addConverterFactory(json.asConverterFactory(contentType))
            .build()
            .create(SarvamApiService::class.java)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindTtsPreferencesRepository(
        impl: SharedPreferencesTtsPreferencesRepository
    ): TtsPreferencesRepository

    @Binds
    @Singleton
    abstract fun bindTtsRepository(
        impl: AndroidTtsRepositoryImpl
    ): TtsRepository

    @Binds
    @Singleton
    abstract fun bindAudioRecorder(
        impl: BluetoothAudioRecorderImpl
    ): AudioRecorder

    @Binds
    @Singleton
    abstract fun bindSampleFrameProvider(
        impl: AndroidSampleFrameProvider
    ): SampleFrameProvider

    @Binds
    @Singleton
    abstract fun bindCameraRepository(
        impl: CameraRepositoryImpl
    ): CameraRepository

    @Binds
    @Singleton
    abstract fun bindFamilyRepository(
        impl: FamilyRepositoryImpl
    ): FamilyRepository

    @Binds
    @Singleton
    abstract fun bindFaceEmbeddingPipeline(
        impl: FaceEmbeddingPipelineImpl
    ): FaceEmbeddingPipeline

    @Binds
    @Singleton
    abstract fun bindGenerativeAiRepository(
        impl: GeminiGenerativeAiRepositoryImpl
    ): GenerativeAiRepository

    @Binds
    @Singleton
    abstract fun bindSosPlatformGateway(
        impl: AndroidSosPlatformGateway
    ): SosPlatformGateway

    @Binds
    @Singleton
    abstract fun bindLocalPcmRecorder(
        impl: AndroidLocalPcmRecorder
    ): LocalPcmRecorder

    @Binds
    @Singleton
    abstract fun bindWhisperModelManager(
        impl: AndroidWhisperModelManager
    ): WhisperModelManager

    @Binds
    @Singleton
    abstract fun bindWhisperSpeechRecognitionEngine(
        impl: WhisperCppSpeechRecognitionEngine
    ): WhisperSpeechRecognitionEngine

    @Binds
    @Singleton
    abstract fun bindOfflineSpeechToTextEngine(
        impl: WhisperCppSpeechRecognitionEngine
    ): OfflineSpeechToTextEngine

    @Binds
    @Singleton
    abstract fun bindNetworkConnectivityChecker(
        impl: AndroidNetworkConnectivityChecker
    ): NetworkConnectivityChecker

    @Binds
    @Singleton
    abstract fun bindNativeEnglishRecognizer(
        impl: AndroidNativeEnglishRecognizer
    ): NativeEnglishRecognizer

    @Binds
    @Singleton
    abstract fun bindSpeechRecognitionManager(
        impl: DefaultSpeechRecognitionManager
    ): SpeechRecognitionManager

    @Binds
    @Singleton
    abstract fun bindSpeechDiagnosticsRepository(
        impl: AndroidSpeechDiagnosticsRepository
    ): SpeechDiagnosticsRepository

    @Binds
    @Singleton
    abstract fun bindFeedbackCuePlayer(
        impl: AndroidFeedbackCuePlayer
    ): FeedbackCuePlayer

    @Binds
    @Singleton
    abstract fun bindAudioArbitrator(
        impl: CentralAudioArbitrator
    ): AudioArbitrator

    @Binds
    @Singleton
    abstract fun bindWakeWordEngine(
        impl: UnintegratedWakeWordEngine
    ): WakeWordEngine

    @Binds
    @Singleton
    abstract fun bindBluetoothControlHandler(
        impl: AndroidMediaButtonGlassesHandler
    ): BluetoothControlHandler

    @Binds
    @Singleton
    abstract fun bindSavedPlacesRepository(
        impl: SharedPreferencesSavedPlacesRepository
    ): SavedPlacesRepository

    @Binds
    @Singleton
    abstract fun bindNavigationCoordinator(
        impl: AndroidNavigationCoordinator
    ): NavigationCoordinator

    @Binds
    @Singleton
    abstract fun bindLocalObjectDetector(
        impl: LiteRtObjectDetector
    ): LocalObjectDetector

    @Binds
    @Singleton
    abstract fun bindOfflineOcrEngine(
        impl: MlKitOcrEngine
    ): OfflineOcrEngine

    @Binds
    @Singleton
    abstract fun bindLocalColorAnalyzer(
        impl: AndroidLocalColorAnalyzer
    ): LocalColorAnalyzer

    @Binds
    @Singleton
    abstract fun bindOfflineVisualAiEngine(
        impl: GemmaVisualAiEngine
    ): OfflineVisualAiEngine

    @Binds
    @Singleton
    abstract fun bindCloudUsageRepository(
        impl: SharedPreferencesCloudUsageRepository
    ): CloudUsageRepository

    @Binds
    @Singleton
    abstract fun bindEmergencySettingsRepository(
        impl: SharedPreferencesEmergencySettingsRepository
    ): EmergencySettingsRepository
}
