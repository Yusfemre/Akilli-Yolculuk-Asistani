package com.bluetech.smartcharge

import android.Manifest
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.util.Rational
import android.util.Size
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.bluetech.smartcharge.data.AppPreferences
import com.bluetech.smartcharge.databinding.ActivityDrivingBinding
import com.bluetech.smartcharge.network.AnalyzeResponse
import com.bluetech.smartcharge.network.ImageProxyUtils
import com.bluetech.smartcharge.network.VisionApiClient
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ekran 2: Canlı Sürüş Modu (1.5 sn EAR / 2.0 sn MAR Yorgunluk Takibi),
 * Otomatik Temassız El Hareketi (DRIVING -> GESTURE) Onay Katmanı ve
 * Harita Uygulamaları Üzerinde Yüksek Performanslı Picture-in-Picture (PiP) Modu.
 */
class DrivingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDrivingBinding
    private lateinit var appPreferences: AppPreferences
    private lateinit var cameraExecutor: ExecutorService

    private var cameraProvider: ProcessCameraProvider? = null
    private var toneGenerator: ToneGenerator? = null
    private var overlayTimer: CountDownTimer? = null

    private var isUsingFrontCamera = true
    private var isCameraReady = false
    private var pendingReservationDialogAfterPip = false
    private val isFrameInFlight = AtomicBoolean(false)
    private var lastFrameSentAtMs = 0L

    @Volatile
    private var currentMode = MODE_DRIVING

    @Volatile
    private var shouldResetNextCounter = true

    @Volatile
    private var isOverlayActive = false

    @Volatile
    private var isReservationCompleted = false

    // Harita açıkken PiP küçük penceresi üzerindeki hızlı dokunmatik aksiyon butonlarını dinler
    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_PIP_APPROVE -> {
                    if (isOverlayActive && !isReservationCompleted) {
                        handleReservationApproved()
                    }
                }
                ACTION_PIP_DISMISS -> {
                    if (isOverlayActive && !isReservationCompleted) {
                        dismissFatigueOverlayAndResumeDriving("PiP üzerinden uyarı ertelendi.")
                    }
                }
            }
        }
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            binding.cardPermissionRequest.visibility = View.GONE
            startFrontCameraWithAnalysis()
        } else {
            binding.cardPermissionRequest.visibility = View.VISIBLE
            Toast.makeText(
                this,
                "Yorgunluk tespiti için ön kamera izni gereklidir.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        binding = ActivityDrivingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        appPreferences = AppPreferences(this)
        cameraExecutor = Executors.newSingleThreadExecutor()

        ContextCompat.registerReceiver(
            this,
            pipActionReceiver,
            IntentFilter().apply {
                addAction(ACTION_PIP_APPROVE)
                addAction(ACTION_PIP_DISMISS)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        initToneGenerator()
        setupListeners()
        checkCameraPermissionAndStart()
    }

    private fun initToneGenerator() {
        try {
            toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 95)
        } catch (_: Exception) {
        }
    }

    private fun setupListeners() {
        binding.btnBackFromDriving.setOnClickListener {
            isCameraReady = false
            updatePipParams()
            finish()
        }

        binding.btnGrantCameraPermission.setOnClickListener {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }

        binding.btnMapPipMode.setOnClickListener {
            openMapWithPipWindow()
        }

        binding.btnTestFatigue.setOnClickListener {
            if (!isOverlayActive && !isReservationCompleted) {
                openFatigueGestureOverlay()
            }
        }

        binding.btnApproveReservation.setOnClickListener {
            handleReservationApproved()
        }

        binding.btnDismissWarning.setOnClickListener {
            dismissFatigueOverlayAndResumeDriving("Uyarı ertelendi, sürüş moduna dönüldü.")
        }
    }

    private fun openMapWithPipWindow() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            Toast.makeText(this, "Cihazınız küçük pencere (PiP) modunu desteklemiyor.", Toast.LENGTH_SHORT).show()
            return
        }

        val mapPackages = listOf(
            "com.google.android.apps.maps",
            "ru.yandex.yandexnavi",
            "ru.yandex.yandexmaps"
        )
        val launchMapIntent = mapPackages.firstNotNullOfOrNull { pkg ->
            packageManager.getLaunchIntentForPackage(pkg)
        }?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        if (launchMapIntent != null) {
            startActivity(launchMapIntent)
            enterPipWindow()
        } else if (enterPipWindow()) {
            Toast.makeText(
                this,
                "Küçük pencere aktif! Şimdi istediğiniz harita uygulamasını açabilirsiniz.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    /**
     * Yorgunluk aktifken PiP penceresine yerel Android aksiyon butonları (Rezerve Et / Ertele) ekler;
     * böylece harita açıkken hem temassız el hareketiyle hem de PiP kontrolleriyle onay verilebilir.
     */
    private fun buildPipParams(): PictureInPictureParams {
        val actions = if (isOverlayActive && !isReservationCompleted) {
            listOf(
                buildPipRemoteAction(
                    requestCode = 101,
                    action = ACTION_PIP_APPROVE,
                    iconRes = R.drawable.ic_thumb_up,
                    title = "Rezerve Et"
                ),
                buildPipRemoteAction(
                    requestCode = 102,
                    action = ACTION_PIP_DISMISS,
                    iconRes = R.drawable.ic_open_palm,
                    title = "Ertele"
                )
            )
        } else {
            emptyList()
        }

        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(3, 4))
            .setActions(actions)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val allowAutoPip = isCameraReady && !isReservationCompleted
            builder.setAutoEnterEnabled(allowAutoPip)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun buildPipRemoteAction(
        requestCode: Int,
        action: String,
        iconRes: Int,
        title: String
    ): RemoteAction {
        val intent = Intent(action).setPackage(packageName)
        val pendingIntent = PendingIntent.getBroadcast(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return RemoteAction(
            Icon.createWithResource(this, iconRes),
            title,
            title,
            pendingIntent
        )
    }

    private fun updatePipParams() {
        if (packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            try {
                setPictureInPictureParams(buildPipParams())
            } catch (_: Exception) {
            }
        }
    }

    private fun enterPipWindow(): Boolean {
        if (isInPictureInPictureMode || isReservationCompleted || !isCameraReady) return false
        return try {
            enterPictureInPictureMode(buildPipParams())
        } catch (_: Exception) {
            false
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (isCameraReady && !isReservationCompleted && !isInPictureInPictureMode) {
            enterPipWindow()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            binding.cardTopStatus.visibility = View.GONE
            binding.btnMapPipMode.visibility = View.GONE
            binding.cardMetricsBar.visibility = View.GONE
            binding.cardFatigueOverlay.visibility = View.GONE
            binding.cardPipOverlay.visibility = View.VISIBLE
            syncPipBannerState()
        } else {
            binding.cardPipOverlay.visibility = View.GONE
            binding.cardTopStatus.visibility = View.VISIBLE
            binding.btnMapPipMode.visibility = View.VISIBLE
            binding.cardMetricsBar.visibility = View.VISIBLE
            binding.cardFatigueOverlay.visibility = if (isOverlayActive) View.VISIBLE else View.GONE

            if (pendingReservationDialogAfterPip) {
                pendingReservationDialogAfterPip = false
                showReservationApprovedDialog()
            }
        }
    }

    private fun syncPipBannerState(secondsLeft: Long? = null) {
        if (isReservationCompleted) {
            val safeColor = ContextCompat.getColor(this, R.color.status_safe_green)
            binding.cardPipOverlay.strokeColor = safeColor
            binding.tvPipTitle.text = "✓ BT232 REZERVE"
            binding.tvPipTitle.setTextColor(safeColor)
            binding.tvPipSubtitle.visibility = View.VISIBLE
            binding.tvPipSubtitle.text = "12 km • 15 dk (Büyütmek için dokun)"
        } else if (isOverlayActive) {
            val dangerColor = ContextCompat.getColor(this, R.color.status_danger_red)
            binding.cardPipOverlay.strokeColor = dangerColor
            val secText = secondsLeft?.let { " (${it} sn)" } ?: ""
            binding.tvPipTitle.text = "YORGUNLUK!$secText"
            binding.tvPipTitle.setTextColor(dangerColor)
            binding.tvPipSubtitle.visibility = View.VISIBLE
            binding.tvPipSubtitle.text = "👍 Rezerve  |  ✋ Ertele"
        } else {
            val safeColor = ContextCompat.getColor(this, R.color.status_safe_green)
            binding.cardPipOverlay.strokeColor = safeColor
            binding.tvPipTitle.text = "SÜRÜŞ GÜVENLİ"
            binding.tvPipTitle.setTextColor(safeColor)
            binding.tvPipSubtitle.visibility = View.GONE
        }
    }

    private fun checkCameraPermissionAndStart() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            binding.cardPermissionRequest.visibility = View.GONE
            startFrontCameraWithAnalysis()
        } else {
            binding.cardPermissionRequest.visibility = View.VISIBLE
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startFrontCameraWithAnalysis() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()
            cameraProvider = provider

            val preview = Preview.Builder().build().also {
                it.surfaceProvider = binding.previewView.surfaceProvider
            }

            // Yüksek netlik ve akıcı performans dengesi için 720x960 (HD) kamera karesi hedefle
            val resolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(720, 960),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                )
                .build()

            val imageAnalysis = ImageAnalysis.Builder()
                .setResolutionSelector(resolutionSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also { analysis ->
                    analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                        processCameraFrame(imageProxy)
                    }
                }

            val selector = when {
                provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> {
                    isUsingFrontCamera = true
                    CameraSelector.DEFAULT_FRONT_CAMERA
                }
                provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> {
                    isUsingFrontCamera = false
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
                else -> null
            }

            if (selector == null) {
                Toast.makeText(this, "Kullanılabilir kamera bulunamadı.", Toast.LENGTH_LONG).show()
                return@addListener
            }

            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, selector, preview, imageAnalysis)
                isCameraReady = true
                updatePipParams()
            } catch (e: Exception) {
                Toast.makeText(
                    this,
                    "Kamera başlatılamadı: ${e.localizedMessage}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun processCameraFrame(imageProxy: ImageProxy) {
        val now = System.currentTimeMillis()
        if (isReservationCompleted ||
            now - lastFrameSentAtMs < FRAME_INTERVAL_MS ||
            !isFrameInFlight.compareAndSet(false, true)
        ) {
            imageProxy.close()
            return
        }

        lastFrameSentAtMs = now
        val requestMode = currentMode
        val resetFlag = if (shouldResetNextCounter) {
            shouldResetNextCounter = false
            true
        } else {
            false
        }

        val jpegBytes = try {
            ImageProxyUtils.imageProxyToJpegBytes(
                imageProxy = imageProxy,
                mirrorFrontCamera = isUsingFrontCamera
            )
        } catch (_: Exception) {
            null
        } finally {
            imageProxy.close()
        }

        if (jpegBytes == null) {
            isFrameInFlight.set(false)
            return
        }

        val serverUrl = appPreferences.getServerUrl()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val response = VisionApiClient.sendFrame(
                    baseUrl = serverUrl,
                    jpegBytes = jpegBytes,
                    mode = requestMode,
                    resetCounter = resetFlag
                )

                if (response.isSuccessful) {
                    val body = response.body()
                    if (body != null) {
                        val decodedBitmap = withContext(Dispatchers.Default) {
                            ImageProxyUtils.decodeBase64ToBitmap(body.annotatedImage)
                        }
                        withContext(Dispatchers.Main) {
                            if (!isFinishing && !isDestroyed && !isReservationCompleted) {
                                if (decodedBitmap != null) {
                                    binding.ivAnnotatedFrame.visibility = View.VISIBLE
                                    binding.ivAnnotatedFrame.setImageBitmap(decodedBitmap)
                                }
                                handleAnalyzeResponse(requestMode, body)
                            }
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        binding.tvActiveMode.text = "MOD: $currentMode • Sunucu HTTP ${response.code()}"
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) {
                        // Ağ geçici gecikirse donmuş kare yerine canlı kamera önizlemesini göster
                        binding.ivAnnotatedFrame.visibility = View.GONE
                        binding.tvActiveMode.text = "MOD: $currentMode • Sunucu bağlantısı bekleniyor"
                    }
                }
            } finally {
                isFrameInFlight.set(false)
            }
        }
    }

    private fun handleAnalyzeResponse(requestMode: String, body: AnalyzeResponse) {
        if (requestMode != currentMode) return

        if (currentMode == MODE_DRIVING) {
            binding.tvActiveMode.text = "MOD: DRIVING • Canlı EAR/MAR Takibi Aktif"
            binding.tvEarMetric.text = String.format(Locale.US, "Göz (EAR): %.2f", body.metrics.ear)
            binding.tvMarMetric.text = String.format(Locale.US, "Ağız (MAR): %.2f", body.metrics.mar)

            if (body.status == "FATIGUE" && !isOverlayActive) {
                openFatigueGestureOverlay()
            }
        } else if (currentMode == MODE_GESTURE) {
            binding.tvActiveMode.text = "MOD: GESTURE • El Komutu: ${body.metrics.gesture}"
            binding.tvEarMetric.text = "Komut: ${body.metrics.gesture}"
            binding.tvMarMetric.text = "Durum: ${body.status}"

            when (body.status) {
                "APPROVED" -> handleReservationApproved()
                "DISMISSED" -> dismissFatigueOverlayAndResumeDriving(
                    "Açık el algılandı: Uyarı ertelendi."
                )
            }
        }
    }

    private fun openFatigueGestureOverlay() {
        isOverlayActive = true
        shouldResetNextCounter = true
        currentMode = MODE_GESTURE
        updatePipParams()

        playTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 350)

        val dangerColor = ContextCompat.getColor(this, R.color.status_danger_red)
        binding.cardTopStatus.strokeColor = dangerColor
        binding.tvDrivingStatus.text = "Yorgunluk Algılandı!"
        binding.tvDrivingStatus.setTextColor(dangerColor)
        binding.tvActiveMode.text = "MOD: GESTURE • Temassız El Onayı Bekleniyor"

        if (!isInPictureInPictureMode) {
            binding.cardFatigueOverlay.visibility = View.VISIBLE
        }
        binding.progressOverlayCountdown.max = OVERLAY_TIMEOUT_MS.toInt()
        binding.progressOverlayCountdown.progress = OVERLAY_TIMEOUT_MS.toInt()
        binding.tvOverlayCountdown.text = "10 sn"
        syncPipBannerState(10L)

        overlayTimer?.cancel()
        overlayTimer = object : CountDownTimer(OVERLAY_TIMEOUT_MS, 100L) {
            override fun onTick(millisUntilFinished: Long) {
                binding.progressOverlayCountdown.progress = millisUntilFinished.toInt()
                val secondsLeft = ((millisUntilFinished + 999L) / 1000L).coerceAtLeast(1L)
                binding.tvOverlayCountdown.text = "${secondsLeft} sn"
                if (isInPictureInPictureMode) {
                    syncPipBannerState(secondsLeft)
                }
            }

            override fun onFinish() {
                if (isOverlayActive && !isReservationCompleted) {
                    dismissFatigueOverlayAndResumeDriving("Süre doldu, sürüş moduna dönüldü.")
                }
            }
        }.start()
    }

    private fun dismissFatigueOverlayAndResumeDriving(toastMessage: String) {
        if (!isOverlayActive) return
        overlayTimer?.cancel()
        isOverlayActive = false
        shouldResetNextCounter = true
        currentMode = MODE_DRIVING
        updatePipParams()

        binding.cardFatigueOverlay.visibility = View.GONE

        val safeColor = ContextCompat.getColor(this, R.color.status_safe_green)
        binding.cardTopStatus.strokeColor = safeColor
        binding.tvDrivingStatus.text = getString(R.string.driving_safe_banner)
        binding.tvDrivingStatus.setTextColor(safeColor)
        binding.tvActiveMode.text = "MOD: DRIVING • Canlı EAR/MAR Takibi Aktif"
        syncPipBannerState()

        Toast.makeText(this, toastMessage, Toast.LENGTH_SHORT).show()
    }

    private fun handleReservationApproved() {
        if (isReservationCompleted) return
        isReservationCompleted = true
        overlayTimer?.cancel()
        isOverlayActive = false
        updatePipParams()

        playTone(ToneGenerator.TONE_PROP_ACK, 300)
        binding.cardFatigueOverlay.visibility = View.GONE
        syncPipBannerState()

        if (isInPictureInPictureMode) {
            pendingReservationDialogAfterPip = true
            Toast.makeText(
                this,
                "Bluetech BT232 (120 kW DC) 15 dk rezerve edildi!",
                Toast.LENGTH_LONG
            ).show()
        } else {
            showReservationApprovedDialog()
        }
    }

    private fun showReservationApprovedDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Bluetech BT232 Rezerve Edildi")
            .setMessage(
                "Başparmak yukarı onayınız alındı!\n\n" +
                    "İstasyon: Bluetech BT232 - 120 kW DC\n" +
                    "Soket: Soket 1 • 15 dk Rezerve\n\n" +
                    "(Varış ve DC Şarj Esneme Koçu ekranları Aşama 3'te bağlanacaktır.)"
            )
            .setCancelable(false)
            .setPositiveButton("Ana Ekrana Dön") { _, _ ->
                finish()
            }
            .show()
    }

    private fun playTone(toneType: Int, durationMs: Int) {
        try {
            toneGenerator?.startTone(toneType, durationMs)
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        overlayTimer?.cancel()
        cameraProvider?.unbindAll()
        cameraExecutor.shutdown()
        try {
            unregisterReceiver(pipActionReceiver)
        } catch (_: Exception) {
        }
        try {
            toneGenerator?.release()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    companion object {
        private const val MODE_DRIVING = "DRIVING"
        private const val MODE_GESTURE = "GESTURE"
        private const val FRAME_INTERVAL_MS = 280L
        private const val OVERLAY_TIMEOUT_MS = 10_000L
        private const val ACTION_PIP_APPROVE = "com.bluetech.smartcharge.ACTION_PIP_APPROVE"
        private const val ACTION_PIP_DISMISS = "com.bluetech.smartcharge.ACTION_PIP_DISMISS"
    }
}
