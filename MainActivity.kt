package com.navguard.ai

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.widget.Toast

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

import androidx.core.app.ActivityCompat

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.Polyline
import com.google.android.gms.maps.model.PolylineOptions

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt


// ================================================================
// NAVGUARD MAP VIEW
// ================================================================

class NavGuardMapView(context: Context) : MapView(context) {

    private var downX = 0f
    private var downY = 0f
    private var multiTouch = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {

        when (event.actionMasked) {

            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                multiTouch = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }

            MotionEvent.ACTION_MOVE -> {

                if (!multiTouch) {

                    val dx = abs(event.x - downX)
                    val dy = abs(event.y - downY)

                    if (dx > dy * 1.2f) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                    } else if (dy > dx * 1.2f) {
                        parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                multiTouch = true
                parent?.requestDisallowInterceptTouchEvent(true)
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                multiTouch = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }

        return super.dispatchTouchEvent(event)
    }
}


// ================================================================
// MAIN ACTIVITY
// ================================================================

class MainActivity : ComponentActivity(), SensorEventListener {

    // ------------------------------------------------------------
    // LOCATION
    // ------------------------------------------------------------

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback

    private var latestLocation: Location? = null
    private var locationUpdatesStarted = false


    // ------------------------------------------------------------
    // SENSOR
    // ------------------------------------------------------------

    private lateinit var sensorManager: SensorManager

    private var accelerometer: Sensor? = null
    private var rotationSensor: Sensor? = null

    private var accelerationX = 0f
    private var accelerationY = 0f
    private var accelerationZ = 0f

    private var heading = 0f

    private var lastSensorTime = 0L


    // ------------------------------------------------------------
    // NAVIGATION STATE
    // ------------------------------------------------------------

    var navigationStarted by mutableStateOf(false)
        private set

    var gnssAvailable by mutableStateOf(true)
        private set

    var deadReckoningMode by mutableStateOf(false)
        private set

    var outageSimulation by mutableStateOf(false)
        private set

    var returnedToStart by mutableStateOf(false)
        private set


    // ------------------------------------------------------------
    // UI DATA
    // ------------------------------------------------------------

    var latitudeText by mutableStateOf("--")
        private set

    var longitudeText by mutableStateOf("--")
        private set

    var speedText by mutableStateOf("0.00 km/h")
        private set

    var headingText by mutableStateOf("0.0°")
        private set

    var accuracyText by mutableStateOf("--")
        private set

    var distanceText by mutableStateOf("0.0 m")
        private set

    var outageDurationText by mutableStateOf("0 s")
        private set

    var errorText by mutableStateOf("0.0 m")
        private set

    var modeText by mutableStateOf("GNSS MODE")
        private set

    var statusText by mutableStateOf("NAVIGATION STOPPED")
        private set


    // ------------------------------------------------------------
    // LOCATIONS
    // ------------------------------------------------------------

    private var startLocation: Location? = null
    private var estimatedLocation: Location? = null


    // ------------------------------------------------------------
    // MAP
    // ------------------------------------------------------------

    private var googleMap: GoogleMap? = null

    private var startMarker: Marker? = null
    private var endMarker: Marker? = null
    private var currentMarker: Marker? = null

    private var gnssPolyline: Polyline? = null
    private var drPolyline: Polyline? = null


    // ------------------------------------------------------------
    // ROUTES
    // ------------------------------------------------------------

    private val gnssRoute = mutableListOf<LatLng>()
    private val drRoute = mutableListOf<LatLng>()


    // ------------------------------------------------------------
    // DISTANCE
    // ------------------------------------------------------------

    private var totalDistance = 0.0
    private var lastDistanceLocation: Location? = null


    // ------------------------------------------------------------
    // DEAD RECKONING
    // ------------------------------------------------------------

    private var velocity = 0.0

    private var outageStartTime = 0L

    private var lastDRUpdateTime = 0L

    private var lastMapUpdateTime = 0L


    // ============================================================
    // LOCATION PERMISSION
    // ============================================================

    private val locationPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { permissions ->

            val fine =
                permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true

            val coarse =
                permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true

            if (fine || coarse) {
                startLocationUpdates()
            } else {
                Toast.makeText(
                    this,
                    "Location permission is required",
                    Toast.LENGTH_LONG
                ).show()
            }
        }


    // ============================================================
    // ON CREATE
    // ============================================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        fusedLocationClient =
            LocationServices.getFusedLocationProviderClient(this)

        sensorManager =
            getSystemService(Context.SENSOR_SERVICE) as SensorManager

