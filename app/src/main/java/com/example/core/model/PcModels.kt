package com.example.core.model

data class DiscoveredPc(
    val id: String,
    val name: String,
    val ipAddress: String,
    val port: Int = 5150,
    val osName: String = "Windows",
    val driverMode: String = "Xbox 360",
    val version: String = "2.0",
    val isSaved: Boolean = false
)

sealed class PcConnectionState {
    object Disconnected : PcConnectionState()
    data class Connecting(val pcName: String, val ipAddress: String) : PcConnectionState()
    data class Connected(
        val pcName: String,
        val ipAddress: String,
        val port: Int,
        val driverMode: String = "Xbox 360"
    ) : PcConnectionState()
    data class Error(val message: String) : PcConnectionState()
}
