package com.bluetech.smartcharge

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.bluetech.smartcharge.databinding.ActivityDrivingBinding

/**
 * Ekran 2: Sürüş Modu Canlı Kamera Ekranı (Aşama 1: CameraX Ön Kamera Önizlemesi).
 * Aşama 2'de bu ekrana saniyede 3-4 kare JPEG analizi, yorgunluk overlay kartı
 * ve otomatik DRIVING -> GESTURE mod geçişi eklenecektir.
 */
class DrivingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDrivingBinding
    private var cameraProvider: ProcessCameraProvider? = null

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            binding.cardPermissionRequest.visibility = View.GONE
            startFrontCameraPreview()
        } else {
            binding.cardPermissionRequest.visibility = View.VISIBLE
            Toast.makeText(
                this,
                "Yorgunluk tespiti için kamera izni gereklidir.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Araç tutucusunda sürüş esnasında ekranın kapanmasını engelle
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        binding = ActivityDrivingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBackFromDriving.setOnClickListener {
            finish()
        }

        binding.btnGrantCameraPermission.setOnClickListener {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }

        checkCameraPermissionAndStart()
    }

    private fun checkCameraPermissionAndStart() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            binding.cardPermissionRequest.visibility = View.GONE
            startFrontCameraPreview()
        } else {
            binding.cardPermissionRequest.visibility = View.VISIBLE
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startFrontCameraPreview() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val provider = cameraProviderFuture.get()
            cameraProvider = provider

            val preview = Preview.Builder().build().also {
                it.surfaceProvider = binding.previewView.surfaceProvider
            }

            // Öncelikle sürücüyü gören ön kamerayı seç; emülatörde yoksa arka kameraya düş
            val selector = when {
                provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) ->
                    CameraSelector.DEFAULT_FRONT_CAMERA
                provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) ->
                    CameraSelector.DEFAULT_BACK_CAMERA
                else -> null
            }

            if (selector == null) {
                Toast.makeText(this, "Cihazda kullanılabilir kamera bulunamadı.", Toast.LENGTH_LONG).show()
                return@addListener
            }

            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, selector, preview)
            } catch (e: Exception) {
                Toast.makeText(
                    this,
                    "Kamera başlatılamadı: ${e.localizedMessage}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onDestroy() {
        cameraProvider?.unbindAll()
        super.onDestroy()
    }
}
