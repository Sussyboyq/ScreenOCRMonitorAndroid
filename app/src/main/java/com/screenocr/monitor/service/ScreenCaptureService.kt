
package com.screenocr.monitor.service

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.screenocr.monitor.DashboardActivity
import com.screenocr.monitor.automation.AutomationRepository
import com.screenocr.monitor.automation.AutomationRunner
import com.screenocr.monitor.automation.AutomationState
import com.screenocr.monitor.automation.VisualTarget
import com.screenocr.monitor.vision.RegionSampler
import com.screenocr.monitor.R
import com.screenocr.monitor.model.AppConfig
import com.screenocr.monitor.model.MatchMode
import com.screenocr.monitor.ocr.MLKitOcrEngine
import com.screenocr.monitor.ocr.MatchEvaluator
import com.screenocr.monitor.utils.PreferencesManager
import kotlinx.coroutines.*
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.*

class ScreenCaptureService : LifecycleService() {

    private lateinit var mediaProjectionManager: MediaProjectionManager

    private var mediaProjection: MediaProjection? = null
    private var mediaProjectionCallback: MediaProjection.Callback? = null

    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private lateinit var prefs: PreferencesManager
    private lateinit var alarmPlayer: AlarmPlayer

    private val ocrEngine = MLKitOcrEngine()

    private var screenWidth = 1080
    private var screenHeight = 2400
    private var screenDensity = 400

    @Volatile
    var isMonitoring = false
        private set

    private var monitoringJob: Job? = null
    private var appConfig = AppConfig()
    private var lastMatchedText = ""
    private var lastAlertTime = 0L

    // Confined to the monitoring coroutine: lets static screens (no new frame) keep feeding automation
    // without re-running OCR.
    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private var lastFrame: Bitmap? = null
    private var lastOcrText: String? = null

    private class SampleRequest(val target: VisualTarget, val result: CompletableDeferred<FloatArray?>)
    @Volatile private var sampleRequest: SampleRequest? = null

    companion object {
        const val CHANNEL_ID = "screen_ocr_monitor_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "ACTION_STOP"
        const val ACTION_SILENCE = "ACTION_SILENCE"

        const val EXTRA_RESULT_CODE = "EXTRA_RESULT_CODE"
        const val EXTRA_DATA = "EXTRA_DATA"

        var instance: ScreenCaptureService? = null
            private set

        var onLogReceived:
            ((time: String, message: String, tag: String) -> Unit)? = null

        var onStatusChanged:
            ((isMonitoring: Boolean, isAlarmRinging: Boolean) -> Unit)? = null
    }

    private val displayListener = object : DisplayManager.DisplayListener {

        override fun onDisplayAdded(displayId: Int) {}

        override fun onDisplayRemoved(displayId: Int) {}

        override fun onDisplayChanged(displayId: Int) {
            if (!isMonitoring) return

            val oldWidth = screenWidth
            val oldHeight = screenHeight
            val oldDensity = screenDensity

            updateScreenDimensions()

            if (
                screenWidth != oldWidth ||
                screenHeight != oldHeight ||
                screenDensity != oldDensity
            ) {
                log(
                    "Display dimensions changed. Updating capture.",
                    "INFO"
                )
                reinitVirtualDisplay()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        instance = this

        prefs = PreferencesManager(this)
        appConfig = prefs.loadConfig()

        alarmPlayer = AlarmPlayer(this)

        alarmPlayer.onAlarmStateChanged = { ringing ->
            lifecycleScope.launch(Dispatchers.Main) {
                updateNotification()

                onStatusChanged?.invoke(isMonitoring, ringing)

                OverlayService.instance?.updateStatusUI(
                    isMonitoring,
                    ringing,
                    if (ringing) "ALARM RINGING"
                    else if (isMonitoring) "Monitoring"
                    else "Stopped"
                )
            }
        }

        mediaProjectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE)
                    as MediaProjectionManager

        updateScreenDimensions()

        val displayManager =
            getSystemService(Context.DISPLAY_SERVICE) as DisplayManager

        displayManager.registerDisplayListener(
            displayListener,
            Handler(Looper.getMainLooper())
        )

        createNotificationChannel()
    }

    private fun updateScreenDimensions() {
        val windowManager =
            getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val metrics = DisplayMetrics()

        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)

        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels
        screenDensity = metrics.densityDpi

        log(
            "Updated dimensions: $screenWidth x $screenHeight ($screenDensity dpi)",
            "INFO"
        )
    }

