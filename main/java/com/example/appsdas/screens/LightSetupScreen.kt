package com.example.appsdas.screens

import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.appsdas.SensorData
import com.example.appsdas.SensorService
import com.example.appsdas.getSensorData
import com.example.appsdas.isMonitoring
import com.example.appsdas.updateMonitoringState
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Klasa danych reprezentująca pojedynczy próbkę podczas kalibracji oświetlenia.
 * 
 * @param timestampMs Znacznik czasu w milisekundach
 * @param targetLux Docelowe natężenie światła w luxach
 * @param lux Aktualne natężenie światła zmierzone przez sensor
 * @param brightnessPct Jasność lampy w procentach (0-100) w momencie pomiaru
 */
private data class CalibrationSample(
    val timestampMs: Long,
    val targetLux: Float,
    val lux: Float,
    val brightnessPct: Int
)

/**
 * Klasa danych reprezentująca serię danych do wykresu.
 * 
 * @param name Nazwa serii (np. "Target", "Current")
 * @param color Kolor linii na wykresie
 * @param values Lista wartości do wyświetlenia
 */
private data class ChartSeries(
    val name: String,
    val color: Color,
    val values: List<Float>
)

/**
 * Fazy procesu kalibracji oświetlenia.
 */
private enum class CalibrationPhase {
    WaitingForPlacement, // Oczekiwanie na stabilne ułożenie telefonu
    Calibrating, // Trwa kalibracja (regulacja jasności lamp)
    Success, // Kalibracja zakończona sukcesem
    Error // Błąd podczas kalibracji
}

/**
 * Ekran konfiguracji i kalibracji oświetlenia DALI.
 * 
 * Funkcjonalność:
 * - Konfiguracja docelowego natężenia światła (w luxach)
 * - Konfiguracja ID dwóch lamp DALI w Home Assistant
 * - Automatyczna kalibracja oświetlenia używając algorytmu PID
 * - Wykresy pokazujące przebieg kalibracji (natężenie światła i jasność lamp)
 * 
 * Proces kalibracji:
 * 1. Użytkownik kładzie telefon płasko na biurku
 * 2. Aplikacja wykrywa stabilne ułożenie (używając akcelerometru)
 * 3. Algorytm PID automatycznie reguluje jasność lamp, aby osiągnąć docelowe natężenie światła
 * 4. Kalibracja kończy się gdy natężenie światła jest w tolerancji ±10 lx przez 2 sekundy
 */