        accelerometer =
            sensorManager.getDefaultSensor(
                Sensor.TYPE_LINEAR_ACCELERATION
            )

        if (accelerometer == null) {
            accelerometer =
                sensorManager.getDefaultSensor(
                    Sensor.TYPE_ACCELEROMETER
                )
        }

        rotationSensor =
            sensorManager.getDefaultSensor(
                Sensor.TYPE_ROTATION_VECTOR
            )

        createLocationCallback()

        setContent {
            NavGuardAIApp(this)
        }

        if (hasLocationPermission()) {
            startLocationUpdates()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }


    // ============================================================
    // LOCATION CALLBACK
    // ============================================================

    private fun createLocationCallback() {

        locationCallback =
            object : LocationCallback() {

                override fun onLocationResult(
                    result: LocationResult
                ) {

                    for (location in result.locations) {

                        latestLocation =
                            Location(location)

                        if (!deadReckoningMode) {

                            gnssAvailable = true

                            updateGNSSLocation(location)
                        }
                    }
                }
            }
    }


    // ============================================================
    // GNSS LOCATION UPDATE
    // ============================================================

    private fun updateGNSSLocation(
        location: Location
    ) {

        latitudeText =
            String.format(
                "%.7f",
                location.latitude
            )

        longitudeText =
            String.format(
                "%.7f",
                location.longitude
            )

        speedText =
            String.format(
                "%.2f km/h",
                location.speed * 3.6
            )

        accuracyText =
            String.format(
                "%.1f m",
                location.accuracy
            )

        if (location.hasBearing()) {

            heading =
                location.bearing

            headingText =
                String.format(
                    "%.1f°",
                    heading
                )
        }

        if (!navigationStarted) {
            updateCurrentMarker(
                location,
                false
            )
            return
        }

        if (lastDistanceLocation != null) {

            totalDistance +=
                lastDistanceLocation!!
                    .distanceTo(location)
        }

        lastDistanceLocation =
            Location(location)

        distanceText =
            String.format(
                "%.1f m",
                totalDistance
            )

        if (startLocation == null) {

            startLocation =
                Location(location)

            addStartMarker(location)
        }

        if (!deadReckoningMode) {

            addRoutePoint(
                location,
                false
            )

            updateCurrentMarker(
                location,
                false
            )
        }

        checkReturnToStart()
    }


    // ============================================================
    // START NAVIGATION
    // ============================================================

    fun startNavigation() {

        try {

            val location =
                latestLocation

            if (location == null) {

                statusText =
                    "WAITING FOR GNSS"

                Toast.makeText(
                    this,
                    "Waiting for GPS/GNSS location...",
                    Toast.LENGTH_SHORT
                ).show()

                return
            }

            navigationStarted = true
            gnssAvailable = true
            deadReckoningMode = false
            outageSimulation = false
            returnedToStart = false

            statusText =
                "NAVIGATION RUNNING"

            modeText =
                "GNSS MODE"

            totalDistance = 0.0

            distanceText =
                "0.0 m"

            outageDurationText =
                "0 s"

            errorText =
                "0.0 m"

            startLocation =
                Location(location)

            estimatedLocation =
                Location(location)

            velocity =
                location.speed.toDouble()

            lastDistanceLocation =
                Location(location)

            lastDRUpdateTime =
                SystemClock.elapsedRealtime()

            gnssRoute.clear()
            drRoute.clear()

            clearMapObjects()

            addStartMarker(location)

            addRoutePoint(
                location,
                false
            )

            googleMap?.animateCamera(
                CameraUpdateFactory.newLatLngZoom(
                    LatLng(
                        location.latitude,
                        location.longitude
                    ),
                    18f
                )
            )

        } catch (e: Exception) {

            statusText =
                "START ERROR"

            Toast.makeText(
                this,
                "Unable to start navigation",
                Toast.LENGTH_SHORT
            ).show()
        }
    }


    // ============================================================
    // STOP NAVIGATION
    // ============================================================

    fun stopNavigation() {

        try {

            if (!navigationStarted) {
                return
            }

            val finalLocation =
                if (deadReckoningMode) {
                    estimatedLocation
                } else {
                    latestLocation
                }

            navigationStarted = false
            outageSimulation = false
            deadReckoningMode = false

            modeText =
                "GNSS MODE"

            statusText =
                if (returnedToStart) {
                    "RETURNED TO STARTING POINT"
                } else {
                    "NAVIGATION STOPPED"
                }

            if (finalLocation != null) {

                addEndMarker(
                    finalLocation
                )

                updateCurrentMarker(
                    finalLocation,
                    false
                )
            }

        } catch (e: Exception) {

            statusText =
                "NAVIGATION STOPPED"
        }
    }


