package com.example.blindassistcompanion.data.navigation

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.blindassistcompanion.domain.audio.AudioArbitrator
import com.example.blindassistcompanion.domain.navigation.NavigationCoordinator
import com.example.blindassistcompanion.domain.navigation.NavigationLaunchOutcome
import com.example.blindassistcompanion.domain.navigation.SavedPlacesRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AndroidNavigationCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val savedPlacesRepository: SavedPlacesRepository,
    private val audioArbitrator: AudioArbitrator
) : NavigationCoordinator {

    companion object {
        private const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"
    }

    override fun launchWalkingNavigationToHome(isOnline: Boolean): NavigationLaunchOutcome {
        val home = savedPlacesRepository.getHomeDestination()
            ?: return NavigationLaunchOutcome.HomeNotConfigured
        return launchWalkingNavigationInternal(
            displayLabel = home.label,
            query = home.addressOrQuery,
            isOnline = isOnline
        )
    }

    override fun launchWalkingNavigation(destinationQuery: String, isOnline: Boolean): NavigationLaunchOutcome {
        val cleaned = destinationQuery.trim()
        if (cleaned.isBlank()) {
            return NavigationLaunchOutcome.LaunchError("No destination specified.")
        }
        val matchedSaved = savedPlacesRepository.findPlace(cleaned)
        val label = matchedSaved?.label ?: cleaned
        val query = matchedSaved?.addressOrQuery ?: cleaned
        return launchWalkingNavigationInternal(
            displayLabel = label,
            query = query,
            isOnline = isOnline
        )
    }

    private fun launchWalkingNavigationInternal(
        displayLabel: String,
        query: String,
        isOnline: Boolean
    ): NavigationLaunchOutcome {
        if (!isOnline) {
            return NavigationLaunchOutcome.OfflineRequired
        }

        val navIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("google.navigation:q=${Uri.encode(query)}&mode=w")
        ).apply {
            setPackage(GOOGLE_MAPS_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val pm = context.packageManager
        val canHandleNav = navIntent.resolveActivity(pm) != null
        val launchIntent = if (canHandleNav) {
            navIntent
        } else {
            val geoIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("geo:0,0?q=${Uri.encode(query)}")
            ).apply {
                setPackage(GOOGLE_MAPS_PACKAGE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (geoIntent.resolveActivity(pm) != null) geoIntent else null
        }

        if (launchIntent == null) {
            return NavigationLaunchOutcome.MapsUnavailable
        }

        // Release NeuroEdge speech output before handing foreground audio to turn-by-turn Maps guidance.
        audioArbitrator.interruptAndClear()
        return try {
            context.startActivity(launchIntent)
            NavigationLaunchOutcome.Launched(displayLabel)
        } catch (t: Throwable) {
            NavigationLaunchOutcome.LaunchError(t.localizedMessage ?: "Failed launching Google Maps.")
        }
    }
}