    @SuppressLint("WrongConstant")
    private fun initMediaProjection(
        resultCode: Int,
        data: Intent
    ): Boolean {

        synchronized(this) {
            var newReader: ImageReader? = null

            try {
                releaseMediaProjection()

                val projection =
                    mediaProjectionManager.getMediaProjection(
                        resultCode,
                        data
                    ) ?: throw IllegalStateException(
                        "MediaProjection could not be initialized"
                    )

                mediaProjection = projection

                val callback = object : MediaProjection.Callback() {

                    override fun onStop() {
                        log(
                            "MediaProjection stopped by system.",
                            "ERROR"
                        )
                        synchronized(this@ScreenCaptureService) {
                            if (mediaProjection !== projection) return

                            AutomationState.setCaptureError(
                                "Android stopped screen capture (for example the system 'Stop sharing' button, " +
                                    "or the screen was locked). Press START again."
                            )

                            virtualDisplay?.release()
                            virtualDisplay = null

                            imageReader?.close()
                            imageReader = null

                            mediaProjection = null
                            mediaProjectionCallback = null
                        }

                        stopMonitoring()
                        stopSelf()
                    }
                }

                mediaProjectionCallback = callback

                projection.registerCallback(
                    callback,
                    Handler(Looper.getMainLooper())
                )

                newReader = ImageReader.newInstance(
                    screenWidth,
                    screenHeight,
                    PixelFormat.RGBA_8888,
                    2
                )

                val newDisplay = projection.createVirtualDisplay(
                    "ScreenOCRMonitorDisplay",
                    screenWidth,
                    screenHeight,
                    screenDensity,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    newReader.surface,
                    null,
                    null
                ) ?: throw IllegalStateException(
                    "Virtual display creation failed"
                )

                imageReader = newReader
                virtualDisplay = newDisplay
                newReader = null

                log(
                    "Screen capture initialized successfully: " +
                        "$screenWidth x $screenHeight",
                    "INFO"
                )

                return true

            } catch (e: Exception) {
                newReader?.close()

                releaseMediaProjection()

                log(
                    "MediaProjection initialization error: ${e.message}",
                    "ERROR"
                )
                AutomationState.setCaptureError("Screen capture could not start: ${e.message}")

                return false
            }
        }
    }

    private fun releaseMediaProjection() {
        synchronized(this) {
            val oldProjection = mediaProjection
            val oldCallback = mediaProjectionCallback

            mediaProjection = null
            mediaProjectionCallback = null

            try {
                if (oldProjection != null && oldCallback != null) {
                    oldProjection.unregisterCallback(oldCallback)
                }
            } catch (_: Exception) {}

            try {
                virtualDisplay?.release()
            } catch (_: Exception) {}

            virtualDisplay = null

            try {
                imageReader?.close()
            } catch (_: Exception) {}

            imageReader = null

            try {
                oldProjection?.stop()
            } catch (_: Exception) {}
        }
    }

