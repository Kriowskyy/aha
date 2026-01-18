package com.example.appsdas

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.appsdas.ui.theme.AppsdasTheme
import com.example.appsdas.navigation.Screen
import com.example.appsdas.screens.SensorsScreen
import com.example.appsdas.screens.LocationScreen
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Upload
import androidx.navigation.compose.rememberNavController
import androidx.navigation.compose.composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.NavGraph.Companion.findStartDestination
import com.example.appsdas.screens.DataUploadScreen
import com.example.appsdas.screens.LightSetupScreen

/**
 * Główna aktywność aplikacji służącej do zbierania danych z sensorów telefonu,
 * przesyłania ich do systemu Home Assistant oraz sterowania oświetleniem DALI.
 * 
 * Aplikacja składa się z czterech głównych ekranów:
 * - Sensors: Wyświetlanie i zarządzanie sensorami telefonu
 * - Location: Wyświetlanie lokalizacji GPS na mapie
 * - Light Setup: Kalibracja i sterowanie oświetleniem DALI
 * - Data Upload: Konfiguracja przesyłania danych do Home Assistant
 */
class MainActivity : ComponentActivity() {
    /**
     * Metoda wywoływana przy tworzeniu aktywności.
     * Inicjalizuje uprawnienia, uruchamia serwis w tle i konfiguruje interfejs użytkownika.
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Żądanie uprawnień dla Android 13+ (API 33+)
        // W nowszych wersjach Android wymagane jest osobne uprawnienie do powiadomień
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(
                arrayOf(
                    Manifest.permission.POST_NOTIFICATIONS, // Uprawnienie do wyświetlania powiadomień
                    Manifest.permission.ACCESS_FINE_LOCATION, // Dokładna lokalizacja GPS
                    Manifest.permission.ACCESS_COARSE_LOCATION // Przybliżona lokalizacja
                ),
                PERMISSIONS_REQUEST_CODE
            )
        } else {
            // Dla starszych wersji Android żądamy tylko uprawnienia do lokalizacji
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION),
                    LOCATION_PERMISSION_REQUEST_CODE
                )
            }
        }

        // Uruchomienie serwisu w tle (foreground service) do zbierania danych z sensorów
        // Serwis działa w tle nawet gdy aplikacja jest zminimalizowana
        startService(Intent(this, SensorService::class.java))

        // Włączenie trybu edge-to-edge (pełnoekranowy interfejs)
        enableEdgeToEdge()
        // Ustawienie zawartości interfejsu użytkownika używając Jetpack Compose
        setContent {
            AppsdasTheme {
                MainScreen()
            }
        }
    }

    /**
     * Metoda wywoływana przy niszczeniu aktywności.
     * Zatrzymuje serwis w tle, aby zwolnić zasoby systemowe.
     */
    override fun onDestroy() {
        super.onDestroy()
        // Zatrzymanie serwisu zbierającego dane z sensorów
        stopService(Intent(this, SensorService::class.java))
    }

    companion object {
        // Kody żądań uprawnień używane do identyfikacji odpowiedzi na żądania uprawnień
        const val LOCATION_PERMISSION_REQUEST_CODE = 1001
        const val PERMISSIONS_REQUEST_CODE = 1002
    }
}

