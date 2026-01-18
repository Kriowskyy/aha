package com.example.appsdas.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Context
import android.content.Intent
import android.hardware.SensorManager
import com.example.appsdas.*

/**
 * Ekran konfiguracji przesyłania danych do Home Assistant.
 * 
 * Umożliwia użytkownikowi:
 * - Wprowadzenie URL serwera Home Assistant
 * - Wprowadzenie tokenu autoryzacyjnego (Long-Lived Access Token)
 * - Włączenie/wyłączenie automatycznego przesyłania danych
 * 
 * Ustawienia są zapisywane w SharedPreferences i przywracane po restarcie aplikacji.
 */
@Composable
fun DataUploadScreen() {
    val context = LocalContext.current
    val sensorManager = remember { context.getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    // SharedPreferences do przechowywania ustawień Home Assistant
    val prefs = remember { context.getSharedPreferences("ha_settings", Context.MODE_PRIVATE) }

    // Wczytanie zapisanych wartości z SharedPreferences
    var serverUrl by remember { 
        mutableStateOf(prefs.getString("server_url", "http://192.168.100.9:8123") ?: "http://192.168.100.9:8123")
    }
    var haToken by remember { 
        mutableStateOf(prefs.getString("ha_token", "") ?: "") 
    }
    var isUploading by remember {
        mutableStateOf(prefs.getBoolean("is_uploading", false))
    }
    // Flaga zapobiegająca wielokrotnemu przywróceniu przesyłania
    var didRestoreUpload by remember { mutableStateOf(false) }

    /**
     * Zapisuje ustawienia do SharedPreferences.
     * 
     * @param url URL serwera Home Assistant
     * @param token Token autoryzacyjny
     * @param uploading Czy przesyłanie jest aktywne
     */
    fun saveSettings(url: String, token: String, uploading: Boolean) {
        prefs.edit().apply {
            putString("server_url", url)
            putString("ha_token", token)
            putBoolean("is_uploading", uploading)
            apply()
        }
    }

    /**
     * Włącza/wyłącza przesyłanie danych do Home Assistant.
     * Wysyła Intent do SensorService z konfiguracją (URL, token).
     * 
     * @param enabled true = rozpocznij przesyłanie, false = zatrzymaj
     */
    fun toggleDataUpload(enabled: Boolean) {
        val intent = Intent(context, SensorService::class.java).apply {
            action = if (enabled) {
                SensorService.ACTION_START_UPLOAD // Rozpoczęcie przesyłania
            } else {
                SensorService.ACTION_STOP_UPLOAD // Zatrzymanie przesyłania
            }
            putExtra(SensorService.EXTRA_SERVER_URL, serverUrl) // URL serwera
            putExtra(SensorService.EXTRA_HA_TOKEN, haToken) // Token autoryzacyjny
        }
        context.startService(intent) // Wysłanie polecenia do serwisu
        isUploading = enabled
        saveSettings(serverUrl, haToken, enabled) // Zapis ustawień
    }

    // Przywrócenie przesyłania po restarcie aplikacji (jeśli było włączone)
    LaunchedEffect(Unit) {
        if (!didRestoreUpload && isUploading) {
            didRestoreUpload = true
            toggleDataUpload(true) // Automatyczne wznowienie przesyłania
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        OutlinedTextField(
            value = serverUrl,
            onValueChange = { 
                serverUrl = it
                saveSettings(it, haToken, isUploading)
            },
            label = { Text("Home Assistant URL") },
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
        )
        
        OutlinedTextField(
            value = haToken,
            onValueChange = { 
                // Automatyczne dodanie prefiksu "Bearer " jeśli użytkownik go nie podał
                // Home Assistant API wymaga tokenu w formacie "Bearer <token>"
                val cleanToken = it.replace("Bearer ", "")
                val formattedToken = if (cleanToken.isNotEmpty()) {
                    "Bearer $cleanToken"
                } else {
                    cleanToken
                }
                haToken = formattedToken
                saveSettings(serverUrl, formattedToken, isUploading)
            },
            label = { Text("Long-Lived Access Token (without 'Bearer')") },
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
        )

        Button(
            onClick = { toggleDataUpload(!isUploading) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
        ) {
            Text(if (isUploading) "Stop Upload" else "Start Upload")
        }
    }
} 