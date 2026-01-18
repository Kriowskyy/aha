package com.example.appsdas.navigation

sealed class Screen(val route: String) {
    object Sensors : Screen("sensors")
    object Location : Screen("location")
    object LightSetup : Screen("light_setup")
    object DataUpload : Screen("data_upload")
} 