/**
 * Główny ekran aplikacji z nawigacją między czterema ekranami funkcjonalnymi.
 * Używa dolnego paska nawigacyjnego (bottom navigation bar) do przełączania między ekranami.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen() {
    // Kontroler nawigacji zarządzający przejściami między ekranami
    val navController = rememberNavController()
    
    // Scaffold to główny kontener UI z paskiem nawigacyjnym na dole
    Scaffold(
        bottomBar = {
            // Dolny pasek nawigacyjny z czterema przyciskami
            NavigationBar {
                // Pobranie aktualnej trasy (ekranu) w stosie nawigacji
                val navBackStackEntry by navController.currentBackStackEntryAsState()
                val currentRoute = navBackStackEntry?.destination?.route

                // Przycisk nawigacyjny do ekranu sensorów
                NavigationBarItem(
                    icon = { Icon(Icons.Default.Sensors, contentDescription = "Sensors") },
                    label = { Text("Sensors") },
                    selected = currentRoute == Screen.Sensors.route,
                    onClick = {
                        // Nawigacja do ekranu sensorów z zachowaniem stanu
                        navController.navigate(Screen.Sensors.route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true // Zapisz stan ekranu
                            }
                            launchSingleTop = true // Użyj istniejącego ekranu jeśli jest już na stosie
                            restoreState = true // Przywróć zapisany stan
                        }
                    }
                )

                // Przycisk nawigacyjny do ekranu lokalizacji GPS
                NavigationBarItem(
                    icon = { Icon(Icons.Default.LocationOn, contentDescription = "Location") },
                    label = { Text("Location") },
                    selected = currentRoute == Screen.Location.route,
                    onClick = {
                        navController.navigate(Screen.Location.route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                )

                // Przycisk nawigacyjny do ekranu konfiguracji oświetlenia DALI
                NavigationBarItem(
                    icon = { Icon(Icons.Default.Lightbulb, contentDescription = "Light Setup") },
                    label = { Text("Light Setup") },
                    selected = currentRoute == Screen.LightSetup.route,
                    onClick = {
                        navController.navigate(Screen.LightSetup.route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                )

                // Przycisk nawigacyjny do ekranu konfiguracji przesyłania danych
                NavigationBarItem(
                    icon = { Icon(Icons.Default.Upload, contentDescription = "Data Upload") },
                    label = { Text("Upload") },
                    selected = currentRoute == Screen.DataUpload.route,
                    onClick = {
                        navController.navigate(Screen.DataUpload.route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                )
            }
        }
    ) { padding ->
        // Host nawigacji - kontener dla wszystkich ekranów
        NavHost(
            navController = navController,
            startDestination = Screen.Sensors.route, // Ekran startowy to ekran sensorów
            modifier = Modifier.padding(padding)
        ) {
            // Definicje wszystkich ekranów w aplikacji
            composable(Screen.Sensors.route) { SensorsScreen() }
            composable(Screen.Location.route) { LocationScreen() }
            composable(Screen.LightSetup.route) { LightSetupScreen() }
            composable(Screen.DataUpload.route) { DataUploadScreen() }
        }
    }
}

/**
 * Klasa danych reprezentująca odczyt z sensora.
 * Zawiera referencję do sensora oraz wartości pomiarowe (zwykle X, Y, Z).
 * 
 * @param sensor Referencja do obiektu sensora Android
 * @param values Trójka wartości (X, Y, Z) z sensora. Dla sensora światła tylko pierwsza wartość jest używana.
 */
data class SensorData(
    val sensor: Sensor,
    val values: Triple<Float, Float, Float> = Triple(0f, 0f, 0f)
)

/**
 * Klasa danych reprezentująca lokalizację GPS telefonu.
 * 
 * @param latitude Szerokość geograficzna w stopniach
 * @param longitude Długość geograficzna w stopniach
 * @param accuracy Dokładność pomiaru w metrach
 */
data class LocationData(
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val accuracy: Float = 0f
)

/**
 * Funkcja pomocnicza zwracająca czytelną nazwę typu sensora.
 * 
 * @param type Typ sensora (stała z klasy Sensor)
 * @return Nazwa sensora w języku angielskim
 */
fun getSensorTypeName(type: Int): String = when (type) {
    Sensor.TYPE_ACCELEROMETER -> "Accelerometer" // Akcelerometr - mierzy przyspieszenie
    Sensor.TYPE_GYROSCOPE -> "Gyroscope" // Żyroskop - mierzy prędkość kątową
    Sensor.TYPE_MAGNETIC_FIELD -> "Magnetometer" // Magnetometr - mierzy pole magnetyczne
    Sensor.TYPE_LIGHT -> "Light Sensor" // Sensor światła - mierzy natężenie oświetlenia
    -1 -> "GPS Location" // Niestandardowy typ dla lokalizacji GPS
    else -> "Unknown Sensor" // Nieznany typ sensora
}

/**
 * Komponent UI wyświetlający kartę sensora z możliwością włączenia/wyłączenia monitorowania.
 * 
 * @param sensor Obiekt sensora do wyświetlenia
 * @param isSelected Czy sensor jest aktualnie monitorowany
 * @param sensorData Aktualne wartości odczytane z sensora (null jeśli nie monitorowany)
 * @param onSelectionChanged Callback wywoływany przy zmianie stanu przełącznika
 */