    private fun reinitVirtualDisplay() {
        synchronized(this) {
            if (mediaProjection == null || virtualDisplay == null) {
                log(
                    "Cannot resize: screen capture is not initialized.",
                    "ERROR"
                )
                return
            }

            var newReader: ImageReader? = null

            try {
                newReader = ImageReader.newInstance(
                    screenWidth,
                    screenHeight,
                    PixelFormat.RGBA_8888,
                    2
                )

                virtualDisplay?.resize(
                    screenWidth,
                    screenHeight,
                    screenDensity
                )

                virtualDisplay?.setSurface(newReader.surface)

                val oldReader = imageReader
                imageReader = newReader
                newReader = null

                oldReader?.close()

                log(
                    "Virtual display resized successfully.",
                    "INFO"
                )

            } catch (e: Exception) {
                newReader?.close()

                log(
                    "Virtual display resize error: ${e.message}",
                    "ERROR"
                )
            }
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        super.onStartCommand(intent, flags, startId)

        when (intent?.action) {

            ACTION_START -> {

                if (isMonitoring) {
                    stopMonitoring()
                }

                val resultCode = intent.getIntExtra(
                    EXTRA_RESULT_CODE,
                    Activity.RESULT_CANCELED
                )

                val data: Intent? =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(
                            EXTRA_DATA,
                            Intent::class.java
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(EXTRA_DATA)
                    }

                if (
                    resultCode == Activity.RESULT_OK &&
                    data != null
                ) {

                    startForegroundWithNotification()

                    if (initMediaProjection(resultCode, data)) {
                        startMonitoring()
                    } else {
                        log(
                            "Monitoring not started because screen capture failed.",
                            "ERROR"
                        )
                        stopSelf()
                    }

                } else {
                    log(
                        "Screen capture permission was not provided.",
                        "ERROR"
                    )
                    AutomationState.setCaptureError("Screen capture permission was not granted.")
                    stopSelf()
                }
            }

            ACTION_STOP -> {
                stopMonitoring()
                stopSelf()
            }

            ACTION_SILENCE -> {
                stopAlarm()
            }
        }

        return START_NOT_STICKY
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Screen OCR Monitoring Service",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description =
                "Shows live OCR monitoring status and alarm alerts"
        }

        val manager =
            getSystemService(NotificationManager::class.java)

        manager.createNotificationChannel(channel)
    }

