package com.disaster.alert.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

object ApiClient {

    private const val CONNECT_TIMEOUT_MS = 3000
    private const val READ_TIMEOUT_MS = 3000

    fun fetchAlertStatus(baseUrl: String): Result<AlertStatus> {
        val normalized = AppPreferences.normalizeUrl(baseUrl)
        val endpoint = "$normalized/api/alert/status"

        return runCatching {
            val body = httpGet(endpoint)
            parseAlertStatus(body)
        }
    }

    fun checkHealth(baseUrl: String): Result<Boolean> {
        val normalized = AppPreferences.normalizeUrl(baseUrl)
        val endpoint = "$normalized/api/health"

        return runCatching {
            val body = httpGet(endpoint)
            val json = JSONObject(body)
            json.optString("status") == "ok"
        }
    }

    private fun httpGet(urlString: String): String {
        val url = URL(urlString)
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            useCaches = false
            setRequestProperty("Accept", "application/json")
        }

        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Server returned HTTP $code")
            }
            BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { reader ->
                val sb = StringBuilder()
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    sb.append(line)
                }
                return sb.toString()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun parseAlertStatus(jsonText: String): AlertStatus {
        val json = JSONObject(jsonText)
        val guidanceList = mutableListOf<String>()
        val guidanceArray: JSONArray? = json.optJSONArray("guidance")
        if (guidanceArray != null) {
            for (i in 0 until guidanceArray.length()) {
                val item = guidanceArray.optString(i, "").trim()
                if (item.isNotEmpty()) {
                    guidanceList.add(item)
                }
            }
        }

        return AlertStatus(
            serverTime = json.optDouble("server_time", 0.0),
            formattedTime = json.optString("formatted_time", "--:--:--"),
            overallLevel = json.optInt("overall_level", 0),
            overallStatus = json.optString("overall_status", "NORMAL"),
            primaryHazard = json.optString("primary_hazard", "NONE"),
            guidance = guidanceList,
            latestAlertId = json.optInt("latest_alert_id", 0),
            connectionMode = json.optString("connection_mode", "UNKNOWN"),
            water = json.optInt("water", 0),
            gas = json.optInt("gas", 0),
            eqMagnitude = json.optDouble("eq_magnitude", 0.0)
        )
    }
}