    // ============================================================
    // RESET NAVIGATION
    // ============================================================

    fun resetNavigation() {

        try {

            navigationStarted = false
            gnssAvailable = true
            deadReckoningMode = false
            outageSimulation = false
            returnedToStart = false

            statusText =
                "NAVIGATION STOPPED"

            modeText =
                "GNSS MODE"

            latitudeText = "--"
            longitudeText = "--"
            speedText = "0.00 km/h"
            headingText = "0.0°"
            accuracyText = "--"
            distanceText = "0.0 m"
            outageDurationText = "0 s"
            errorText = "0.0 m"

            startLocation = null
            estimatedLocation = null

            totalDistance = 0.0
            velocity = 0.0

            gnssRoute.clear()
            drRoute.clear()

            clearMapObjects()

        } catch (e: Exception) {

            Toast.makeText(
                this,
                "Reset completed",
                Toast.LENGTH_SHORT
            ).show()
        }
    }


    // ============================================================
    // SIMULATE GNSS OUTAGE
    // ============================================================

    fun simulateGNSSOutage() {

        try {

            if (!navigationStarted) {

                statusText =
                    "START NAVIGATION FIRST"

                return
            }

            if (deadReckoningMode) {
                return
            }

            val location =
                latestLocation

            if (location == null) {
                return
            }

            deadReckoningMode = true
            gnssAvailable = false
            outageSimulation = true

            modeText =
                "DEAD RECKONING MODE"

            statusText =
                "GNSS OUTAGE DETECTED"

            outageStartTime =
                SystemClock.elapsedRealtime()

            lastDRUpdateTime =
                SystemClock.elapsedRealtime()

            estimatedLocation =
                Location(location)

            velocity =
                location.speed.toDouble()

            drRoute.clear()

            drRoute.add(
                LatLng(
                    location.latitude,
                    location.longitude
                )
            )

            updateCurrentMarker(
                location,
                true
            )

        } catch (e: Exception) {

            Toast.makeText(
                this,
                "GNSS outage simulation failed",
                Toast.LENGTH_SHORT
            ).show()
        }
    }


    // ============================================================
    // RESTORE GNSS
    // ============================================================

    fun recoverGNSS() {

        try {

            if (!navigationStarted) {
                return
            }

            val actual =
                latestLocation

            val estimated =
                estimatedLocation

            if (actual != null && estimated != null) {

                errorText =
                    String.format(
                        "%.2f m",
                        estimated.distanceTo(actual)
                    )
            }

            deadReckoningMode = false
            gnssAvailable = true
            outageSimulation = false

            modeText =
                "GNSS MODE"

            statusText =
                "GNSS SIGNAL RESTORED"

            if (actual != null) {

                updateGNSSLocation(
                    actual
                )
            }

        } catch (e: Exception) {

            statusText =
                "GNSS SIGNAL RESTORED"
        }
    }


    // ============================================================
    // DEAD RECKONING
    // ============================================================