    private fun startForegroundWithNotification() {
        val notification =
            buildNotification("Monitoring active", false)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(
        statusText: String,
        isAlarmRinging: Boolean
    ): Notification {

        val mainIntent = Intent(this, DashboardActivity::class.java)

        val pMain = PendingIntent.getActivity(
            this,
            0,
            mainIntent,
            PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent =
            Intent(this, ScreenCaptureService::class.java).apply {
                action = ACTION_STOP
            }

        val pStop = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE
        )

        val silenceIntent =
            Intent(this, ScreenCaptureService::class.java).apply {
                action = ACTION_SILENCE
            }

        val pSilence = PendingIntent.getService(
            this,
            2,
            silenceIntent,
            PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_crop)
            .setContentTitle("Screen OCR Monitor")
            .setContentText(statusText)
            .setContentIntent(pMain)
            .setOngoing(true)
            .addAction(R.drawable.ic_stop, "Stop", pStop)

        if (isAlarmRinging) {
            builder.addAction(
                R.drawable.ic_silence,
                "Silence Alarm",
                pSilence
            )

            builder.setContentText("TARGET MATCHED! Alarm Ringing!")
            builder.setPriority(NotificationCompat.PRIORITY_HIGH)
        }

        return builder.build()
    }

    private fun updateNotification() {
        lifecycleScope.launch(Dispatchers.Main) {
            val manager =
                getSystemService(Context.NOTIFICATION_SERVICE)
                        as NotificationManager

            val notification = buildNotification(
                if (isMonitoring) "Monitoring active"
                else "Monitoring stopped",
                alarmPlayer.isAlarmRinging
            )

            manager.notify(NOTIFICATION_ID, notification)
        }
    }

    fun startMonitoring() {
        if (isMonitoring) return

        if (imageReader == null || virtualDisplay == null) {
            log(
                "Cannot start: screen capture is not initialized.",
                "ERROR"
            )
            return
        }

        if (!::prefs.isInitialized) {
            prefs = PreferencesManager(this)
        }

        appConfig = prefs.loadConfig()

        val hasAutomation = AutomationRepository.snapshot(this).any { it.enabled }
        if (appConfig.preset.isBlank() && !hasAutomation) {
            log(
                "Add something to watch for (OCR Settings) or enable a sequence in Automation Studio before starting.",
                "ERROR"
            )
            AutomationState.setCaptureError("Nothing to do yet: add text to watch for, or enable a sequence.")
            // Screen capture was already granted and started; release it so no stray screen-sharing session is left running.
            stopMonitoring()
            return
        }

        isMonitoring = true
        // Keeps the CPU running so waits and reading don't freeze when the phone tries to sleep.
        try {
            if (wakeLock?.isHeld != true) {
                val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
                wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "ScreenOCR:monitoring").apply {
                    acquire(12 * 60 * 60 * 1000L)
                }
            }
        } catch (e: Exception) { log("Could not keep the CPU awake: ${e.message}", "ERROR") }
        AutomationState.setMonitoring(true)
        AutomationState.setCaptureError(null)
        AutomationState.setOcrStatus("Starting…")
        // Starting monitoring is the user's request to run automation, so clear any earlier "Stop all".
        AutomationRunner.resumeNormal()

        log(
            "Started monitoring. Targets: '${appConfig.preset}' " +
                "[${appConfig.matchMode.displayName}]",
            "INFO"
        )

        lifecycleScope.launch(Dispatchers.Main) {
            android.widget.Toast.makeText(
                this@ScreenCaptureService,
                "Monitoring Started",
                android.widget.Toast.LENGTH_SHORT
            ).show()

            updateNotification()

            onStatusChanged?.invoke(
                true,
                alarmPlayer.isAlarmRinging
            )

            OverlayService.instance?.updateStatusUI(
                true,
                alarmPlayer.isAlarmRinging,
                "Monitoring..."
            )
        }

        monitoringJob?.cancel()

        monitoringJob =
            lifecycleScope.launch(Dispatchers.Default) {
              try {
                while (isMonitoring && isActive) {

                    try {
                        val frameBitmap = captureScreenRegion()

                        if (frameBitmap == null) {
                            // Screen unchanged since last frame: reuse the last reading instead of re-running OCR.
                            val cachedText = lastOcrText
                            val cachedFrame = lastFrame
                            if (cachedText != null && cachedFrame != null && !cachedFrame.isRecycled) {
                                AutomationRunner.onOcrText(this@ScreenCaptureService, cachedText, cachedFrame)
                            }
                            fulfilSampleRequest(cachedFrame)
                        }

                        if (frameBitmap != null) {

                            try {
                                val ocrText =
                                    ocrEngine.recognizeText(frameBitmap)
                                lastOcrText = ocrText
                                if (lastFrame !== frameBitmap) lastFrame?.recycle()
                                lastFrame = frameBitmap
                                fulfilSampleRequest(frameBitmap)

                                val cleanDisplay =
                                    ocrText.replace('\n', ' ').trim()

                                val previewText =
                                    if (cleanDisplay.isBlank()) {
                                        "Reading..."
                                    } else {
                                        cleanDisplay
                                    }

                                withContext(Dispatchers.Main) {
                                    OverlayService.instance?.updateStatusUI(
                                        isMonitoring,
                                        alarmPlayer.isAlarmRinging,
                                        "Monitoring",
                                        previewText
                                    )
                                }

                                // Feed every OCR frame, including blank frames, so a user-enabled
                                // continuous normal sequence can start without visible text.
                                AutomationRunner.onOcrText(this@ScreenCaptureService, ocrText, frameBitmap)

                                if (ocrText.isNotBlank()) {
                                    val displayText =
                                        if (cleanDisplay.length > 60) {
                                            cleanDisplay.substring(0, 57) + "..."
                                        } else {
                                            cleanDisplay
                                        }

                                    log(
                                        "OCR: \"$displayText\"",
                                        "OCR"
                                    )

                                    val matchedTarget =
                                        MatchEvaluator.findMatchedTarget(
                                            text = ocrText,
                                            preset = appConfig.preset,
                                            mode = appConfig.matchMode,
                                            caseSensitive = appConfig.caseSensitive,
                                            fuzzyThreshold = appConfig.fuzzyThreshold
                                        )

                                    if (matchedTarget != null) {

                                        if (
                                            appConfig.matchMode in listOf(
                                                MatchMode.HIGHER_THAN,
                                                MatchMode.LOWER_THAN,
                                                MatchMode.EQUAL_TO,
                                                MatchMode.HIGHER_OR_EQUAL,
                                                MatchMode.LOWER_OR_EQUAL
                                            )
                                        ) {
                                            val nums =
                                                MatchEvaluator.extractNumbers(
                                                    ocrText
                                                )

                                            log(
                                                "Numeric Match Triggered! " +
                                                    "Found: $nums vs Target: $matchedTarget",
                                                "INFO"
                                            )
                                        }

                                        val now = System.currentTimeMillis()
                                        val cooldownMs =
                                            appConfig.cooldownSec * 1000L

                                        val shouldAlert =
                                            (!appConfig.alertOnce ||
                                                ocrText != lastMatchedText) &&
                                                (now - lastAlertTime > cooldownMs)

                                        if (shouldAlert) {
                                            lastMatchedText = ocrText
                                            lastAlertTime = now

                                            log(
                                                "MATCH DETECTED " +
                                                    "[${appConfig.matchMode.displayName}]: " +
                                                    "'$matchedTarget' found in \"$displayText\"",
                                                "MATCH"
                                            )

                                            triggerMatchAlert(matchedTarget)
                                        }
                                    }
                                }

                            } catch (e: Exception) {
                                // Do not keep a half-processed frame around.
                                if (lastFrame === frameBitmap) lastFrame = null
                                frameBitmap.recycle()
                                throw e
                            }
                        }

                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        log(
                            "OCR Loop error: ${e.message}",
                            "ERROR"
                        )
                        AutomationState.setOcrStatus("Problem: ${e.message}")
                    }

                    val pollDelay =
                        (maxOf(0.2, appConfig.pollInterval) * 1000).toLong()

                    delay(pollDelay)
                }
              } finally {
                lastFrame?.recycle()
                lastFrame = null
                lastOcrText = null
                sampleRequest?.result?.complete(null)
              }
            }
    }

