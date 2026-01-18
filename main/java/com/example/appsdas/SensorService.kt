package com.example.appsdas

import android.app.*
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.LocationListener
import android.location.LocationManager
import android.os.Binder
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.gson.Gson
import java.io.IOException
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Serwis w tle (foreground service) odpowiedzialny za:
 * 1. Zbieranie danych z sensorów telefonu (akcelerometr, żyroskop, magnetometr, światło)
 * 2. Zbieranie danych z GPS
 * 3. Przesyłanie zebranych danych do systemu Home Assistant przez REST API
 * 
 * Serwis działa w tle nawet gdy aplikacja jest zminimalizowana, dzięki czemu
 * dane są zbierane i przesyłane w sposób ciągły.
 */
class SensorService : Service() {
    // Menedżer sensorów Android do dostępu do sensorów sprzętowych
    private lateinit var sensorManager: SensorManager
    // Menedżer lokalizacji do odczytu danych GPS
    private lateinit var locationManager: LocationManager
    
    // Mapa przechowująca aktualne dane z wszystkich aktywnych sensorów
    // Klucz: typ sensora (Int), Wartość: dane sensora (SensorData)
    private val _sensorDataMap = MutableStateFlow<Map<Int, SensorData>>(emptyMap())
    // Aktualne dane lokalizacji GPS
    private val _locationData = MutableStateFlow(LocationData())

