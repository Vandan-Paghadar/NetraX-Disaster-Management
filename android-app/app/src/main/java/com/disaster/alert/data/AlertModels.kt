package com.disaster.alert.data

data class AlertStatus(
    val serverTime: Double = 0.0,
    val formattedTime: String = "",
    val overallLevel: Int = 0,
    val overallStatus: String = "NORMAL",
    val primaryHazard: String = "NONE",
    val guidance: List<String> = emptyList(),
    val latestAlertId: Int = 0,
    val connectionMode: String = "UNKNOWN",
    val water: Int = 0,
    val gas: Int = 0,
    val eqMagnitude: Double = 0.0
) {
    fun formatSensorDetails(): String {
        val eqText = String.format("%.2f g", eqMagnitude)
        return "Earthquake: $eqText  |  Water: $water  |  Gas: $gas  |  Mode: $connectionMode"
    }
}