    private fun fulfilSampleRequest(frame: Bitmap?) {
        val req = sampleRequest ?: return
        sampleRequest = null
        req.result.complete(if (frame != null && !frame.isRecycled) RegionSampler.profileOf(frame, req.target) else null)
    }

    private fun captureScreenRegion(): Bitmap? {
        synchronized(this) {
            val reader = imageReader ?: return null
            var image: Image? = null

            try {
                image = reader.acquireLatestImage()
                    ?: return null

                val plane = image.planes[0]
                val buffer: ByteBuffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride

                val actualBufferWidth = rowStride / pixelStride

                val fullBitmap = Bitmap.createBitmap(
                    actualBufferWidth,
                    screenHeight,
                    Bitmap.Config.ARGB_8888
                )

                fullBitmap.copyPixelsFromBuffer(buffer)

                val region = appConfig.selectedRegion

                // Crop only when a valid region is selected.
                if (
                    appConfig.showBorder &&
                    region != null &&
                    region.width() > 5 &&
                    region.height() > 5
                ) {
                    val safeLeft = maxOf(
                        0,
                        minOf(region.left, screenWidth - 1)
                    )

                    val safeTop = maxOf(
                        0,
                        minOf(region.top, screenHeight - 1)
                    )

                    val safeWidth = minOf(
                        region.width(),
                        screenWidth - safeLeft
                    )

                    val safeHeight = minOf(
                        region.height(),
                        screenHeight - safeTop
                    )

                    if (safeWidth > 5 && safeHeight > 5) {
                        val cropped = Bitmap.createBitmap(
                            fullBitmap,
                            safeLeft,
                            safeTop,
                            safeWidth,
                            safeHeight
                        )

                        fullBitmap.recycle()
                        return cropped
                    }
                }

                // No valid selected region: use the full screen.
                val screenOnly = Bitmap.createBitmap(
                    fullBitmap,
                    0,
                    0,
                    screenWidth,
                    screenHeight
                )

                fullBitmap.recycle()
                return screenOnly

            } catch (e: Exception) {
                log(
                    "Screen capture frame error: ${e.message}",
                    "ERROR"
                )
                return null

            } finally {
                image?.close()
            }
        }
    }