    private fun updateDeadReckoning() {

        if (!navigationStarted) {
            return
        }

        if (!deadReckoningMode) {
            return
        }

        val estimated =
            estimatedLocation
                ?: return

        val now =
            SystemClock.elapsedRealtime()

        val dt =
            (now - lastDRUpdateTime) / 1000.0

        if (dt <= 0.0 || dt > 1.0) {

            lastDRUpdateTime =
                now

            return
        }

        lastDRUpdateTime =
            now

        // --------------------------------------------------------
        // ACCELERATION
        // --------------------------------------------------------

        val acceleration =
            sqrt(
                (
                        accelerationX * accelerationX +
                                accelerationY * accelerationY +
                                accelerationZ * accelerationZ
                        ).toDouble()
            )

        // --------------------------------------------------------
        // VELOCITY
        // --------------------------------------------------------

        velocity +=
            acceleration * dt

        if (velocity < 0.0) {
            velocity = 0.0
        }

        if (velocity > 40.0) {
            velocity = 40.0
        }

        // --------------------------------------------------------
        // DISTANCE
        // --------------------------------------------------------

        val distance =
            velocity * dt

        // --------------------------------------------------------
        // HEADING
        // --------------------------------------------------------

        val headingRad =
            Math.toRadians(
                heading.toDouble()
            )

        val north =
            distance * cos(headingRad)

        val east =
            distance * sin(headingRad)

        // --------------------------------------------------------
        // EARTH
        // --------------------------------------------------------

        val earthRadius =
            6378137.0

        val latitudeRad =
            Math.toRadians(
                estimated.latitude
            )

        val deltaLatitude =
            north / earthRadius

        val longitudeScale =
            cos(latitudeRad)

        if (abs(longitudeScale) < 0.000001) {
            return
        }

        val deltaLongitude =
            east /
                    (
                            earthRadius *
                                    longitudeScale
                            )

        estimated.latitude +=
            Math.toDegrees(
                deltaLatitude
            )

        estimated.longitude +=
            Math.toDegrees(
                deltaLongitude
            )

        estimatedLocation =
            estimated

        // --------------------------------------------------------
        // UI
        // --------------------------------------------------------

        latitudeText =
            String.format(
                "%.7f",
                estimated.latitude
            )

        longitudeText =
            String.format(
                "%.7f",
                estimated.longitude
            )

        speedText =
            String.format(
                "%.2f km/h",
                velocity * 3.6
            )

        modeText =
            "DEAD RECKONING MODE"

        val outageSeconds =
            (
                    now - outageStartTime
                    ) / 1000

        outageDurationText =
            "$outageSeconds s"

        // --------------------------------------------------------
        // ROUTE
        // --------------------------------------------------------

        drRoute.add(
            LatLng(
                estimated.latitude,
                estimated.longitude
            )
        )

        // Limit route size
        if (drRoute.size > 2000) {
            drRoute.removeAt(0)
        }

        // Update map only every 150 ms
        if (now - lastMapUpdateTime >= 150) {

            lastMapUpdateTime =
                now

            updateDRMap()
        }

        // --------------------------------------------------------
        // ERROR
        // --------------------------------------------------------

        latestLocation?.let {

            val error =
                estimated.distanceTo(it)

            errorText =
                String.format(
                    "%.2f m",
                    error
                )
        }

        checkReturnToStart()
    }


    // ============================================================
    // SENSOR CHANGE
    // ============================================================

    override fun onSensorChanged(
        event: SensorEvent?
    ) {

        if (event == null) {
            return
        }

        when (event.sensor.type) {

            Sensor.TYPE_LINEAR_ACCELERATION,
            Sensor.TYPE_ACCELEROMETER -> {

                accelerationX =
                    event.values[0]

                accelerationY =
                    event.values[1]

                accelerationZ =
                    event.values[2]
            }

            Sensor.TYPE_ROTATION_VECTOR -> {

                val rotationMatrix =
                    FloatArray(9)

                SensorManager
                    .getRotationMatrixFromVector(
                        rotationMatrix,
                        event.values
                    )

                val orientation =
                    FloatArray(3)

                SensorManager
                    .getOrientation(
                        rotationMatrix,
                        orientation
                    )

                var azimuth =
                    Math.toDegrees(
                        orientation[0].toDouble()
                    ).toFloat()

                if (azimuth < 0f) {
                    azimuth += 360f
                }

                heading =
                    azimuth

                headingText =
                    String.format(
                        "%.1f°",
                        heading
                    )
            }
        }

        if (deadReckoningMode) {
            updateDeadReckoning()
        }

        lastSensorTime =
            SystemClock.elapsedRealtime()
    }


    override fun onAccuracyChanged(
        sensor: Sensor?,
        accuracy: Int
    ) {
        // Not required
    }


    // ============================================================
    // START SENSORS
    // ============================================================

    private fun startSensors() {

        accelerometer?.let {

            sensorManager.registerListener(
                this,
                it,
                SensorManager.SENSOR_DELAY_GAME
            )
        }

        rotationSensor?.let {

            sensorManager.registerListener(
                this,
                it,
                SensorManager.SENSOR_DELAY_GAME
            )
        }
    }


    // ============================================================
    // STOP SENSORS
    // ============================================================

    private fun stopSensors() {

        sensorManager.unregisterListener(
            this
        )
    }


    // ============================================================
    // START LOCATION
    // ============================================================

    private fun startLocationUpdates() {

        if (locationUpdatesStarted) {
            return
        }

        if (!hasLocationPermission()) {
            return
        }

        try {

            val request =
                LocationRequest.Builder(
                    Priority.PRIORITY_HIGH_ACCURACY,
                    1000L
                )
                    .setMinUpdateIntervalMillis(
                        500L
                    )
                    .setWaitForAccurateLocation(
                        false
                    )
                    .build()

            if (
                ActivityCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) != PackageManager.PERMISSION_GRANTED &&
                ActivityCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }

            fusedLocationClient
                .requestLocationUpdates(
                    request,
                    locationCallback,
                    mainLooper
                )

            locationUpdatesStarted =
                true

            startSensors()

        } catch (e: Exception) {

            Toast.makeText(
                this,
                "Unable to start location",
                Toast.LENGTH_SHORT
            ).show()
        }
    }


