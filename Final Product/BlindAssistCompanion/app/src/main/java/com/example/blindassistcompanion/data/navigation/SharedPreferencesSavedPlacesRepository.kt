package com.example.blindassistcompanion.data.navigation

import android.content.Context
import com.example.blindassistcompanion.domain.navigation.SavedPlace
import com.example.blindassistcompanion.domain.navigation.SavedPlacesRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class SavedPlaceDto(
    val id: String,
    val label: String,
    val addressOrQuery: String,
    val isHome: Boolean = false
)

@Singleton
class SharedPreferencesSavedPlacesRepository @Inject constructor(
    @ApplicationContext context: Context
) : SavedPlacesRepository {

    companion object {
        private const val PREFS_NAME = "neuroedge_saved_places"
        private const val KEY_PLACES_JSON = "places_json"
        const val HOME_PLACE_ID = "home_primary"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _savedPlaces = MutableStateFlow(loadPlaces())
    override val savedPlaces: StateFlow<List<SavedPlace>> = _savedPlaces.asStateFlow()

    override fun getHomeDestination(): SavedPlace? {
        return _savedPlaces.value.firstOrNull { it.isHome && it.addressOrQuery.isNotBlank() }
    }

    override fun saveHomeDestination(addressOrQuery: String) {
        val cleaned = addressOrQuery.trim()
        val remaining = _savedPlaces.value.filterNot { it.isHome }
        val updated = if (cleaned.isBlank()) {
            remaining
        } else {
            listOf(
                SavedPlace(
                    id = HOME_PLACE_ID,
                    label = "Home",
                    addressOrQuery = cleaned,
                    isHome = true
                )
            ) + remaining
        }
        persistAndPublish(updated)
    }

    override fun savePlace(label: String, addressOrQuery: String) {
        val cleanLabel = label.trim()
        val cleanQuery = addressOrQuery.trim()
        if (cleanLabel.isBlank() || cleanQuery.isBlank()) return
        if (cleanLabel.equals("home", ignoreCase = true)) {
            saveHomeDestination(cleanQuery)
            return
        }
        val existingIdx = _savedPlaces.value.indexOfFirst {
            !it.isHome && it.label.equals(cleanLabel, ignoreCase = true)
        }
        val entry = SavedPlace(
            id = if (existingIdx >= 0) _savedPlaces.value[existingIdx].id else UUID.randomUUID().toString(),
            label = cleanLabel,
            addressOrQuery = cleanQuery,
            isHome = false
        )
        val updated = _savedPlaces.value.toMutableList()
        if (existingIdx >= 0) {
            updated[existingIdx] = entry
        } else {
            updated.add(entry)
        }
        persistAndPublish(updated)
    }

    override fun removePlace(id: String) {
        persistAndPublish(_savedPlaces.value.filterNot { it.id == id })
    }

    override fun findPlace(query: String): SavedPlace? {
        val normalized = query.trim().lowercase()
        if (normalized.isBlank()) return null
        return _savedPlaces.value.firstOrNull {
            it.label.lowercase() == normalized ||
                normalized.contains(it.label.lowercase())
        }
    }

    private fun loadPlaces(): List<SavedPlace> {
        val raw = prefs.getString(KEY_PLACES_JSON, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.decodeFromString<List<SavedPlaceDto>>(raw).map {
                SavedPlace(
                    id = it.id,
                    label = it.label,
                    addressOrQuery = it.addressOrQuery,
                    isHome = it.isHome
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun persistAndPublish(places: List<SavedPlace>) {
        val dtos = places.map {
            SavedPlaceDto(
                id = it.id,
                label = it.label,
                addressOrQuery = it.addressOrQuery,
                isHome = it.isHome
            )
        }
        prefs.edit().putString(KEY_PLACES_JSON, json.encodeToString(dtos)).apply()
        _savedPlaces.value = places
    }
}
