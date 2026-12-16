package com.example.blindassistcompanion.presentation.sos

import com.example.blindassistcompanion.domain.model.FamilyMember
import com.example.blindassistcompanion.domain.repository.FamilyRepository
import com.example.blindassistcompanion.domain.repository.SosLocation
import com.example.blindassistcompanion.domain.repository.SosPlatformGateway
import com.example.blindassistcompanion.domain.repository.TtsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SosViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeFamilyRepository(initial: List<FamilyMember>) : FamilyRepository {
        private val flow = MutableStateFlow(initial)
        override fun getAllFamilyMembers(): Flow<List<FamilyMember>> = flow
        override suspend fun getMemberById(uuid: String): FamilyMember? = flow.value.find { it.uuid == uuid }
        override suspend fun saveFamilyMember(member: FamilyMember) { flow.value = flow.value + member }
        override suspend fun deleteFamilyMember(uuid: String) { flow.value = flow.value.filterNot { it.uuid == uuid } }
    }

    private class RecordingTts : TtsRepository {
        val spoken = mutableListOf<String>()
        override fun speak(text: String) { spoken.add(text) }
        override fun stop() {}
        override fun shutdown() {}
    }

    @Test
    fun triggerSos_operatesIndependentlyOfCamera_andDispatchesSmsToPriorityContacts() = runTest {
        val contacts = listOf(
            FamilyMember("1", "Mom", "Mother", "+911234567890", true, FloatArray(0), 0L, 0L, 0, 0f, 0f, 0f),
            FamilyMember("2", "Friend", "Friend", "+910000000000", false, FloatArray(0), 0L, 0L, 0, 0f, 0f, 0f)
        )
        val sentMessages = mutableListOf<Pair<String, String>>()
        val gateway = object : SosPlatformGateway {
            override suspend fun getLastKnownLocation(): SosLocation = SosLocation(18.5204, 73.8567)
            override fun sendSms(phoneNumber: String, message: String): Result<Unit> {
                sentMessages.add(phoneNumber to message)
                return Result.success(Unit)
            }
        }
        val tts = RecordingTts()
        val viewModel = SosViewModel(FakeFamilyRepository(contacts), tts, gateway)

        viewModel.triggerSos()
        advanceUntilIdle()

        assertEquals(1, sentMessages.size)
        assertEquals("+911234567890", sentMessages.first().first)
        assertTrue(sentMessages.first().second.contains("18.5204,73.8567"))
        assertTrue(viewModel.isSosTriggered.value)
        assertEquals("Alerts handed off for 1 contacts", viewModel.statusMessage.value)
    }

    @Test
    fun triggerSos_withNoEmergencyContacts_resetsTriggerAndReportsHonestStatus() = runTest {
        val gateway = object : SosPlatformGateway {
            override suspend fun getLastKnownLocation(): SosLocation? = null
            override fun sendSms(phoneNumber: String, message: String): Result<Unit> = Result.success(Unit)
        }
        val tts = RecordingTts()
        val viewModel = SosViewModel(FakeFamilyRepository(emptyList()), tts, gateway)

        viewModel.triggerSos()
        advanceUntilIdle()

        assertFalse(viewModel.isSosTriggered.value)
        assertEquals("No emergency contacts configured", viewModel.statusMessage.value)
    }

    @Test
    fun triggerSos_inDryRunMode_neverContactsRealEmergencyNumbers() = runTest {
        val contacts = listOf(
            FamilyMember("1", "Mom", "Mother", "+911234567890", true, FloatArray(0), 0L, 0L, 0, 0f, 0f, 0f)
        )
        var smsInvokeCount = 0
        val gateway = object : SosPlatformGateway {
            override suspend fun getLastKnownLocation(): SosLocation = SosLocation(18.5204, 73.8567)
            override fun sendSms(phoneNumber: String, message: String): Result<Unit> {
                smsInvokeCount++
                return Result.success(Unit)
            }
        }
        val tts = RecordingTts()
        val viewModel = SosViewModel(FakeFamilyRepository(contacts), tts, gateway)

        viewModel.setDryRunMode(true)
        assertTrue(viewModel.isDryRunMode.value)

        viewModel.triggerSos()
        advanceUntilIdle()

        assertEquals(0, smsInvokeCount)
        assertFalse(viewModel.isSosTriggered.value)
        assertTrue(viewModel.statusMessage.value.contains("DRY-RUN"))
        assertTrue(viewModel.dryRunSummary.value?.contains("Mom") == true)
    }
}
