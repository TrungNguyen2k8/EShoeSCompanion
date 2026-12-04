package com.eshoes.companion.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.Looper
import androidx.core.content.ContextCompat
import com.eshoes.companion.model.ActivityState
import com.eshoes.companion.model.GpsPoint
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * Integrates Android hardware accelerometer ([SensorManager]) and Google Play Services
 * [FusedLocationProviderClient] with dynamic polling interval & priority reconfiguration
 * driven by [ActivityState].
 *
 * All location calls are guarded by explicit runtime permission checks and [SecurityException]
 * catches so the app seamlessly falls back to simulated indoor coordinates when permissions
 * are denied or GPS satellites are unavailable.
 */
class SensorLocationManager(
    private val context: Context
) {
    private val sensorManager: SensorManager? =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val accelerometer: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val fusedLocationClient: FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(context)

    private var accelerometerListener: SensorEventListener? = null
    private var locationCallback: LocationCallback? = null
    private var onLocationFix: ((GpsPoint) -> Unit)? = null

    private var activeIntervalSeconds: Int = -1
    private var activePriority: Int = -1
    private var isLocationRunning: Boolean = false

    fun hasLocationPermission(): Boolean {
        val fineGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fineGranted || coarseGranted
    }

    fun startAccelerometer(onSample: (x: Float, y: Float, z: Float) -> Unit): Boolean {
        stopAccelerometer()
        val manager = sensorManager ?: return false
        val sensor = accelerometer ?: return false

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.sensor.type == Sensor.TYPE_ACCELEROMETER && event.values.size >= 3) {
                    onSample(event.values[0], event.values[1], event.values[2])
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        accelerometerListener = listener
        return try {
            manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        } catch (_: Exception) {
            accelerometerListener = null
            false
        }
    }

    fun stopAccelerometer() {
        val listener = accelerometerListener ?: return
        try {
            sensorManager?.unregisterListener(listener)
        } catch (_: Exception) {
            // Ignore cleanup failure on sensor detach
        } finally {
            accelerometerListener = null
        }
    }

    /**
     * Starts [FusedLocationProviderClient] updates tuned for [activityState].
     * Returns true if live location updates were successfully registered, false if
     * permissions are missing or Play Services location is unavailable.
     */
    @SuppressLint("MissingPermission")
    fun startLocationUpdates(
        activityState: ActivityState,
        onLocationUpdate: (GpsPoint) -> Unit
    ): Boolean {
        onLocationFix = onLocationUpdate
        if (!hasLocationPermission()) {
            stopLocationUpdates()
            return false
        }

        // Attempt to fetch cached last known location immediately for faster map centering
        try {
            fusedLocationClient.lastLocation
                .addOnSuccessListener { location: Location? ->
                    if (location != null) {
                        onLocationFix?.invoke(location.toGpsPoint())
                    }
                }
        } catch (_: SecurityException) {
            return false
        } catch (_: Exception) {
            // Continue and request active updates
        }

        return applyLocationRequest(activityState, forceRestart = true)
    }

    /**
     * Dynamically reconfigures the active [LocationRequest] whenever the adaptive polling
     * interval (30s / 5s / 2s / 1s) or accuracy priority changes.
     */
    fun updatePollingConfig(activityState: ActivityState): Boolean {
        if (!hasLocationPermission() || onLocationFix == null) {
            return false
        }
        return applyLocationRequest(activityState, forceRestart = false)
    }

    @SuppressLint("MissingPermission")
    private fun applyLocationRequest(
        activityState: ActivityState,
        forceRestart: Boolean
    ): Boolean {
        if (!hasLocationPermission()) {
            stopLocationUpdates()
            return false
        }

        val intervalSeconds = activityState.pollingIntervalSeconds
        val priority = priorityForActivity(activityState)

        if (!forceRestart &&
            isLocationRunning &&
            activeIntervalSeconds == intervalSeconds &&
            activePriority == priority
        ) {
            return true
        }

        stopLocationUpdates()

        val intervalMs = intervalSeconds * 1_000L
        val minIntervalMs = (intervalMs / 2L).coerceAtLeast(500L)

        val request = LocationRequest.Builder(priority, intervalMs)
            .setMinUpdateIntervalMillis(minIntervalMs)
            .setMaxUpdateDelayMillis(intervalMs)
            .setWaitForAccurateLocation(false)
            .build()

        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val latest = result.lastLocation ?: return
                onLocationFix?.invoke(latest.toGpsPoint())
            }
        }

        return try {
            fusedLocationClient.requestLocationUpdates(
                request,
                callback,
                Looper.getMainLooper()
            )
            locationCallback = callback
            activeIntervalSeconds = intervalSeconds
            activePriority = priority
            isLocationRunning = true
            true
        } catch (_: SecurityException) {
            isLocationRunning = false
            locationCallback = null
            false
        } catch (_: Exception) {
            isLocationRunning = false
            locationCallback = null
            false
        }
    }

    fun stopLocationUpdates() {
        val callback = locationCallback
        if (callback != null) {
            try {
                fusedLocationClient.removeLocationUpdates(callback)
            } catch (_: SecurityException) {
                // Ignore if permission was revoked while stopping
            } catch (_: Exception) {
                // Ignore Play Services detach exceptions
            }
        }
        locationCallback = null
        isLocationRunning = false
        activeIntervalSeconds = -1
        activePriority = -1
    }

    fun stop() {
        stopAccelerometer()
        stopLocationUpdates()
        onLocationFix = null
    }

    private fun priorityForActivity(activityState: ActivityState): Int = when (activityState) {
        ActivityState.SOS,
        ActivityState.RUNNING -> Priority.PRIORITY_HIGH_ACCURACY
        ActivityState.WALKING,
        ActivityState.STATIONARY -> Priority.PRIORITY_BALANCED_POWER_ACCURACY
    }

    private fun Location.toGpsPoint(): GpsPoint = GpsPoint(
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = if (hasAccuracy() && accuracy > 0f) accuracy else 6f,
        timestampMs = if (time > 0L) time else System.currentTimeMillis()
    )
}