    /**
     * Returns the colour fingerprint of [target]'s region in the most recent screen image, or null
     * (with the reason reported in [AutomationState]) if monitoring isn't running or nothing is ready.
     */
    suspend fun sampleColorProfile(target: VisualTarget): FloatArray? {
        if (!isMonitoring) {
            AutomationState.reportError("Start monitoring first so the app can see the screen.")
            return null
        }
        val req = SampleRequest(target, CompletableDeferred())
        sampleRequest = req
        val result = withTimeoutOrNull(6000L) { req.result.await() }
        if (sampleRequest === req) sampleRequest = null
        if (result == null) AutomationState.reportError("Could not read the screen. Make sure monitoring is running and try again.")
        return result
    }

    fun triggerAutomationAlarm() {
        alarmPlayer.triggerAlarm(continuous = false, beepIntervalSeconds = 0.8)
    }

    fun stopAutomationAlarm() {
        alarmPlayer.stopAlarm()
    }

    private fun triggerMatchAlert(matchedTarget: String) {
        alarmPlayer.triggerAlarm(
            appConfig.continuousBeep,
            appConfig.beepInterval
        )

        com.screenocr.monitor.firebase.FirebaseSyncManager
            .getInstance(this)
            .pushAlert("Target matched: $matchedTarget")
    }

    fun stopMonitoring() {
        if (!isMonitoring && mediaProjection == null) return

        isMonitoring = false
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) { }
        wakeLock = null
        AutomationState.setMonitoring(false)
        AutomationState.setOcrStatus("Not running")
        AutomationRunner.stop()

        monitoringJob?.cancel()
        monitoringJob = null

        releaseMediaProjection()

        stopAlarm()

        log("Stopped monitoring.", "INFO")

        lifecycleScope.launch(Dispatchers.Main) {
            android.widget.Toast.makeText(
                this@ScreenCaptureService,
                "Monitoring Stopped",
                android.widget.Toast.LENGTH_SHORT
            ).show()

            updateNotification()

            onStatusChanged?.invoke(false, false)

            OverlayService.instance?.updateStatusUI(
                false,
                false,
                "Stopped"
            )
        }
    }

    fun stopAlarm() {
        if (::alarmPlayer.isInitialized) {
            alarmPlayer.stopAlarm()
        }

        log("Alarm silenced.", "INFO")
        updateNotification()
    }

    fun updateRegion(rect: Rect?) {
        appConfig.selectedRegion = rect
        appConfig.showBorder = (rect != null)

        log(
            if (rect != null) {
                "Region updated: (${rect.left},${rect.top}) - " +
                    "${rect.width()}x${rect.height()}px"
            } else {
                "Region set to Full Screen"
            },
            "INFO"
        )
    }

    fun updateConfig(config: AppConfig) {
        this.appConfig = config
    }

    private fun log(message: String, tag: String) {
        lifecycleScope.launch(Dispatchers.Main) {
            val time = SimpleDateFormat(
                "HH:mm:ss",
                Locale.getDefault()
            ).format(Date())

            onLogReceived?.invoke(time, message, tag)
        }
    }

    override fun onDestroy() {
        stopMonitoring()

        val displayManager =
            getSystemService(Context.DISPLAY_SERVICE) as DisplayManager

        displayManager.unregisterDisplayListener(displayListener)

        if (::alarmPlayer.isInitialized) {
            alarmPlayer.release()
        }

        releaseMediaProjection()

        ocrEngine.close()

        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) { }
        wakeLock = null
        AutomationState.setMonitoring(false)
        instance = null

        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }
}