    // ============================================================
    // STOP LOCATION
    // ============================================================

    private fun stopLocationUpdates() {

        if (!locationUpdatesStarted) {
            stopSensors()
            return
        }

        try {

            fusedLocationClient
                .removeLocationUpdates(
                    locationCallback
                )

        } catch (_: Exception) {
        }

        locationUpdatesStarted =
            false

        stopSensors()
    }


    // ============================================================
    // PERMISSION CHECK
    // ============================================================

    private fun hasLocationPermission(): Boolean {

        return ActivityCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||

                ActivityCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
    }


    // ============================================================
    // START MARKER
    // ============================================================

    private fun addStartMarker(
        location: Location
    ) {

        val map =
            googleMap
                ?: return

        startMarker?.remove()

        startMarker =
            map.addMarker(
                MarkerOptions()
                    .position(
                        LatLng(
                            location.latitude,
                            location.longitude
                        )
                    )
                    .title("START POINT")
                    .snippet(
                        "Navigation started here"
                    )
                    .icon(
                        BitmapDescriptorFactory
                            .defaultMarker(
                                BitmapDescriptorFactory
                                    .HUE_GREEN
                            )
                    )
            )
    }


    // ============================================================
    // END MARKER
    // ============================================================

    private fun addEndMarker(
        location: Location
    ) {

        val map =
            googleMap
                ?: return

        endMarker?.remove()

        endMarker =
            map.addMarker(
                MarkerOptions()
                    .position(
                        LatLng(
                            location.latitude,
                            location.longitude
                        )
                    )
                    .title("END POINT")
                    .snippet(
                        "Navigation ended here"
                    )
                    .icon(
                        BitmapDescriptorFactory
                            .defaultMarker(
                                BitmapDescriptorFactory
                                    .HUE_AZURE
                            )
                    )
            )
    }


    // ============================================================
    // CURRENT MARKER
    // ============================================================

    private fun updateCurrentMarker(
        location: Location,
        estimated: Boolean
    ) {

        val map =
            googleMap
                ?: return

        val position =
            LatLng(
                location.latitude,
                location.longitude
            )

        val markerColor =
            if (estimated) {
                BitmapDescriptorFactory
                    .HUE_ORANGE
            } else {
                BitmapDescriptorFactory
                    .HUE_RED
            }

        if (currentMarker != null) {

            currentMarker?.position =
                position

            currentMarker?.title =
                if (estimated) {
                    "DR ESTIMATED POSITION"
                } else {
                    "CURRENT GNSS POSITION"
                }

            return
        }

        currentMarker =
            map.addMarker(
                MarkerOptions()
                    .position(position)
                    .title(
                        if (estimated) {
                            "DR ESTIMATED POSITION"
                        } else {
                            "CURRENT GNSS POSITION"
                        }
                    )
                    .icon(
                        BitmapDescriptorFactory
                            .defaultMarker(
                                markerColor
                            )
                    )
            )
    }


    // ============================================================
    // ROUTE POINT
    // ============================================================

    private fun addRoutePoint(
        location: Location,
        isDR: Boolean
    ) {

        val point =
            LatLng(
                location.latitude,
                location.longitude
            )

        if (isDR) {
            drRoute.add(point)
        } else {
            gnssRoute.add(point)
        }

        redrawRoutes()
    }


    // ============================================================
    // DRAW ROUTES
    // ============================================================

    private fun redrawRoutes() {

        val map =
            googleMap
                ?: return

        // GNSS polyline
        if (gnssRoute.size >= 2) {

            if (gnssPolyline == null) {

                gnssPolyline =
                    map.addPolyline(
                        PolylineOptions()
                            .addAll(gnssRoute)
                            .color(
                                android.graphics.Color.BLUE
                            )
                            .width(8f)
                            .geodesic(true)
                    )

            } else {

                gnssPolyline?.points =
                    gnssRoute.toList()
            }

        } else {

            gnssPolyline?.remove()
            gnssPolyline = null
        }


        // DR polyline
        if (drRoute.size >= 2) {

            if (drPolyline == null) {

                drPolyline =
                    map.addPolyline(
                        PolylineOptions()
                            .addAll(drRoute)
                            .color(
                                android.graphics.Color.RED
                            )
                            .width(7f)
                            .geodesic(true)
                    )

            } else {

                drPolyline?.points =
                    drRoute.toList()
            }

        } else {

            drPolyline?.remove()
            drPolyline = null
        }
    }