    // Flaga wskazująca czy osobny listener dla sensora światła jest aktywny
    // Sensor światła wymaga specjalnej obsługi z powolnym odświeżaniem (20 sekund)
    private var lightListenerActive = false
    // Osobny listener dla sensora światła z wolnym odświeżaniem
    // Używany gdy sensor światła jest monitorowany osobno (np. podczas kalibracji)
    private val lightEventListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type == Sensor.TYPE_LIGHT) {
                // Aktualizacja danych sensora światła (tylko pierwsza wartość jest używana)
                _sensorDataMap.value = _sensorDataMap.value + (Sensor.TYPE_LIGHT to SensorData(
                    event.sensor,
                    Triple(event.values[0], 0f, 0f)
                ))
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }
    
    // Publiczne StateFlow dostępne dla innych komponentów (np. UI)
    // Pozwala na obserwowanie zmian danych z sensorów w czasie rzeczywistym
    val sensorData: StateFlow<Map<Int, SensorData>> = _sensorDataMap
    val locationData: StateFlow<LocationData> = _locationData


    // Binder używany do powiązania serwisu z aktywnością (binding service)
    private val binder = LocalBinder()

    /**
     * Klasa wewnętrzna umożliwiająca powiązanie serwisu z aktywnością.
     * Pozwala aktywności na bezpośredni dostęp do instancji serwisu.
     */
    inner class LocalBinder : Binder() {
        fun getService(): SensorService = this@SensorService
    }

    /**
     * Główny listener dla wszystkich sensorów (oprócz światła gdy używany jest osobny listener).
     * Wywoływany za każdym razem gdy sensor zgłasza nowe dane.
     */
    private val sensorEventListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            when (event.sensor.type) {
                Sensor.TYPE_LIGHT -> {
                    // Dla sensora światła zapisujemy tylko pierwszą wartość (natężenie w luxach)
                    _sensorDataMap.value = _sensorDataMap.value + (event.sensor.type to SensorData(
                        event.sensor,
                        Triple(event.values[0], 0f, 0f)
                    ))
                }
                else -> {
                    // Dla pozostałych sensorów (akcelerometr, żyroskop, magnetometr)
                    // zapisujemy wartości X, Y, Z (jeśli dostępne)
                    if (event.values.size >= 3) {
                        _sensorDataMap.value = _sensorDataMap.value + (event.sensor.type to SensorData(
                            event.sensor,
                            Triple(event.values[0], event.values[1], event.values[2])
                        ))
                    }
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    /**
     * Listener lokalizacji GPS wywoływany za każdym razem gdy system zgłasza nową lokalizację.
     * Aktualizuje dane lokalizacji w StateFlow, które są następnie obserwowane przez UI.
     */
    private val locationListener = LocationListener { location ->
        _locationData.value = LocationData(
            latitude = location.latitude,
            longitude = location.longitude,
            accuracy = location.accuracy
        )
    }

    // Flaga wskazująca czy dane są aktualnie przesyłane do Home Assistant
    private var isUploading = false
    // URL serwera Home Assistant (np. "http://192.168.1.100:8123")
    private var serverUrl = ""
    // Token autoryzacyjny do API Home Assistant (format: "Bearer <token>")
    private var haToken = ""
    // Lista domyślnych typów sensorów, które są automatycznie włączane podczas przesyłania danych
    private val defaultSensorTypes = listOf(
        Sensor.TYPE_ACCELEROMETER, // Akcelerometr
        Sensor.TYPE_GYROSCOPE, // Żyroskop
        Sensor.TYPE_MAGNETIC_FIELD, // Magnetometr
        Sensor.TYPE_LIGHT // Sensor światła
    )
    /**
     * Rejestruje listener dla sensora z odpowiednim opóźnieniem odświeżania.
     * 
     * @param sensor Obiekt sensora do zarejestrowania
     * @param sensorType Typ sensora (stała z klasy Sensor)
     * 
     * Sensor światła ma specjalne traktowanie - używa wolnego odświeżania (20 sekund)
     * aby oszczędzać baterię, ponieważ natężenie światła zmienia się powoli.
     */
    private fun registerSensor(sensor: Sensor, sensorType: Int) {
        if (sensorType == Sensor.TYPE_LIGHT) {
            // Sensor światła: odświeżanie co 20 sekund (20_000 ms) dla oszczędności baterii
            sensorManager.registerListener(
                sensorEventListener,
                sensor,
                20_000, // Opóźnienie w milisekundach
                0 // Maksymalne opóźnienie (0 = brak)
            )
        } else {
            // Pozostałe sensory: normalne opóźnienie (około 200ms)
            sensorManager.registerListener(
                sensorEventListener,
                sensor,
                SensorManager.SENSOR_DELAY_NORMAL
            )
        }
    }

    /**
     * Metoda wywoływana przy tworzeniu serwisu.
     * Inicjalizuje menedżerów sensorów i lokalizacji oraz uruchamia serwis jako foreground service
     * (serwis w tle z widocznym powiadomieniem).
     */
    override fun onCreate() {
        super.onCreate()
        // Pobranie systemowych serwisów Android
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        
        // Utworzenie powiadomienia wymaganego dla foreground service
        // Foreground service musi mieć widoczne powiadomienie, aby działać w tle
        val notification = createNotification()
        try {
            // Uruchomienie serwisu jako foreground service z powiadomieniem
            startForeground(NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * Metoda wywoływana gdy serwis otrzymuje polecenie (Intent).
     * Obsługuje różne akcje: start/stop monitorowania sensorów, GPS, przesyłanie danych.
     * 
     * @param intent Intent zawierający akcję do wykonania i opcjonalne parametry
     * @param flags Flagi startu serwisu
     * @param startId Unikalny identyfikator żądania startu
     * @return START_STICKY - serwis zostanie automatycznie ponownie uruchomiony po zabiciu przez system
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            // Jeśli intent jest null, tylko odświeżamy powiadomienie
            val notification = createNotification()
            startForeground(NOTIFICATION_ID, notification)
        } else {
            // Obsługa różnych akcji na podstawie action w Intent
            when (intent.action) {
                ACTION_START_MONITORING -> {
                    // Rozpoczęcie monitorowania konkretnego sensora
                    val sensorType = intent.getIntExtra(EXTRA_SENSOR_TYPE, -1)
                    if (sensorType != -1) {
                        val sensor = sensorManager.getDefaultSensor(sensorType)
                        sensor?.let {
                            registerSensor(it, sensorType)
                        }
                    }
                }
                ACTION_STOP_MONITORING -> {
                    // Zatrzymanie monitorowania konkretnego sensora
                    val sensorType = intent.getIntExtra(EXTRA_SENSOR_TYPE, -1)
                    if (sensorType != -1) {
                        stopMonitoringSensor(sensorType)
                    }
                }
                ACTION_START_GPS -> startGpsMonitoring() // Rozpoczęcie monitorowania GPS
                ACTION_STOP_GPS -> stopGpsMonitoring() // Zatrzymanie monitorowania GPS
                ACTION_START_UPLOAD -> {
                    // Rozpoczęcie przesyłania danych do Home Assistant
                    // Pobranie URL serwera i tokenu z Intent
                    serverUrl = intent.getStringExtra(EXTRA_SERVER_URL) ?: return START_STICKY
                    haToken = intent.getStringExtra(EXTRA_HA_TOKEN) ?: return START_STICKY
                    startDataUpload()
                }
                ACTION_STOP_UPLOAD -> stopDataUpload() // Zatrzymanie przesyłania danych
            }
        }
        // START_STICKY oznacza, że serwis zostanie automatycznie ponownie uruchomiony
        // jeśli zostanie zabity przez system z powodu braku pamięci
        return START_STICKY
    }

    /**
     * Rozpoczyna monitorowanie konkretnego sensora.
     * 
     * @param sensorType Typ sensora do monitorowania (stała z klasy Sensor)
     * 
     * Sensor światła ma specjalną obsługę z osobnym listenerem i wolnym odświeżaniem.
     */
    private fun startMonitoringSensor(sensorType: Int) {
        sensorManager.getDefaultSensor(sensorType)?.let { sensor ->
            if (sensorType == Sensor.TYPE_LIGHT) {
                // Dla sensora światła używamy osobnego listenera z wolnym odświeżaniem
                if (!lightListenerActive) {
                    sensorManager.registerListener(
                        lightEventListener,
                        sensor,
                        20_000, // 20 sekund opóźnienia dla oszczędności baterii
                        0
                    )
                    lightListenerActive = true
                }
            } else {
                // Dla pozostałych sensorów używamy standardowego listenera
                registerSensor(sensor, sensorType)
            }
        }
    }

    /**
     * Zatrzymuje monitorowanie konkretnego sensora i usuwa jego dane z mapy.
     * 
     * @param sensorType Typ sensora do zatrzymania monitorowania
     */
    private fun stopMonitoringSensor(sensorType: Int) {
        sensorManager.getDefaultSensor(sensorType)?.let { sensor ->
            if (sensorType == Sensor.TYPE_LIGHT) {
                // Wyrejestrowanie osobnego listenera dla sensora światła
                if (lightListenerActive) {
                    sensorManager.unregisterListener(lightEventListener, sensor)
                    lightListenerActive = false
                }
                // Usunięcie danych sensora światła z mapy
                _sensorDataMap.value = _sensorDataMap.value - sensorType
            } else {
                // Wyrejestrowanie standardowego listenera
                sensorManager.unregisterListener(sensorEventListener, sensor)
                // Usunięcie danych sensora z mapy
                _sensorDataMap.value = _sensorDataMap.value - sensorType
            }
        }
    }

    /**
     * Rozpoczyna monitorowanie lokalizacji GPS.
     * Używa zarówno GPS_PROVIDER (dokładniejszy) jak i NETWORK_PROVIDER (szybszy, mniej dokładny).
     * Pobiera również ostatnią znaną lokalizację, aby natychmiast wyświetlić pozycję.
     */
    private fun startGpsMonitoring() {
        try {
            // Rejestracja listenera dla GPS_PROVIDER (satelity GPS)
            // minTime: 500ms - minimalny czas między aktualizacjami
            // minDistance: 0f - minimalna odległość w metrach (0 = każda zmiana)
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                500L,
                0f,
                locationListener
            )
            
            // Rejestracja listenera dla NETWORK_PROVIDER (sieć komórkowa/WiFi)
            // Używany jako backup gdy GPS nie jest dostępny (np. w pomieszczeniach)
            locationManager.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER,
                500L,
                0f,
                locationListener
            )

            // Pobranie ostatniej znanej lokalizacji z GPS (jeśli dostępna)
            val lastLocationGps = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            // Pobranie ostatniej znanej lokalizacji z sieci (jeśli dostępna)
            val lastLocationNetwork = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)

            // Wybór najnowszej lokalizacji (na podstawie czasu)
            val lastLocation = when {
                lastLocationGps != null && lastLocationNetwork != null -> 
                    // Jeśli obie są dostępne, wybierz nowszą
                    if (lastLocationGps.time > lastLocationNetwork.time) lastLocationGps else lastLocationNetwork
                lastLocationGps != null -> lastLocationGps
                lastLocationNetwork != null -> lastLocationNetwork
                else -> null
            }
                
            // Jeśli znaleziono ostatnią lokalizację, natychmiast zaktualizuj dane
            // (zamiast czekać na pierwszą aktualizację z listenera)
            lastLocation?.let { location ->
                _locationData.value = LocationData(
                    latitude = location.latitude,
                    longitude = location.longitude,
                    accuracy = location.accuracy
                )
            }
        } catch (e: SecurityException) {
            // Wyjątek rzucany gdy brak uprawnień do lokalizacji
            e.printStackTrace()
        }
    }

    /**
     * Zatrzymuje monitorowanie lokalizacji GPS i resetuje dane lokalizacji.
     */
    private fun stopGpsMonitoring() {
        try {
            // Wyrejestrowanie wszystkich listenerów lokalizacji
            locationManager.removeUpdates(locationListener)
            // Reset danych lokalizacji do wartości domyślnych
            _locationData.value = LocationData()
        } catch (e: SecurityException) {
            e.printStackTrace()
        }
    }

    /**
     * Tworzy powiadomienie wymagane dla foreground service.
     * Foreground service musi mieć widoczne powiadomienie, aby działać w tle.
     * 
     * @return Notification do wyświetlenia w pasku powiadomień
     */
    private fun createNotification(): Notification {
        val channelId = "sensor_service_channel"
        val channelName = "Sensor Service Channel"
        
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        
        // Dla Android 8.0+ (API 26+) wymagane jest utworzenie kanału powiadomień
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                channelName,
                NotificationManager.IMPORTANCE_LOW // Niskie znaczenie - nie dźwięczy, nie wibruje
            )
            notificationManager.createNotificationChannel(channel)
        }

        // Budowanie powiadomienia z niskim priorytetem (nie przeszkadza użytkownikowi)
        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("Sensor Monitoring Active") // Tytuł powiadomienia
            .setContentText("Collecting sensor data in background") // Tekst powiadomienia
            .setSmallIcon(R.drawable.ic_launcher_foreground) // Ikona w pasku powiadomień
            .setPriority(NotificationCompat.PRIORITY_LOW) // Niski priorytet
            .build()
    }

    /**
     * Metoda wywoływana gdy aktywność próbuje powiązać się z serwisem (binding).
     * 
     * @param intent Intent użyty do powiązania
     * @return IBinder umożliwiający aktywności dostęp do serwisu
     */
    override fun onBind(intent: Intent?): IBinder {
        return binder
    }

    /**
     * Metoda wywoływana przy niszczeniu serwisu.
     * Zwalnia wszystkie zasoby: wyrejestrowuje listenery sensorów i GPS.
     */
    override fun onDestroy() {
        super.onDestroy()
        // Wyrejestrowanie głównego listenera sensorów
        sensorManager.unregisterListener(sensorEventListener)
        // Wyrejestrowanie listenera sensora światła (jeśli aktywny)
        if (lightListenerActive) {
            sensorManager.unregisterListener(lightEventListener)
            lightListenerActive = false
        }
        // Zatrzymanie monitorowania GPS
        try {
            locationManager.removeUpdates(locationListener)
        } catch (e: SecurityException) {
            // Ignoruj wyjątek jeśli brak uprawnień (serwis jest niszczony)
        }
    }

    /**
     * Rozpoczyna proces przesyłania danych do Home Assistant.
     * Automatycznie włącza monitorowanie wszystkich domyślnych sensorów i GPS,
     * a następnie w pętli co sekundę przesyła dane do serwera.
     */
    private fun startDataUpload() {
        // Sprawdzenie czy przesyłanie już nie działa (zapobiega duplikacji)
        if (isUploading) {
            return
        }
        isUploading = true
        // Włączenie monitorowania wszystkich domyślnych sensorów i GPS
        startDefaultMonitoring()

        // Uruchomienie coroutine w tle do przesyłania danych
        CoroutineScope(Dispatchers.IO).launch {
            // Pętla przesyłająca dane co sekundę
            while (isUploading) {
                try {
                    // Przygotowanie danych do przesłania (timestamp, sensory, lokalizacja)
                    val data = mapOf(
                        "timestamp" to System.currentTimeMillis(),
                        "sensors" to _sensorDataMap.value,
                        "location" to _locationData.value
                    )
                    // Przesłanie danych do Home Assistant
                    uploadData(data)
                    // Opóźnienie 1 sekunda przed następnym przesyłaniem
                    delay(1000)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    /**
     * Włącza monitorowanie wszystkich domyślnych sensorów i GPS.
     * Wywoływane automatycznie przy rozpoczęciu przesyłania danych.
     */
    private fun startDefaultMonitoring() {
        // Iteracja przez wszystkie domyślne typy sensorów
        defaultSensorTypes.forEach { sensorType ->
            // Sprawdzenie czy sensor nie jest już monitorowany
            if (!isMonitoringSensor(sensorType)) {
                startMonitoringSensor(sensorType)
                updateMonitoringState(sensorType, true)
            }
        }
        // Włączenie GPS jeśli nie jest już włączony
        if (!isGpsMonitoringEnabled()) {
            try {
                startGpsMonitoring()
                updateGpsState(true)
            } catch (e: Exception) {
                // Ignoruj błędy (np. brak uprawnień)
            }
        }
    }

    /**
     * Zatrzymuje proces przesyłania danych do Home Assistant.
     * Pętla w startDataUpload() automatycznie się zakończy gdy isUploading = false.
     */
    private fun stopDataUpload() {
        isUploading = false
    }

    /**
     * Przesyła dane z sensorów i lokalizacji do Home Assistant przez REST API.
     * 
     * Dla każdego sensora tworzy osobny entity w Home Assistant z wartością stanu (magnitude)
     * oraz atrybutami zawierającymi szczegółowe wartości X, Y, Z.
     * 
     * Lokalizacja jest przesyłana jako osobny entity "sensor.phone_location".
     * 
     * @param data Mapa zawierająca dane do przesłania (nieużywana bezpośrednio, dane są pobierane z StateFlow)
     */
    private suspend fun uploadData(data: Map<String, Any>) {
        // Wykonanie na wątku IO (sieć nie blokuje głównego wątku)
        withContext(Dispatchers.IO) {
            try {
                // Utworzenie klienta HTTP z timeoutami (30 sekund na połączenie, zapis, odczyt)
                val client = OkHttpClient.Builder()
                    .connectTimeout(30, TimeUnit.SECONDS)
                    .writeTimeout(30, TimeUnit.SECONDS)
                    .readTimeout(30, TimeUnit.SECONDS)
                    .build()

                // Iteracja przez wszystkie aktywne sensory
                _sensorDataMap.value.forEach { (sensorType, sensorData) ->
                    // Określenie ID entity w Home Assistant na podstawie typu sensora
                    val entityId = when (sensorType) {
                        Sensor.TYPE_ACCELEROMETER -> "sensor.phone_accelerometer"
                        Sensor.TYPE_GYROSCOPE -> "sensor.phone_gyroscope"
                        Sensor.TYPE_MAGNETIC_FIELD -> "sensor.phone_magnetometer"
                        Sensor.TYPE_LIGHT -> "sensor.phone_light"
                        else -> return@forEach // Pomijamy nieznane typy sensorów
                    }

                    // Obliczenie magnitude (wartości głównej) dla sensora
                    // Dla sensora światła: bezpośrednio wartość w luxach
                    // Dla pozostałych: długość wektora (sqrt(x² + y² + z²))
                    val magnitude = when (sensorType) {
                        Sensor.TYPE_LIGHT -> sensorData.values.first
                        else -> kotlin.math.sqrt(
                            sensorData.values.first * sensorData.values.first +
                            sensorData.values.second * sensorData.values.second +
                            sensorData.values.third * sensorData.values.third
                        )
                    }

                    // Przesyłanie tylko gdy magnitude > 0 (sensor zwraca sensowne dane)
                    if (magnitude > 0) {
                        val state = String.format("%.2f", magnitude)
                        
                        // Przygotowanie payloadu zgodnego z formatem Home Assistant API
                        val sensorPayload = mapOf(
                            "state" to magnitude, // Główna wartość stanu (magnitude)
                            "attributes" to mapOf(
                                "x" to sensorData.values.first, // Wartość X
                                "y" to sensorData.values.second, // Wartość Y
                                "z" to sensorData.values.third, // Wartość Z
                                "unit_of_measurement" to when (sensorType) {
                                    Sensor.TYPE_ACCELEROMETER -> "m/s²"
                                    Sensor.TYPE_GYROSCOPE -> "rad/s"
                                    Sensor.TYPE_MAGNETIC_FIELD -> "µT"
                                    Sensor.TYPE_LIGHT -> "lx"
                                    else -> ""
                                },
                                "state_class" to "measurement", // Klasa stanu dla Home Assistant
                                "friendly_name" to when (sensorType) {
                                    Sensor.TYPE_ACCELEROMETER -> "Phone Accelerometer"
                                    Sensor.TYPE_GYROSCOPE -> "Phone Gyroscope"
                                    Sensor.TYPE_MAGNETIC_FIELD -> "Phone Magnetometer"
                                    Sensor.TYPE_LIGHT -> "Phone Light"
                                    else -> "Unknown Sensor"
                                }
                            )
                        )

                        println("Debug: Sending data for $entityId: ${Gson().toJson(sensorPayload)}")

                        // Konwersja payloadu do JSON
                        val json = Gson().toJson(sensorPayload)
                        val mediaType = "application/json; charset=utf-8".toMediaType()
                        val requestBody = json.toRequestBody(mediaType)

                        // Budowanie żądania HTTP POST do Home Assistant API
                        val request = Request.Builder()
                            .url("$serverUrl/api/states/$entityId") // Endpoint: POST /api/states/{entity_id}
                            .addHeader("Authorization", haToken) // Token autoryzacyjny
                            .addHeader("Content-Type", "application/json")
                            .post(requestBody)
                            .build()

                        // Wykonanie żądania i obsługa odpowiedzi
                        client.newCall(request).execute().use { response ->
                            val responseBody = response.body?.string() ?: ""
                            if (!response.isSuccessful) {
                                // Logowanie błędów dla debugowania
                                println("Error uploading $entityId:")
                                println("Response code: ${response.code}")
                                println("Response body: $responseBody")
                                println("Request body: $json")
                            } else {
                                println("Successfully uploaded $entityId with state: $state")
                            }
                        }
                    }
                }

                // Przesyłanie danych lokalizacji (jeśli dostępne)
                if (_locationData.value.latitude != 0.0 || _locationData.value.longitude != 0.0) {
                    // Przygotowanie payloadu dla lokalizacji
                    val locationPayload = mapOf(
                        "state" to "home", // Stan zawsze "home" (można zmienić na podstawie logiki)
                        "attributes" to mapOf(
                            "latitude" to _locationData.value.latitude,
                            "longitude" to _locationData.value.longitude,
                            "gps_accuracy" to _locationData.value.accuracy, // Dokładność w metrach
                            "source_type" to "gps", // Źródło danych
                            "friendly_name" to "Phone Location",
                            "icon" to "mdi:cellphone" // Ikona Material Design Icons
                        )
                    )

                    val json = Gson().toJson(locationPayload)
                    println("Debug: Sending location data: $json")
                    
                    val mediaType = "application/json; charset=utf-8".toMediaType()
                    val requestBody = json.toRequestBody(mediaType)

                    // Budowanie żądania dla lokalizacji
                    val request = Request.Builder()
                        .url("$serverUrl/api/states/sensor.phone_location")
                        .addHeader("Authorization", haToken)
                        .addHeader("Content-Type", "application/json")
                        .post(requestBody)
                        .build()

                    // Wykonanie żądania
                    client.newCall(request).execute().use { response ->
                        val responseBody = response.body?.string() ?: ""
                        if (!response.isSuccessful) {
                            println("Error uploading location:")
                            println("Response code: ${response.code}")
                            println("Response body: $responseBody")
                            println("Request body: $json")
                        } else {
                            println("Successfully uploaded location")
                        }
                    }
                }
            } catch (e: Exception) {
                // Obsługa błędów sieciowych i innych wyjątków
                println("Upload error: ${e.message}")
                e.printStackTrace()
            }
        }
    }

    companion object {
        // ID powiadomienia dla foreground service
        private const val NOTIFICATION_ID = 1
        
        // Akcje Intent używane do komunikacji z serwisem
        const val ACTION_START_MONITORING = "com.example.appsdas.START_MONITORING" // Rozpoczęcie monitorowania sensora
        const val ACTION_STOP_MONITORING = "com.example.appsdas.STOP_MONITORING" // Zatrzymanie monitorowania sensora
        const val ACTION_START_GPS = "com.example.appsdas.START_GPS" // Rozpoczęcie monitorowania GPS
        const val ACTION_STOP_GPS = "com.example.appsdas.STOP_GPS" // Zatrzymanie monitorowania GPS
        const val EXTRA_SENSOR_TYPE = "sensor_type" // Nazwa extra dla typu sensora w Intent
        const val ACTION_START_UPLOAD = "com.example.appsdas.START_UPLOAD" // Rozpoczęcie przesyłania danych
        const val ACTION_STOP_UPLOAD = "com.example.appsdas.STOP_UPLOAD" // Zatrzymanie przesyłania danych
        const val EXTRA_SERVER_URL = "server_url" // Nazwa extra dla URL serwera Home Assistant
        const val EXTRA_HA_TOKEN = "ha_token" // Nazwa extra dla tokenu autoryzacyjnego Home Assistant
    }
} 