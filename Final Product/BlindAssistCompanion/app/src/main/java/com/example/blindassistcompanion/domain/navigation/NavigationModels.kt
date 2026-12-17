package com.example.blindassistcompanion.domain.navigation

import kotlinx.coroutines.flow.StateFlow

data class SavedPlace(
    val id: String,
    val label: String,
    val addressOrQuery: String,
    val isHome: Boolean = false
)

sealed interface NavigationLaunchOutcome {
    data class Launched(val destinationLabel: String) : NavigationLaunchOutcome
    data object HomeNotConfigured : NavigationLaunchOutcome
    data object OfflineRequired : NavigationLaunchOutcome
    data object MapsUnavailable : NavigationLaunchOutcome
    data class LaunchError(val message: String) : NavigationLaunchOutcome
}

interface SavedPlacesRepository {
    val savedPlaces: StateFlow<List<SavedPlace>>
    fun getHomeDestination(): SavedPlace?
    fun saveHomeDestination(addressOrQuery: String)
    fun savePlace(label: String, addressOrQuery: String)
    fun removePlace(id: String)
    fun findPlace(query: String): SavedPlace?
}

interface NavigationCoordinator {
    fun launchWalkingNavigationToHome(isOnline: Boolean): NavigationLaunchOutcome
    fun launchWalkingNavigation(destinationQuery: String, isOnline: Boolean): NavigationLaunchOutcome
}