    // ============================================================
    // UPDATE DR MAP
    // ============================================================

    private fun updateDRMap() {

        val estimated =
            estimatedLocation
                ?: return

        updateCurrentMarker(
            estimated,
            true
        )

        redrawRoutes()
    }


    // ============================================================
    // CLEAR MAP OBJECTS
    // ============================================================

    private fun clearMapObjects() {

        startMarker?.remove()
        endMarker?.remove()
        currentMarker?.remove()

        gnssPolyline?.remove()
        drPolyline?.remove()

        startMarker = null
        endMarker = null
        currentMarker = null

        gnssPolyline = null
        drPolyline = null
    }


    // ============================================================
    // RETURN TO START
    // ============================================================

    private fun checkReturnToStart() {

        if (!navigationStarted) {
            return
        }

        val start =
            startLocation
                ?: return

        val current =
            if (deadReckoningMode) {
                estimatedLocation
            } else {
                latestLocation
            }
                ?: return

        val distance =
            start.distanceTo(current)

        if (
            distance < 10f &&
            totalDistance > 20.0
        ) {

            returnedToStart =
                true

            statusText =
                "RETURNED TO STARTING POINT"
        }
    }


    // ============================================================
    // MAP CONNECTION
    // ============================================================

    fun connectGoogleMap(
        map: GoogleMap
    ) {

        googleMap =
            map

        map.uiSettings.apply {

            isZoomControlsEnabled =
                true

            isZoomGesturesEnabled =
                true

            isScrollGesturesEnabled =
                true

            isRotateGesturesEnabled =
                true

            isTiltGesturesEnabled =
                true

            isCompassEnabled =
                true

            isMyLocationButtonEnabled =
                false
        }

        if (hasLocationPermission()) {

            try {

                map.isMyLocationEnabled =
                    true

            } catch (_: SecurityException) {
                // Permission may change while app is running
            }
        }

        latestLocation?.let {

            map.moveCamera(
                CameraUpdateFactory.newLatLngZoom(
                    LatLng(
                        it.latitude,
                        it.longitude
                    ),
                    17f
                )
            )
        }

        redrawRoutes()

        startLocation?.let {
            addStartMarker(it)
        }

        val current =
            if (deadReckoningMode) {
                estimatedLocation
            } else {
                latestLocation
            }

        current?.let {

            updateCurrentMarker(
                it,
                deadReckoningMode
            )
        }
    }


    // ============================================================
    // ACTIVITY LIFECYCLE
    // ============================================================

    override fun onResume() {

        super.onResume()

        if (hasLocationPermission()) {
            startLocationUpdates()
        }
    }


    override fun onPause() {

        stopLocationUpdates()

        super.onPause()
    }


    override fun onDestroy() {

        stopLocationUpdates()

        googleMap = null

        super.onDestroy()
    }
}


// =================================================================
// COMPOSE APP
// =================================================================