@Composable
fun LightSetupScreen() {
    val context = LocalContext.current
    val sensorManager = remember { context.getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    val prefs = remember { context.getSharedPreferences("ha_settings", Context.MODE_PRIVATE) }
    val httpClient = remember { OkHttpClient() }
    val scope = rememberCoroutineScope()

    var targetLuxText by remember {
        mutableStateOf(prefs.getString("light_target_lux", "300") ?: "300")
    }
    var lampEntity1 by remember {
        mutableStateOf(prefs.getString("light_entity_1", "") ?: "")
    }
    var lampEntity2 by remember {
        mutableStateOf(prefs.getString("light_entity_2", "") ?: "")
    }

    var dialogPhase by remember { mutableStateOf<CalibrationPhase?>(null) }
    var dialogMessage by remember { mutableStateOf("") }
    var isCalibrating by remember { mutableStateOf(false) }
    var calibrationJob by remember { mutableStateOf<Job?>(null) }
    val samples = remember { mutableStateListOf<CalibrationSample>() }
    var lastSampleTimeMs by remember { mutableStateOf(0L) }
    var lastBrightnessPct by remember { mutableStateOf(50) }

    // Pobranie danych z sensorów (akcelerometr do wykrywania stabilności, światło do pomiaru natężenia)
    val accelData = sensorManager.getSensorData(Sensor.TYPE_ACCELEROMETER)
    val lightData = sensorManager.getSensorData(Sensor.TYPE_LIGHT)
    // rememberUpdatedState zapewnia zawsze aktualne wartości w LaunchedEffect
    val accelDataState = rememberUpdatedState(accelData)
    val lightDataState = rememberUpdatedState(lightData)

    // Zbieranie próbek danych podczas kalibracji do wyświetlenia na wykresach
    LaunchedEffect(isCalibrating) {
        if (!isCalibrating) return@LaunchedEffect

        // Pętla zbierająca próbki co 150ms podczas kalibracji
        while (isActive) {
            val lux = lightDataState.value?.values?.first
            val targetLux = targetLuxText.toFloatOrNull()
            if (lux != null && targetLux != null && targetLux > 0f) {
                val nowMs = SystemClock.elapsedRealtime()
                // Zbieranie próbki co 150ms (około 6-7 próbek na sekundę)
                if (nowMs - lastSampleTimeMs >= 150L) {
                    lastSampleTimeMs = nowMs
                    samples.add(
                        CalibrationSample(
                            timestampMs = System.currentTimeMillis(),
                            targetLux = targetLux,
                            lux = lux,
                            brightnessPct = lastBrightnessPct
                        )
                    )
                    // Ograniczenie do 300 próbek (około 45 sekund danych) dla wydajności
                    if (samples.size > 300) {
                        samples.removeAt(0)
                    }
                }
            }
            delay(150) // Opóźnienie między próbkami
        }
    }

    fun saveSettings() {
        prefs.edit()
            .putString("light_target_lux", targetLuxText)
            .putString("light_entity_1", lampEntity1)
            .putString("light_entity_2", lampEntity2)
            .apply()
    }

    fun startMonitoring(sensorType: Int) {
        val intent = Intent(context, SensorService::class.java).apply {
            action = SensorService.ACTION_START_MONITORING
            putExtra(SensorService.EXTRA_SENSOR_TYPE, sensorType)
        }
        context.startService(intent)
        updateMonitoringState(sensorType, true)
    }

    fun stopMonitoring(sensorType: Int) {
        val intent = Intent(context, SensorService::class.java).apply {
            action = SensorService.ACTION_STOP_MONITORING
            putExtra(SensorService.EXTRA_SENSOR_TYPE, sensorType)
        }
        context.startService(intent)
        updateMonitoringState(sensorType, false)
    }

    /**
     * Czeka aż telefon będzie stabilnie ułożony (płasko na biurku).
     * Wykrywa stabilność na podstawie akcelerometru - jeśli wartość magnitude
     * (długość wektora przyspieszenia) zmienia się minimalnie, telefon jest stabilny.
     * 
     * @return true jeśli telefon jest stabilny, false jeśli timeout (7.5 sekundy)
     */
    suspend fun waitForStablePlacement(): Boolean {
        val requiredStableSamples = 8 // Wymagane 8 kolejnych stabilnych próbek
        val maxSamples = 50 // Maksymalna liczba próbek (50 * 150ms = 7.5 sekundy)
        val stabilityThreshold = 0.15f // Próg stabilności (zmiana magnitude < 0.15)
        var stableSamples = 0 // Licznik kolejnych stabilnych próbek
        var lastMagnitude: Float? = null

        repeat(maxSamples) {
            val data = accelDataState.value
            // Obliczenie magnitude (długości wektora przyspieszenia)
            // Gdy telefon leży płasko, magnitude powinno być bliskie 9.81 m/s² (grawitacja)
            val magnitude = data?.values?.let { values ->
                sqrt(values.first * values.first + values.second * values.second + values.third * values.third)
            }
            if (magnitude != null) {
                val previousMagnitude = lastMagnitude
                // Sprawdzenie czy zmiana magnitude jest mniejsza niż próg stabilności
                if (previousMagnitude != null && abs(magnitude - previousMagnitude) < stabilityThreshold) {
                    stableSamples += 1
                } else {
                    stableSamples = 0 // Reset licznika jeśli telefon się poruszył
                }
                if (stableSamples >= requiredStableSamples) {
                    return true // Telefon jest stabilny
                }
                lastMagnitude = magnitude
            }
            delay(150) // Próbkowanie co 150ms
        }
        return false // Timeout - telefon nie był stabilny
    }

    /**
     * Wysyła żądanie do Home Assistant, aby ustawić jasność lamp DALI.
     * 
     * @param serverUrl URL serwera Home Assistant
     * @param token Token autoryzacyjny
     * @param entityIds Lista ID lamp (zwykle 2 lampy)
     * @param brightnessPct Jasność w procentach (0-100)
     * @return true jeśli żądanie zakończyło się sukcesem, false w przeciwnym razie
     */
    suspend fun sendBrightness(
        serverUrl: String,
        token: String,
        entityIds: List<String>,
        brightnessPct: Int
    ): Boolean = withContext(Dispatchers.IO) {
        // Przygotowanie payloadu zgodnego z Home Assistant API
        val payload = mapOf(
            "entity_id" to entityIds, // Lista ID lamp do sterowania
            "brightness_pct" to brightnessPct // Jasność w procentach
        )
        val json = Gson().toJson(payload)
        val requestBody = json.toRequestBody("application/json; charset=utf-8".toMediaType())

        // Wysłanie żądania POST do Home Assistant API
        val request = Request.Builder()
            .url("${serverUrl.trimEnd('/')}/api/services/light/turn_on") // Endpoint do włączenia lamp
            .addHeader("Authorization", token)
            .addHeader("Content-Type", "application/json")
            .post(requestBody)
            .build()

        httpClient.newCall(request).execute().use { response ->
            response.isSuccessful
        }
    }

    suspend fun runCalibration(): String? {
        val targetLux = targetLuxText.toFloatOrNull()
        if (targetLux == null || targetLux <= 0f) {
            return "Enter a valid target illuminance in lux."
        }

        val serverUrl = prefs.getString("server_url", "")?.trim().orEmpty()
        val token = prefs.getString("ha_token", "")?.trim().orEmpty()
        if (serverUrl.isEmpty() || token.isEmpty()) {
            return "Set Home Assistant URL and token on the Upload tab first."
        }

        val entityIds = listOf(lampEntity1.trim(), lampEntity2.trim()).filter { it.isNotEmpty() }
        if (entityIds.size < 2) {
            return "Provide two DALI light entity IDs."
        }

        val startedAccel = !sensorManager.isMonitoring(Sensor.TYPE_ACCELEROMETER)
        val startedLight = !sensorManager.isMonitoring(Sensor.TYPE_LIGHT)
        if (startedAccel) startMonitoring(Sensor.TYPE_ACCELEROMETER)
        if (startedLight) startMonitoring(Sensor.TYPE_LIGHT)

        var lastLux = 0f
        try {
            dialogPhase = CalibrationPhase.WaitingForPlacement
            dialogMessage = "Place the phone flat on your desk and keep it still."

            val stable = waitForStablePlacement()
            if (!stable) {
                return "Device was not stable. Try again."
            }

            dialogPhase = CalibrationPhase.Calibrating
            dialogMessage = "Calibrating lights to match target illuminance..."

            // Zmienne algorytmu PID (Proportional-Integral-Derivative)
            var brightnessPct = 25 // Początkowa jasność lamp (25%)
            var filteredLux = 0f // Przefiltrowane natężenie światła (używa filtru EMA)
            var integralError = 0f // Całka błędu (część I algorytmu PID)
            var stableSinceMs: Long? = null // Czas od którego natężenie jest w tolerancji
            
            // Parametry algorytmu PID
            val alpha = 0.2f // Współczynnik filtru wykładniczego (EMA) - wygładza odczyty
            val kp = 0.03f // Współczynnik proporcjonalny (P) - reakcja na aktualny błąd
            val ki = 0.002f // Współczynnik całkowy (I) - eliminacja błędu długoterminowego
            val maxIntegral = 200f // Maksymalna wartość całki (zapobiega wind-up)
            val minStep = 0.5f // Minimalna zmiana jasności (zapobiega zbyt małym zmianom)
            val maxStep = 3f // Maksymalna zmiana jasności (zapobiega zbyt dużym skokom)
            
            // Pętla kalibracji - maksymalnie 100 iteracji (około 80 sekund)
            repeat(100) {
                val lux = lightDataState.value?.values?.first
                if (lux == null) {
                    delay(200)
                    return@repeat
                }
                lastLux = lux

                // Filtrowanie wykładnicze (EMA) - wygładza odczyty, redukuje szum
                filteredLux = if (filteredLux == 0f) {
                    lux // Pierwsza wartość
                } else {
                    filteredLux + alpha * (lux - filteredLux) // EMA: nowa = stara + alpha * (nowa - stara)
                }

                // Obliczenie błędu (różnica między docelowym a aktualnym natężeniem)
                val error = targetLux - filteredLux
                val nowMs = SystemClock.elapsedRealtime()
                
                // Sprawdzenie czy osiągnięto docelowe natężenie (tolerancja ±10 lx)
                if (abs(targetLux - lux) <= 10f && lux > 0f) {
                    if (stableSinceMs == null) {
                        stableSinceMs = nowMs // Rozpoczęcie liczenia czasu stabilności
                    }
                    // Jeśli natężenie jest w tolerancji przez 2 sekundy, kalibracja zakończona
                    if (nowMs - stableSinceMs!! >= 2000L) {
                        return null // Sukces - zwróć null (brak błędu)
                    }
                    delay(200)
                    return@repeat
                } else {
                    stableSinceMs = null // Reset licznika jeśli wyszliśmy z tolerancji
                }

                // Aktualizacja całki błędu (część I algorytmu PID)
                // Ograniczenie do maxIntegral zapobiega "wind-up" (nadmiernemu narastaniu całki)
                integralError = (integralError + error).coerceIn(-maxIntegral, maxIntegral)
                
                // Obliczenie kroku regulacji: P * error + I * integralError
                // (część D - pochodna - nie jest używana, bo może powodować niestabilność)
                var step = (kp * error) + (ki * integralError)
                
                // Ograniczenie kroku do zakresu [-maxStep, maxStep]
                step = step.coerceIn(-maxStep, maxStep)
                
                // Zapewnienie minimalnego kroku (zapobiega zbyt małym zmianom)
                if (abs(step) < minStep) {
                    step = if (error > 0) minStep else -minStep
                }
                
                // Aktualizacja jasności lamp
                brightnessPct = (brightnessPct + step.roundToInt()).coerceIn(1, 100)
                lastBrightnessPct = brightnessPct

                // Wysłanie nowej jasności do Home Assistant
                val ok = sendBrightness(serverUrl, token, entityIds, brightnessPct)
                if (!ok) {
                    return "Home Assistant request failed."
                }
                delay(800) // Opóźnienie 800ms przed następną iteracją (daje czas lampom na reakcję)
            }
        } finally {
            if (startedAccel) stopMonitoring(Sensor.TYPE_ACCELEROMETER)
            if (startedLight) stopMonitoring(Sensor.TYPE_LIGHT)
        }

        return "Unable to reach target illuminance within tolerance."
    }

    fun startCalibration() {
        if (isCalibrating) return
        saveSettings()
        samples.clear()
        lastSampleTimeMs = 0L
        lastBrightnessPct = 50
        isCalibrating = true
        dialogPhase = CalibrationPhase.WaitingForPlacement
        dialogMessage = "Place the phone flat on your desk and keep it still."

        calibrationJob = scope.launch {
            val error = runCalibration()
            if (error == null) {
                dialogPhase = CalibrationPhase.Success
                dialogMessage = "Calibration complete."
            } else {
                dialogPhase = CalibrationPhase.Error
                dialogMessage = error
            }
            isCalibrating = false
        }
    }

    fun cancelCalibration() {
        calibrationJob?.cancel()
        calibrationJob = null
        isCalibrating = false
        dialogPhase = null
        dialogMessage = ""
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            text = "Light Setup",
            style = MaterialTheme.typography.headlineSmall
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = targetLuxText,
            onValueChange = {
                targetLuxText = it
                saveSettings()
            },
            label = { Text("Preferred illuminance (lx)") },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = lampEntity1,
            onValueChange = {
                lampEntity1 = it
                saveSettings()
            },
            label = { Text("DALI lamp entity ID #1") },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = lampEntity2,
            onValueChange = {
                lampEntity2 = it
                saveSettings()
            },
            label = { Text("DALI lamp entity ID #2") },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(12.dp))

        val currentLux = lightData?.values?.first
        Text(
            text = if (currentLux != null) {
                "Current illuminance: %.1f lx".format(currentLux)
            } else {
                "Current illuminance: unavailable"
            },
            style = MaterialTheme.typography.bodyMedium
        )

        Spacer(modifier = Modifier.height(16.dp))

        Button(
            onClick = { startCalibration() },
            enabled = !isCalibrating,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Start Calibration")
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "Calibration Charts",
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(modifier = Modifier.height(8.dp))

        SimpleLineChart(
            title = "Illuminance (lx)",
            series = listOf(
                ChartSeries(
                    name = "Target",
                    color = Color(0xFFE53935),
                    values = samples.map { it.targetLux }
                ),
                ChartSeries(
                    name = "Current",
                    color = Color(0xFF42A5F5),
                    values = samples.map { it.lux }
                )
            )
        )

        Spacer(modifier = Modifier.height(12.dp))

        SimpleLineChart(
            title = "Brightness (%)",
            series = listOf(
                ChartSeries(
                    name = "Brightness",
                    color = Color(0xFFFFC107),
                    values = samples.map { it.brightnessPct.toFloat() }
                )
            )
        )

        if (samples.isEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "No calibration samples yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (dialogPhase != null) {
        AlertDialog(
            onDismissRequest = { if (!isCalibrating) dialogPhase = null },
            title = {
                Text(
                    when (dialogPhase) {
                        CalibrationPhase.WaitingForPlacement -> "Place device"
                        CalibrationPhase.Calibrating -> "Calibrating"
                        CalibrationPhase.Success -> "Done"
                        CalibrationPhase.Error -> "Error"
                        null -> ""
                    }
                )
            },
            text = { Text(dialogMessage) },
            confirmButton = {
                when (dialogPhase) {
                    CalibrationPhase.Success,
                    CalibrationPhase.Error -> {
                        TextButton(onClick = { dialogPhase = null }) {
                            Text("Close")
                        }
                    }
                    else -> {}
                }
            },
            dismissButton = {
                if (isCalibrating) {
                    TextButton(onClick = { cancelCalibration() }) {
                        Text("Cancel")
                    }
                }
            }
        )
    }
}

@Composable
private fun SimpleLineChart(
    title: String,
    series: List<ChartSeries>,
    modifier: Modifier = Modifier
) {
    val allValues = series.flatMap { it.values }
    val minValue = allValues.minOrNull() ?: 0f
    val maxValue = allValues.maxOrNull() ?: 1f
    val range = max(1f, maxValue - minValue)
    val borderColor = MaterialTheme.colorScheme.outline

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge
        )

        Spacer(modifier = Modifier.height(6.dp))

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
        ) {
            val leftPadding = 20.dp.toPx()
            val rightPadding = 8.dp.toPx()
            val topPadding = 8.dp.toPx()
            val bottomPadding = 16.dp.toPx()
            val chartWidth = size.width - leftPadding - rightPadding
            val chartHeight = size.height - topPadding - bottomPadding

            if (chartWidth <= 0f || chartHeight <= 0f) return@Canvas

            drawRect(
                color = borderColor,
                topLeft = Offset(leftPadding, topPadding),
                size = androidx.compose.ui.geometry.Size(chartWidth, chartHeight),
                style = Stroke(width = 1f)
            )

            series.forEach { seriesItem ->
                val values = seriesItem.values
                if (values.isEmpty()) return@forEach

                val points = values.mapIndexed { index, value ->
                    val x = if (values.size == 1) {
                        leftPadding + chartWidth / 2f
                    } else {
                        leftPadding + (index.toFloat() / (values.size - 1)) * chartWidth
                    }
                    val y = topPadding + (1f - ((value - minValue) / range)) * chartHeight
                    Offset(x, y)
                }

                for (i in 0 until points.size - 1) {
                    drawLine(
                        color = seriesItem.color,
                        start = points[i],
                        end = points[i + 1],
                        strokeWidth = 3f,
                        cap = StrokeCap.Round
                    )
                }

                if (points.size == 1) {
                    drawCircle(
                        color = seriesItem.color,
                        radius = 4f,
                        center = points.first()
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            series.forEachIndexed { index, item ->
                Row(
                    modifier = Modifier.padding(end = if (index == series.lastIndex) 0.dp else 12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .padding(top = 4.dp),
                        contentAlignment = androidx.compose.ui.Alignment.Center
                    ) {
                        Canvas(modifier = Modifier.size(10.dp)) {
                            drawCircle(color = item.color)
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
