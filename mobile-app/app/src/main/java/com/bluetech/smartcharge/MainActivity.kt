package com.bluetech.smartcharge

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.bluetech.smartcharge.data.AppPreferences
import com.bluetech.smartcharge.databinding.ActivityMainBinding
import com.bluetech.smartcharge.databinding.ItemChargeHistoryBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var appPreferences: AppPreferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        appPreferences = AppPreferences(this)

        // Kayıtlı sunucu IP adresini yükle
        binding.etServerUrl.setText(appPreferences.getServerUrl())

        setupClickListeners()
        refreshWalletAndHistory()

        // Açılışta mevcut IP ile otomatik sağlık kontrolü başlat
        testServerHealth(showToast = false)
    }

    override fun onResume() {
        super.onResume()
        refreshWalletAndHistory()
    }

    private fun setupClickListeners() {
        // Üstteki ayar ikonu sunucu IP ayar panelini görünür kılar veya gizler
        binding.btnToggleServerPanel.setOnClickListener {
            val isVisible = binding.cardServerSettings.visibility == View.VISIBLE
            binding.cardServerSettings.visibility = if (isVisible) View.GONE else View.VISIBLE
        }

        // IP adresini kalıcı olarak kaydet
        binding.btnSaveIp.setOnClickListener {
            val normalized = appPreferences.saveServerUrl(binding.etServerUrl.text?.toString().orEmpty())
            binding.etServerUrl.setText(normalized)
            Toast.makeText(this, "Sunucu adresi kaydedildi: $normalized", Toast.LENGTH_SHORT).show()
        }

        // Kaydet ve /health ucundan Python servis bağlantısını test et
        binding.btnTestHealth.setOnClickListener {
            val normalized = appPreferences.saveServerUrl(binding.etServerUrl.text?.toString().orEmpty())
            binding.etServerUrl.setText(normalized)
            testServerHealth(showToast = true)
        }

        // Sürüş Modunu Başlat -> CameraX Canlı Kamera Ekranı (Ekran 2)
        binding.btnStartDriving.setOnClickListener {
            appPreferences.saveServerUrl(binding.etServerUrl.text?.toString().orEmpty())
            startActivity(Intent(this, DrivingActivity::class.java))
        }
    }

    private fun refreshWalletAndHistory() {
        val balance = appPreferences.getBonusBalance()
        binding.tvBonusBalance.text = String.format(Locale.US, "%.1f kWh Bonus", balance)

        val history = appPreferences.getChargeHistory()
        binding.containerHistoryList.removeAllViews()

        if (history.isEmpty()) {
            binding.cardEmptyHistory.visibility = View.VISIBLE
        } else {
            binding.cardEmptyHistory.visibility = View.GONE
            val inflater = LayoutInflater.from(this)
            for (record in history) {
                val itemBinding = ItemChargeHistoryBinding.inflate(
                    inflater,
                    binding.containerHistoryList,
                    false
                )
                itemBinding.tvHistoryStation.text = record.stationName
                itemBinding.tvHistoryDate.text = "${record.dateTimeText} • 5/5 Esneme Egzersizi"
                itemBinding.tvHistoryReward.text =
                    String.format(Locale.US, "+%.1f kWh", record.bonusKwh)
                binding.containerHistoryList.addView(itemBinding.root)
            }
        }
    }

    /**
     * Python FastAPI sunucusundaki GET /health ucunu Dispatchers.IO üzerinde test eder.
     */
    private fun testServerHealth(showToast: Boolean) {
        val baseUrl = appPreferences.getServerUrl()
        updateConnectionBadge(
            text = "Test Ediliyor...",
            colorRes = R.color.status_warning_amber
        )
        binding.tvServerTestDetail.text = "$baseUrl/health adresine bağlanılıyor..."
        binding.btnTestHealth.isEnabled = false

        lifecycleScope.launch {
            val startTime = System.currentTimeMillis()
            val result = withContext(Dispatchers.IO) {
                checkHealthEndpoint("$baseUrl/health")
            }
            val elapsedMs = System.currentTimeMillis() - startTime
            binding.btnTestHealth.isEnabled = true

            if (result.first) {
                updateConnectionBadge(
                    text = "Sunucu Aktif",
                    colorRes = R.color.status_safe_green
                )
                binding.tvServerTestDetail.setTextColor(
                    ContextCompat.getColor(this@MainActivity, R.color.status_safe_green)
                )
                binding.tvServerTestDetail.text =
                    "Bağlantı başarılı ($elapsedMs ms) • $baseUrl/health -> status: ok"
                if (showToast) {
                    Toast.makeText(
                        this@MainActivity,
                        "Bluetech Görüntü İşleme Servisi aktif!",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } else {
                updateConnectionBadge(
                    text = "Bağlantı Yok",
                    colorRes = R.color.status_danger_red
                )
                binding.tvServerTestDetail.setTextColor(
                    ContextCompat.getColor(this@MainActivity, R.color.status_danger_red)
                )
                binding.tvServerTestDetail.text = "Sunucuya ulaşılamadı: ${result.second}"
                if (showToast) {
                    Toast.makeText(
                        this@MainActivity,
                        "Bağlantı başarısız! IP adresini ve Python servisini kontrol edin.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun checkHealthEndpoint(healthUrl: String): Pair<Boolean, String> {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(healthUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3500
                readTimeout = 3500
                setRequestProperty("Accept", "application/json")
            }
            val code = connection.responseCode
            if (code == HttpURLConnection.HTTP_OK) {
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                if (json.optString("status") == "ok") {
                    Pair(true, "ok")
                } else {
                    Pair(false, "Beklenmeyen yanıt: $body")
                }
            } else {
                Pair(false, "HTTP $code")
            }
        } catch (e: Exception) {
            Pair(false, e.localizedMessage ?: "Ağ zaman aşımı")
        } finally {
            connection?.disconnect()
        }
    }

    private fun updateConnectionBadge(text: String, colorRes: Int) {
        val color = ContextCompat.getColor(this, colorRes)
        binding.tvConnectionBadge.text = text
        binding.tvConnectionBadge.setTextColor(color)
        val dotDrawable = binding.viewConnectionDot.background.mutate()
        if (dotDrawable is GradientDrawable) {
            dotDrawable.setColor(color)
        }
    }
}
