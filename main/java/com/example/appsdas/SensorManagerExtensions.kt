package com.example.appsdas

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.hardware.SensorManager
import android.os.IBinder
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.flow.StateFlow

/**
 * Plik zawierający rozszerzenia i funkcje pomocnicze do zarządzania sensorami
 * oraz komunikacji z SensorService.
 * 
 * Zawiera również globalny stan monitorowania sensorów i GPS.
 */

// Zbiór typów sensorów, które są aktualnie monitorowane
private var monitoredSensors = mutableSetOf<Int>()
// Flaga wskazująca czy GPS jest włączony
private var isGpsEnabled = false
// Referencja do powiązanego serwisu (używana w starszym kodzie)
private var boundService: SensorService? = null

/**
 * Połączenie z serwisem używane do powiązania (binding) aktywności z serwisem.
 * Pozwala aktywności na bezpośredni dostęp do instancji SensorService.
 */
private val serviceConnection = object : ServiceConnection {
    override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
        boundService = (service as? SensorService.LocalBinder)?.getService()
    }

    override fun onServiceDisconnected(name: ComponentName?) {
        boundService = null
    }
}

/**
 * Funkcja Composable, która pamięta (remember) instancję SensorService
 * i automatycznie wiąże się z serwisem oraz zwalnia połączenie przy zniszczeniu.
 * 
 * @param context Kontekst aplikacji
 * @return Instancja SensorService lub null jeśli nie można się połączyć
 */
@Composable
private fun rememberSensorService(context: Context): SensorService? {
    var service by remember { mutableStateOf<SensorService?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current

    // DisposableEffect zapewnia, że połączenie zostanie zwolnione przy zniszczeniu komponentu
    DisposableEffect(lifecycleOwner) {
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                service = (binder as? SensorService.LocalBinder)?.getService()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
            }
        }

        // Powiązanie z serwisem
        val intent = Intent(context, SensorService::class.java)
        context.bindService(intent, connection, Context.BIND_AUTO_CREATE)

        // Zwolnienie połączenia przy zniszczeniu
        onDispose {
            try {
                context.unbindService(connection)
            } catch (e: IllegalArgumentException) {
                // Serwis może nie być powiązany
            }
        }
    }

    return service
}

/**
 * Funkcja pomocnicza do obserwowania StateFlow z serwisu w komponencie Composable.
 * 
 * @param flow StateFlow do obserwowania (może być null)
 * @param initialValue Wartość początkowa jeśli flow jest null
 * @return State zawierający aktualną wartość z flow
 */
@Composable
private fun <T> rememberServiceFlow(
    flow: StateFlow<T>?,
    initialValue: T
): State<T> {
    return flow?.collectAsState(initial = initialValue) ?: remember { mutableStateOf(initialValue) }
}

/**
 * Rozszerzenie SensorManager sprawdzające czy konkretny sensor jest monitorowany.
 * 
 * @param sensorType Typ sensora do sprawdzenia
 * @return true jeśli sensor jest monitorowany, false w przeciwnym razie
 */
fun SensorManager.isMonitoring(sensorType: Int): Boolean {
    return monitoredSensors.contains(sensorType)
}

/**
 * Rozszerzenie SensorManager sprawdzające czy GPS jest monitorowany.
 * 
 * @return true jeśli GPS jest włączony, false w przeciwnym razie
 */
fun SensorManager.isGpsMonitoring(): Boolean {
    return isGpsEnabled
}

/**
 * Funkcja Composable pobierająca aktualne dane z konkretnego sensora.
 * Automatycznie aktualizuje się gdy dane się zmieniają (dzięki StateFlow).
 * 
 * @param sensorType Typ sensora
 * @return SensorData z aktualnymi wartościami lub null jeśli sensor nie jest monitorowany
 */
@Composable
fun SensorManager.getSensorData(sensorType: Int): SensorData? {
    val context = LocalContext.current
    val service = rememberSensorService(context)
    // Obserwowanie zmian danych z sensorów w czasie rzeczywistym
    val sensorDataMap by rememberServiceFlow(
        service?.sensorData,
        emptyMap()
    )
    return sensorDataMap[sensorType]
}

/**
 * Funkcja Composable pobierająca aktualne dane lokalizacji GPS.
 * Automatycznie aktualizuje się gdy lokalizacja się zmienia.
 * 
 * @return LocationData z aktualną lokalizacją
 */
@Composable
fun SensorManager.getLocationData(): LocationData {
    val context = LocalContext.current
    val service = rememberSensorService(context)
    // Obserwowanie zmian lokalizacji w czasie rzeczywistym
    val locationData by rememberServiceFlow(
        service?.locationData,
        LocationData()
    )
    return locationData
}

/**
 * Aktualizuje globalny stan monitorowania sensora.
 * 
 * @param sensorType Typ sensora
 * @param isMonitoring Czy sensor jest monitorowany
 */
fun updateMonitoringState(sensorType: Int, isMonitoring: Boolean) {
    if (isMonitoring) {
        monitoredSensors.add(sensorType)
    } else {
        monitoredSensors.remove(sensorType)
    }
}

/**
 * Sprawdza czy konkretny sensor jest monitorowany.
 * 
 * @param sensorType Typ sensora
 * @return true jeśli sensor jest monitorowany
 */
fun isMonitoringSensor(sensorType: Int): Boolean {
    return monitoredSensors.contains(sensorType)
}

/**
 * Aktualizuje globalny stan monitorowania GPS.
 * 
 * @param isMonitoring Czy GPS jest włączony
 */
fun updateGpsState(isMonitoring: Boolean) {
    isGpsEnabled = isMonitoring
} 

/**
 * Sprawdza czy GPS jest monitorowany.
 * 
 * @return true jeśli GPS jest włączony
 */
fun isGpsMonitoringEnabled(): Boolean {
    return isGpsEnabled
}