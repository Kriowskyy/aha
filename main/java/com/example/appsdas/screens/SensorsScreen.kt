package com.example.appsdas.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import com.example.appsdas.*

/**
 * Ekran wyświetlający listę dostępnych sensorów telefonu.
 * Użytkownik może włączać/wyłączać monitorowanie każdego sensora osobno.
 * 
 * Dla każdego włączonego sensora wyświetlane są aktualne wartości odczytów
 * (X, Y, Z dla większości sensorów, lub natężenie światła dla sensora światła).
 */
@Composable
fun SensorsScreen() {
    val context = LocalContext.current
    // Pobranie SensorManager do dostępu do sensorów sprzętowych
    val sensorManager = remember { context.getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    
    // Lista dostępnych sensorów w telefonie
    // Filtrujemy null - niektóre telefony mogą nie mieć wszystkich sensorów
    val availableSensors = remember { 
        listOf(
            sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER), // Akcelerometr
            sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE), // Żyroskop
            sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD), // Magnetometr
            sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT) // Sensor światła
        ).filterNotNull() // Usunięcie null (sensory niedostępne w telefonie)
    }

    /**
     * Funkcja włączająca/wyłączająca monitorowanie sensora.
     * Wysyła Intent do SensorService z odpowiednią akcją.
     * 
     * @param sensor Sensor do włączenia/wyłączenia
     * @param enabled true = włącz monitorowanie, false = wyłącz
     */
    fun toggleSensorMonitoring(sensor: Sensor, enabled: Boolean) {
        val intent = Intent(context, SensorService::class.java).apply {
            action = if (enabled) {
                SensorService.ACTION_START_MONITORING // Rozpoczęcie monitorowania
            } else {
                SensorService.ACTION_STOP_MONITORING // Zatrzymanie monitorowania
            }
            putExtra(SensorService.EXTRA_SENSOR_TYPE, sensor.type) // Przekazanie typu sensora
        }
        context.startService(intent) // Wysłanie polecenia do serwisu
        updateMonitoringState(sensor.type, enabled) // Aktualizacja globalnego stanu
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(
            text = "Available Sensors",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 16.dp)
        )

        LazyColumn(
            modifier = Modifier.weight(1f)
        ) {
            items(availableSensors) { sensor ->
                SensorCard(
                    sensor = sensor,
                    isSelected = sensorManager.isMonitoring(sensor.type),
                    sensorData = sensorManager.getSensorData(sensor.type),
                    onSelectionChanged = { checked ->
                        toggleSensorMonitoring(sensor, checked)
                    }
                )
            }
        }
    }
} 