@Composable
fun NavGuardAIApp(
    activity: MainActivity
) {

    val scrollState =
        rememberScrollState()

    Surface(
        modifier =
            Modifier.fillMaxSize(),

        color =
            Color(0xFFF4F7FA)
    ) {

        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(
                        scrollState
                    )
                    .padding(16.dp)
        ) {

            // ----------------------------------------------------
            // HEADER
            // ----------------------------------------------------

            Card(
                modifier =
                    Modifier.fillMaxWidth(),

                colors =
                    CardDefaults.cardColors(
                        containerColor =
                            Color(0xFF1455A0)
                    )
            ) {

                Column(
                    modifier =
                        Modifier.padding(20.dp)
                ) {

                    Text(
                        text =
                            "NAVGUARD AI",
                        color =
                            Color.White,
                        fontSize =
                            30.sp,
                        fontWeight =
                            FontWeight.Bold
                    )

                    Spacer(
                        modifier =
                            Modifier.height(5.dp)
                    )

                    Text(
                        text =
                            "Intelligent GNSS Dead Reckoning",
                        color =
                            Color.White,
                        fontSize =
                            19.sp
                    )

                    Spacer(
                        modifier =
                            Modifier.height(4.dp)
                    )

                    Text(
                        text =
                            "Seamless Navigation During GNSS Outages",
                        color =
                            Color.White,
                        fontSize =
                            14.sp
                    )
                }
            }


            Spacer(
                modifier =
                    Modifier.height(14.dp)
            )


            // ----------------------------------------------------
            // SYSTEM STATUS
            // ----------------------------------------------------

            StatusCard(
                gnssStatus =
                    if (activity.gnssAvailable) {
                        "GNSS AVAILABLE"
                    } else {
                        "GNSS OUTAGE"
                    },

                navigationStatus =
                    activity.statusText,

                mode =
                    activity.modeText
            )


            Spacer(
                modifier =
                    Modifier.height(14.dp)
            )


            // ----------------------------------------------------
            // MAP
            // ----------------------------------------------------

            NavigationMap(
                activity
            )


            Spacer(
                modifier =
                    Modifier.height(12.dp)
            )


            // ----------------------------------------------------
            // START STOP RESET
            // ----------------------------------------------------

            Row(
                modifier =
                    Modifier.fillMaxWidth(),

                horizontalArrangement =
                    Arrangement.spacedBy(8.dp)
            ) {

                Button(
                    modifier =
                        Modifier.weight(1f),

                    onClick = {
                        activity.startNavigation()
                    },

                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor =
                                Color(0xFF238B45)
                        )
                ) {

                    Text("START")
                }


                Button(
                    modifier =
                        Modifier.weight(1f),

                    onClick = {
                        activity.stopNavigation()
                    },

                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor =
                                Color(0xFFD62929)
                        )
                ) {

                    Text("STOP")
                }


                Button(
                    modifier =
                        Modifier.weight(1f),

                    onClick = {
                        activity.resetNavigation()
                    },

                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor =
                                Color(0xFF607D8B)
                        )
                ) {

                    Text("RESET")
                }
            }


            Spacer(
                modifier =
                    Modifier.height(10.dp)
            )


            // ----------------------------------------------------
            // GNSS OUTAGE CONTROLS
            // ----------------------------------------------------

            Row(
                modifier =
                    Modifier.fillMaxWidth(),

                horizontalArrangement =
                    Arrangement.spacedBy(8.dp)
            ) {

                Button(
                    modifier =
                        Modifier.weight(1f),

                    onClick = {
                        activity.simulateGNSSOutage()
                    },

                    enabled =
                        activity.navigationStarted &&
                                !activity.deadReckoningMode,

                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor =
                                Color(0xFFFF9800)
                        )
                ) {

                    Text(
                        "SIMULATE GNSS OUTAGE"
                    )
                }


                Button(
                    modifier =
                        Modifier.weight(1f),

                    onClick = {
                        activity.recoverGNSS()
                    },

                    enabled =
                        activity.navigationStarted &&
                                activity.deadReckoningMode,

                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor =
                                Color(0xFF1976D2)
                        )
                ) {

                    Text(
                        "RESTORE GNSS"
                    )
                }
            }


            Spacer(
                modifier =
                    Modifier.height(14.dp)
            )


            // ----------------------------------------------------
            // LIVE POSITION
            // ----------------------------------------------------

            InfoCard(
                title =
                    "LIVE POSITION"
            ) {

                InfoRow(
                    "Latitude",
                    activity.latitudeText
                )

                InfoRow(
                    "Longitude",
                    activity.longitudeText
                )

                InfoRow(
                    "Speed",
                    activity.speedText
                )

                InfoRow(
                    "Heading",
                    activity.headingText
                )

                InfoRow(
                    "Accuracy",
                    activity.accuracyText
                )
            }


            Spacer(
                modifier =
                    Modifier.height(12.dp)
            )


            // ----------------------------------------------------
            // DEAD RECKONING ANALYSIS
            // ----------------------------------------------------

            InfoCard(
                title =
                    "DEAD RECKONING ANALYSIS"
            ) {

                InfoRow(
                    "Operating Mode",
                    activity.modeText
                )

                InfoRow(
                    "Distance Travelled",
                    activity.distanceText
                )

                InfoRow(
                    "GNSS Outage Duration",
                    activity.outageDurationText
                )

                InfoRow(
                    "DR Position Error",
                    activity.errorText
                )
            }


            Spacer(
                modifier =
                    Modifier.height(12.dp)
            )


            // ----------------------------------------------------
            // SENSOR STATUS
            // ----------------------------------------------------

            InfoCard(
                title =
                    "IMU SENSOR STATUS"
            ) {

                InfoRow(
                    "Accelerometer",
                    "ACTIVE"
                )

                InfoRow(
                    "Gyroscope / Rotation",
                    "ACTIVE"
                )

                InfoRow(
                    "Position Estimation",
                    if (activity.deadReckoningMode) {
                        "IMU DEAD RECKONING"
                    } else {
                        "GNSS"
                    }
                )
            }


            Spacer(
                modifier =
                    Modifier.height(12.dp)
            )


            // ----------------------------------------------------
            // PROJECT DESCRIPTION
            // ----------------------------------------------------

            Card(
                modifier =
                    Modifier.fillMaxWidth(),

                colors =
                    CardDefaults.cardColors(
                        containerColor =
                            Color.White
                    )
            ) {

                Column(
                    modifier =
                        Modifier.padding(18.dp)
                ) {

                    Text(
                        text =
                            "NAVGUARD AI",
                        fontSize =
                            20.sp,
                        fontWeight =
                            FontWeight.Bold
                    )

                    Spacer(
                        modifier =
                            Modifier.height(8.dp)
                    )

                    Text(
                        text =
                            "GNSS provides the normal position. " +
                                    "When a GNSS outage occurs, " +
                                    "NavGuard switches to IMU-based " +
                                    "dead reckoning to estimate the " +
                                    "user's position. When GNSS is " +
                                    "restored, the system returns to " +
                                    "GNSS navigation.",

                        fontSize =
                            14.sp
                    )
                }
            }


            Spacer(
                modifier =
                    Modifier.height(20.dp)
            )
        }
    }
}


