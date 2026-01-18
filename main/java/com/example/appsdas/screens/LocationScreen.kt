package com.example.appsdas.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.SensorManager
import android.location.LocationManager
import androidx.core.content.ContextCompat
import com.example.appsdas.*
import androidx.compose.ui.viewinterop.AndroidView
import org.osmdroid.views.MapView
import org.osmdroid.util.GeoPoint
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import kotlinx.coroutines.delay
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment

/**
 * Ekran wyświetlający lokalizację GPS telefonu na mapie OpenStreetMap.
 * 
 * Funkcjonalność:
 * - Wyświetla mapę z markerem aktualnej lokalizacji
 * - Automatycznie aktualizuje pozycję markera gdy lokalizacja się zmienia
 * - Sprawdza uprawnienia i status GPS
 * - Umożliwia włączenie/wyłączenie monitorowania GPS
 * - Przycisk do wycentrowania mapy na aktualnej lokalizacji
 */
@Composable
fun LocationScreen() {
    val context = LocalContext.current
    val sensorManager = remember { context.getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    val locationManager = remember { context.getSystemService(Context.LOCATION_SERVICE) as LocationManager }
    
    // Konfiguracja OpenStreetMap (OSM) - biblioteka do wyświetlania map
    Configuration.getInstance().load(context, context.getSharedPreferences("osm_prefs", Context.MODE_PRIVATE))
    
    // Sprawdzenie czy aplikacja ma uprawnienie do lokalizacji
    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    // Sprawdzenie czy GPS jest włączony w ustawieniach systemowych
    var isGpsEnabled by remember {
        mutableStateOf(locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER))
    }

    // Komponenty mapy OSM
    val mapView = remember { MapView(context) } // Widok mapy
    val locationMarker = remember { Marker(mapView) } // Marker pokazujący aktualną lokalizację
    val myLocationOverlay = remember { 
        // Overlay automatycznie pokazujący lokalizację użytkownika
        MyLocationNewOverlay(mapView).apply {
            enableMyLocation() // Włączenie wyświetlania lokalizacji
            enableFollowLocation() // Automatyczne śledzenie lokalizacji
        }
    }

    // Obsługa cyklu życia mapy (resume/pause) dla oszczędności zasobów
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    mapView.onResume() // Wznowienie mapy gdy ekran jest widoczny
                    myLocationOverlay.enableMyLocation()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    mapView.onPause() // Wstrzymanie mapy gdy ekran jest ukryty
                    myLocationOverlay.disableMyLocation()
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            myLocationOverlay.disableMyLocation()
        }
    }

    /**
     * Włącza/wyłącza monitorowanie GPS przez SensorService.
     * 
     * @param enabled true = rozpocznij monitorowanie, false = zatrzymaj
     */
    fun toggleGpsMonitoring(enabled: Boolean) {
        // Sprawdzenie czy są wymagane uprawnienia i czy GPS jest włączony
        if (!hasLocationPermission || !isGpsEnabled) {
            return
        }
        
        val intent = Intent(context, SensorService::class.java).apply {
            action = if (enabled) {
                SensorService.ACTION_START_GPS
            } else {
                SensorService.ACTION_STOP_GPS
            }
        }
        context.startService(intent)
        updateGpsState(enabled)
    }

    // Pobranie aktualnych danych lokalizacji z SensorService
    val locationData = sensorManager.getLocationData()

    // Automatyczna aktualizacja mapy gdy lokalizacja się zmienia
    LaunchedEffect(locationData) {
        if (locationData.latitude != 0.0 && locationData.longitude != 0.0) {
            val geoPoint = GeoPoint(locationData.latitude, locationData.longitude)
            
            // Update marker position
            locationMarker.apply {
                position = geoPoint
                title = "Current Location"
                snippet = "Accuracy: ${locationData.accuracy} meters"
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            }

            // Ensure marker is added to map
            if (!mapView.overlays.contains(locationMarker)) {
                mapView.overlays.add(locationMarker)
            }

            // Update map center
            mapView.controller.apply {
                setZoom(18.0)
                setCenter(geoPoint)
            }
            mapView.invalidate()
        }
    }

    // Sprawdzanie statusu GPS co sekundę (w przypadku gdy użytkownik włączy/wyłączy GPS w ustawieniach)
    LaunchedEffect(Unit) {
        while(true) {
            val newGpsState = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
            if (isGpsEnabled != newGpsState) {
                isGpsEnabled = newGpsState
                // Automatyczne włączenie monitorowania jeśli GPS został włączony i są uprawnienia
                if (isGpsEnabled && hasLocationPermission) {
                    toggleGpsMonitoring(true)
                }
            }
            delay(1000) // Sprawdzanie co sekundę
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(
            text = "GPS Location",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 16.dp)
        )

        if (!hasLocationPermission) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Text(
                    text = "Location permission is required",
                    modifier = Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        } else if (!isGpsEnabled) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Text(
                    text = "GPS is disabled. Please enable it in system settings",
                    modifier = Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        } else {
            // Map Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp)
                    .padding(bottom = 16.dp)
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    AndroidView(
                        factory = { mapView.apply {
                            setTileSource(TileSourceFactory.MAPNIK)
                            setMultiTouchControls(true)
                            controller.setZoom(18.0)
                            overlays.add(myLocationOverlay)
                        }},
                        modifier = Modifier.fillMaxSize()
                    )
                    
                    // Recenter button
                    FloatingActionButton(
                        onClick = {
                            if (locationData.latitude != 0.0 && locationData.longitude != 0.0) {
                                val geoPoint = GeoPoint(locationData.latitude, locationData.longitude)
                                mapView.controller.animateTo(geoPoint)
                            }
                        },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MyLocation,
                            contentDescription = "Recenter map"
                        )
                    }
                }
            }

            // GPS Data Card
            GpsCard(
                isEnabled = sensorManager.isGpsMonitoring(),
                locationData = locationData,
                onEnableChanged = { checked ->
                    toggleGpsMonitoring(checked)
                }
            )
        }
    }
} 