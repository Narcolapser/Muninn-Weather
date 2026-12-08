package com.studiosleepygiraffe.muninnweather.network

import com.studiosleepygiraffe.muninnweather.data.WeatherPacket
import com.studiosleepygiraffe.muninnweather.data.WeatherStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

class HaClient {
    private val client = OkHttpClient()

    suspend fun fetchPacket(config: WeatherStorage.HaConfig, entityId: String): WeatherPacket? {
        return withContext(Dispatchers.IO) {
            val url = "${config.url}/api/states/$entityId"
            val request = Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer ${config.token}")
                .addHeader("Accept", "application/json")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body?.string() ?: return@withContext null
                val json = JSONObject(body)
                val state = json.optString("state", "").trim()
                val temperature = state.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return@withContext null
                val updated = try {
                    OffsetDateTime.parse(json.optString("last_updated")).toInstant()
                } catch (_: DateTimeParseException) {
                    return@withContext null
                }
                if (updated.isBefore(Instant.now().minusSeconds(60L * 60))) return@withContext null
                val attributes = json.optJSONObject("attributes")
                val unit = attributes?.optString("unit_of_measurement", "") ?: ""

                WeatherPacket(
                    timestampMillis = System.currentTimeMillis(),
                    temperature = temperature,
                    unit = unit,
                    conditionCode = 200 // Use the thunderstorm icon to identify Home Assistant readings.
                )
            }
        }
    }

    suspend fun fetchSensors(config: WeatherStorage.HaConfig): List<HaSensor> {
        return withContext(Dispatchers.IO) {
            val url = "${config.url}/api/states"
            val request = Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer ${config.token}")
                .addHeader("Accept", "application/json")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val body = response.body?.string() ?: return@withContext emptyList()
                val array = org.json.JSONArray(body)
                val items = mutableListOf<HaSensor>()
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val entityId = obj.optString("entity_id", "")
                    if (!entityId.startsWith("sensor.")) continue
                    val name = obj.optJSONObject("attributes")
                        ?.optString("friendly_name", entityId)
                        ?.trim()
                        ?.ifBlank { entityId }
                        ?: entityId
                    items.add(HaSensor(entityId, name))
                }
                items
            }
        }
    }

    data class HaSensor(val entityId: String, val name: String)
}
