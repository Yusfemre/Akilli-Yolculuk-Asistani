package com.bluetech.smartcharge.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class ChargeHistoryRecord(
    val stationName: String,
    val dateTimeText: String,
    val bonusKwh: Double
)

/**
 * Bluetech cüzdan bakiyesi, geçmiş şarj molası kayıtları ve sunucu IP adresini
 * kalıcı olarak SharedPreferences üzerinde saklayan yardımcı sınıf.
 */
class AppPreferences(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getServerUrl(): String {
        return prefs.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL
    }

    fun saveServerUrl(rawUrl: String): String {
        val cleaned = normalizeUrl(rawUrl)
        prefs.edit().putString(KEY_SERVER_URL, cleaned).apply()
        return cleaned
    }

    fun getBonusBalance(): Double {
        return prefs.getFloat(KEY_BONUS_KWH, 0.0f).toDouble()
    }

    fun getChargeHistory(): List<ChargeHistoryRecord> {
        val rawJson = prefs.getString(KEY_HISTORY_JSON, "[]") ?: "[]"
        val records = mutableListOf<ChargeHistoryRecord>()
        try {
            val array = JSONArray(rawJson)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                records.add(
                    ChargeHistoryRecord(
                        stationName = obj.optString("station", "Bluetech BT232 (120 kW DC)"),
                        dateTimeText = obj.optString("date", ""),
                        bonusKwh = obj.optDouble("bonus", 2.0)
                    )
                )
            }
        } catch (_: Exception) {
            // Bozuk JSON durumunda boş liste döndür
        }
        return records
    }

    fun addBonusSession(stationName: String, dateTimeText: String, bonusKwh: Double = 2.0): Double {
        val newBalance = getBonusBalance() + bonusKwh
        val currentList = getChargeHistory().toMutableList()
        currentList.add(0, ChargeHistoryRecord(stationName, dateTimeText, bonusKwh))

        val array = JSONArray()
        for (item in currentList) {
            val obj = JSONObject()
            obj.put("station", item.stationName)
            obj.put("date", item.dateTimeText)
            obj.put("bonus", item.bonusKwh)
            array.put(obj)
        }

        prefs.edit()
            .putFloat(KEY_BONUS_KWH, newBalance.toFloat())
            .putString(KEY_HISTORY_JSON, array.toString())
            .apply()

        return newBalance
    }

    companion object {
        private const val PREFS_NAME = "bluetech_smart_charge_prefs"
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_BONUS_KWH = "bonus_kwh"
        private const val KEY_HISTORY_JSON = "history_json"
        const val DEFAULT_SERVER_URL = "http://192.168.1.35:8000"

        fun normalizeUrl(rawUrl: String): String {
            var trimmed = rawUrl.trim().trimEnd('/')
            if (trimmed.isEmpty()) {
                return DEFAULT_SERVER_URL
            }
            if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
                trimmed = "http://$trimmed"
            }
            return trimmed
        }
    }
}
