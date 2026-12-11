package com.kinetrace.mocap.ui

sealed interface Screen {
    data object Home : Screen
    data class Setup(val projectId: String) : Screen
    data class Processing(val projectId: String) : Screen
    data class Animation(val projectId: String) : Screen
    data object Settings : Screen
    data object Licenses : Screen
}
