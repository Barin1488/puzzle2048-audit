package com.game.puzzle2048.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource

object LocationWarmupManager {

    private const val PRECISE_MAX_AGE_MS = 20_000L
    private const val PRECISE_MAX_ACCURACY_METERS = 25f

    @Volatile
    private var latestLocation: Location? = null

    @Volatile
    private var started = false

    private var fusedLocationClient: FusedLocationProviderClient? = null
    private var locationCallback: LocationCallback? = null
    private var currentTokenSource: CancellationTokenSource? = null

    fun start(context: Context) {
        val appContext = context.applicationContext
        if (!hasAnyLocationPermission(appContext)) return

        val client = fusedLocationClient ?: LocationServices.getFusedLocationProviderClient(appContext).also {
            fusedLocationClient = it
        }

        client.lastLocation.addOnSuccessListener { updateLocation(it) }

        currentTokenSource?.cancel()
        currentTokenSource = CancellationTokenSource()
        client.getCurrentLocation(getPriority(appContext), currentTokenSource!!.token)
            .addOnSuccessListener { updateLocation(it) }

        if (started) return
        started = true

        val request = LocationRequest.Builder(getPriority(appContext), 1000L)
            .setWaitForAccurateLocation(hasFineLocationPermission(appContext))
            .setMinUpdateIntervalMillis(500L)
            .setMaxUpdateDelayMillis(1000L)
            .build()

        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.locations.forEach(::updateLocation)
            }
        }

        client.requestLocationUpdates(request, locationCallback!!, Looper.getMainLooper())
    }

    fun stop() {
        started = false
        currentTokenSource?.cancel()
        currentTokenSource = null
        val client = fusedLocationClient
        val callback = locationCallback
        if (client != null && callback != null) {
            client.removeLocationUpdates(callback)
        }
        locationCallback = null
    }

    fun getPreciseLocation(): Location? {
        val location = latestLocation ?: return null
        val ageMs = System.currentTimeMillis() - location.time
        if (ageMs > PRECISE_MAX_AGE_MS) return null
        if (!location.hasAccuracy() || location.accuracy > PRECISE_MAX_ACCURACY_METERS) return null
        return Location(location)
    }

    fun getLatestLocation(maxAgeMs: Long = 60_000L): Location? {
        val location = latestLocation ?: return null
        val ageMs = System.currentTimeMillis() - location.time
        if (ageMs > maxAgeMs) return null
        return Location(location)
    }

    private fun updateLocation(location: Location?) {
        if (location == null) return
        val candidate = Location(location)
        val current = latestLocation
        if (current == null || isBetter(candidate, current)) {
            latestLocation = candidate
        }
    }

    private fun isBetter(candidate: Location, current: Location): Boolean {
        val isNewer = candidate.time > current.time
        val isMuchMoreAccurate = candidate.hasAccuracy() && (!current.hasAccuracy() || candidate.accuracy + 10f < current.accuracy)
        val isFreshEnough = candidate.time >= current.time - 5_000L
        return isMuchMoreAccurate || (isNewer && isFreshEnough)
    }

    private fun getPriority(context: Context): Int {
        return if (hasFineLocationPermission(context)) {
            Priority.PRIORITY_HIGH_ACCURACY
        } else {
            Priority.PRIORITY_BALANCED_POWER_ACCURACY
        }
    }

    private fun hasAnyLocationPermission(context: Context): Boolean {
        return hasFineLocationPermission(context) ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasFineLocationPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
}