@Composable
fun SensorCard(
    sensor: Sensor,
    isSelected: Boolean,
    sensorData: SensorData?,
    onSelectionChanged: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            // Górny wiersz z informacjami o sensorze i przełącznikiem
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Kolumna z informacjami o sensorze
                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    // Nazwa typu sensora (np. "Accelerometer")
                    Text(
                        text = getSensorTypeName(sensor.type),
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    // Nazwa producenta sensora
                    Text(
                        text = sensor.name,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    // Opis jednostek pomiarowych dla danego typu sensora
                    Text(
                        text = when (sensor.type) {
                            Sensor.TYPE_ACCELEROMETER -> "Measures acceleration force (m/s²)" // Mierzy siłę przyspieszenia
                            Sensor.TYPE_GYROSCOPE -> "Measures angular speed (rad/s)" // Mierzy prędkość kątową
                            Sensor.TYPE_MAGNETIC_FIELD -> "Measures magnetic field (µT)" // Mierzy pole magnetyczne
                            Sensor.TYPE_LIGHT -> "Measures ambient light (lx)" // Mierzy natężenie światła
                            else -> "Power: ${sensor.power} mA" // Pobór mocy sensora
                        },
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                // Przełącznik do włączania/wyłączania monitorowania sensora
                Switch(
                    checked = isSelected,
                    onCheckedChange = onSelectionChanged
                )
            }

            // Sekcja wyświetlająca aktualne wartości sensora (tylko gdy sensor jest włączony)
            if (isSelected && sensorData != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(8.dp)
                    ) {
                        Text(
                            text = "Current Values:",
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp
                        )
                        // Wyświetlanie wartości w zależności od typu sensora
                        when (sensor.type) {
                            Sensor.TYPE_LIGHT -> {
                                // Dla sensora światła wyświetlamy tylko jedną wartość (natężenie w luxach)
                                Text("Illuminance: %.1f lx".format(sensorData.values.first))
                            }
                            else -> {
                                // Dla pozostałych sensorów wyświetlamy wartości X, Y, Z
                                Text("X: %.4f ${getSensorUnit(sensor.type)}".format(sensorData.values.first))
                                Text("Y: %.4f ${getSensorUnit(sensor.type)}".format(sensorData.values.second))
                                Text("Z: %.4f ${getSensorUnit(sensor.type)}".format(sensorData.values.third))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Komponent UI wyświetlający kartę z informacjami o lokalizacji GPS.
 * 
 * @param isEnabled Czy monitoring GPS jest włączony
 * @param locationData Aktualne dane lokalizacji (szerokość, długość, dokładność)
 * @param onEnableChanged Callback wywoływany przy zmianie stanu przełącznika GPS
 */
@Composable
fun GpsCard(
    isEnabled: Boolean,
    locationData: LocationData,
    onEnableChanged: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            // Górny wiersz z tytułem i przełącznikiem
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "GPS Location",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Text(
                        text = "Device location data",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                // Przełącznik do włączania/wyłączania monitorowania GPS
                Switch(
                    checked = isEnabled,
                    onCheckedChange = onEnableChanged
                )
            }

            // Sekcja wyświetlająca aktualne dane lokalizacji (tylko gdy GPS jest włączony)
            if (isEnabled) {
                Spacer(modifier = Modifier.height(8.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(8.dp)
                    ) {
                        Text(
                            text = "Current Location:",
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp
                        )
                        // Wyświetlanie współrzędnych geograficznych z dokładnością do 6 miejsc po przecinku
                        Text("Latitude: %.6f°".format(locationData.latitude)) // Szerokość geograficzna
                        Text("Longitude: %.6f°".format(locationData.longitude)) // Długość geograficzna
                        Text("Accuracy: %.1f meters".format(locationData.accuracy)) // Dokładność w metrach
                    }
                }
            }
        }
    }
}

/**
 * Funkcja pomocnicza zwracająca jednostkę miary dla danego typu sensora.
 * 
 * @param sensorType Typ sensora (stała z klasy Sensor)
 * @return Jednostka miary jako string (np. "m/s²", "rad/s", "µT", "lx")
 */
fun getSensorUnit(sensorType: Int): String = when (sensorType) {
    Sensor.TYPE_ACCELEROMETER -> "m/s²" // Metry na sekundę kwadrat (przyspieszenie)
    Sensor.TYPE_GYROSCOPE -> "rad/s" // Radiany na sekundę (prędkość kątowa)
    Sensor.TYPE_MAGNETIC_FIELD -> "µT" // Mikrotesle (indukcja magnetyczna)
    Sensor.TYPE_LIGHT -> "lx" // Luksy (natężenie oświetlenia)
    else -> "" // Brak jednostki dla nieznanego sensora
}