// =================================================================
// MAP COMPOSABLE
// =================================================================

@Composable
fun NavigationMap(
    activity: MainActivity
) {

    val context =
        LocalContext.current

    val lifecycleOwner =
        LocalLifecycleOwner.current

    val mapView =
        remember {

            NavGuardMapView(
                context
            ).apply {

                onCreate(null)
            }
        }


    DisposableEffect(
        lifecycleOwner
    ) {

        val observer =
            LifecycleEventObserver { _, event ->

                when (event) {

                    Lifecycle.Event.ON_START ->
                        mapView.onStart()

                    Lifecycle.Event.ON_RESUME ->
                        mapView.onResume()

                    Lifecycle.Event.ON_PAUSE ->
                        mapView.onPause()

                    Lifecycle.Event.ON_STOP ->
                        mapView.onStop()

                    Lifecycle.Event.ON_DESTROY ->
                        mapView.onDestroy()

                    else -> {}
                }
            }

        lifecycleOwner.lifecycle
            .addObserver(observer)

        onDispose {

            lifecycleOwner.lifecycle
                .removeObserver(observer)

            try {
                mapView.onPause()
                mapView.onStop()
                mapView.onDestroy()
            } catch (_: Exception) {
            }
        }
    }


    AndroidView(

        factory = {

            mapView.apply {

                getMapAsync { map ->

                    activity.connectGoogleMap(
                        map
                    )
                }
            }
        },

        modifier =
            Modifier
                .fillMaxWidth()
                .height(360.dp)
    )
}


// =================================================================
// STATUS CARD
// =================================================================

@Composable
fun StatusCard(
    gnssStatus: String,
    navigationStatus: String,
    mode: String
) {

    Card(
        modifier =
            Modifier.fillMaxWidth(),

        colors =
            CardDefaults.cardColors(
                containerColor =
                    Color.White
            )
    ) {

        Column(
            modifier =
                Modifier.padding(20.dp)
        ) {

            Text(
                text =
                    "SYSTEM STATUS",
                fontSize =
                    22.sp,
                fontWeight =
                    FontWeight.Bold
            )

            Spacer(
                modifier =
                    Modifier.height(14.dp)
            )

            InfoRow(
                "GNSS",
                gnssStatus
            )

            InfoRow(
                "Navigation",
                navigationStatus
            )

            InfoRow(
                "Operating Mode",
                mode
            )
        }
    }
}


// =================================================================
// INFO CARD
// =================================================================

@Composable
fun InfoCard(
    title: String,
    content: @Composable () -> Unit
) {

    Card(
        modifier =
            Modifier.fillMaxWidth(),

        colors =
            CardDefaults.cardColors(
                containerColor =
                    Color.White
            )
    ) {

        Column(
            modifier =
                Modifier.padding(20.dp)
        ) {

            Text(
                text =
                    title,
                fontSize =
                    22.sp,
                fontWeight =
                    FontWeight.Bold
            )

            Spacer(
                modifier =
                    Modifier.height(10.dp)
            )

            content()
        }
    }
}


// =================================================================
// INFO ROW
// =================================================================

@Composable
fun InfoRow(
    title: String,
    value: String
) {

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(
                    vertical = 7.dp
                ),

        horizontalArrangement =
            Arrangement.SpaceBetween
    ) {

        Text(
            text =
                title,
            fontSize =
                15.sp
        )

        Text(
            text =
                value,
            fontSize =
                15.sp,
            fontWeight =
                FontWeight.Bold
        )
    }
}