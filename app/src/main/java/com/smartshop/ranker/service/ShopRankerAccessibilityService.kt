package com.smartshop.ranker.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.smartshop.ranker.MainActivity
import com.smartshop.ranker.R
import com.smartshop.ranker.data.AppDatabase
import com.smartshop.ranker.data.ProductRepository
import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.extraction.OcrScreenReader
import com.smartshop.ranker.extraction.ProductParser
import com.smartshop.ranker.extraction.TextBlock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.random.Random

class ShopRankerAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var repository: ProductRepository
    private lateinit var ocrReader: OcrScreenReader

    private var windowManager: WindowManager? = null
    private var overlayRoot: LinearLayout? = null
    private var statusTextView: TextView? = null
    private var autoToggleButton: Button? = null
    private var autoScanJob: Job? = null

    private var currentForegroundPackage: String = ""

    companion object {
        private const val CHANNEL_ID = "smartshop_copilot_channel"
        private const val NOTIFICATION_ID = 4102
        private const val MAX_AUTO_SCROLL_PAGES = 12
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        repository = ProductRepository(AppDatabase.getInstance(applicationContext).productDao())
        ocrReader = OcrScreenReader()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        ScanCoordinator.setServiceConnected(true)
        attachOverlayPill()
        observeCoordinator()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        currentForegroundPackage = pkg

        val isTargetShoppingApp = Marketplace.entries.any { it.packageName == pkg }
        overlayRoot?.visibility = if (isTargetShoppingApp) View.VISIBLE else View.GONE
    }

    override fun onInterrupt() {
        stopAutoScan(CoPilotState.PAUSED_MANUAL, "Interrupted by system")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanupResources()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanupResources()
        super.onDestroy()
    }

    private fun cleanupResources() {
        autoScanJob?.cancel()
        detachOverlayPill()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        if (::ocrReader.isInitialized) {
            runCatching { ocrReader.close() }
        }
        ScanCoordinator.setServiceConnected(false)
        serviceScope.cancel()
    }

    private fun observeCoordinator() {
        serviceScope.launch {
            ScanCoordinator.commands.collect { cmd ->
                when (cmd) {
                    ScanCommand.START_AUTO_SCAN -> startAutoScan()
                    ScanCommand.CAPTURE_CURRENT_SCREEN -> {
                        serviceScope.launch { captureCurrentScreenOnce() }
                    }
                    ScanCommand.PAUSE -> stopAutoScan(CoPilotState.PAUSED_MANUAL, "Paused")
                    ScanCommand.STOP_AND_RETURN -> {
                        stopAutoScan(CoPilotState.IDLE, "Scan complete")
                        returnToRankerApp()
                    }
                }
            }
        }

        serviceScope.launch {
            ScanCoordinator.coPilotState.collect { state ->
                refreshOverlayUi(state, ScanCoordinator.sessionCapturedCount.value)
            }
        }

        serviceScope.launch {
            ScanCoordinator.sessionCapturedCount.collect { count ->
                refreshOverlayUi(ScanCoordinator.coPilotState.value, count)
            }
        }
    }

    private fun startForegroundStatusIfAllowed() {
        runCatching {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "SmartShop Co-Pilot",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)

            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("SmartShop Co-Pilot Active")
                .setContentText("Captured ${ScanCoordinator.sessionCapturedCount.value} listings")
                .setOngoing(true)
                .build()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun startAutoScan() {
        if (autoScanJob?.isActive == true) return
        startForegroundStatusIfAllowed()
        ScanCoordinator.updateState(CoPilotState.SCANNING, "Scanning...")

        autoScanJob = serviceScope.launch {
            var pagesScanned = 0
            while (isActive && pagesScanned < MAX_AUTO_SCROLL_PAGES) {
                val safeToContinue = captureCurrentScreenOnce()
                if (!safeToContinue) {
                    return@launch
                }
                pagesScanned++
                if (pagesScanned >= MAX_AUTO_SCROLL_PAGES) {
                    ScanCoordinator.updateState(
                        CoPilotState.PAUSED_MANUAL,
                        "Reached $MAX_AUTO_SCROLL_PAGES pages — tap Auto for more or Rank"
                    )
                    return@launch
                }

                performHumanBezierScrollUp()
                val dwellMs = Random.nextLong(2600L, 4400L)
                delay(dwellMs)
            }
        }
    }

    private fun stopAutoScan(nextState: CoPilotState, message: String) {
        autoScanJob?.cancel()
        autoScanJob = null
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        ScanCoordinator.updateState(nextState, message)
    }

    private suspend fun captureCurrentScreenOnce(): Boolean {
        val activeMarketplace = detectActiveMarketplace()
        val keyword = ScanCoordinator.activeKeyword.value.ifBlank { "Live Scan" }

        // Layer 1: Fast Accessibility UI Tree Extraction
        val treeBlocks = collectAccessibilityBlocks()
        val captchaTrigger = ProductParser.detectCaptchaOrLogin(treeBlocks.map { it.text })
        if (captchaTrigger != null) {
            stopAutoScan(
                CoPilotState.PAUSED_CAPTCHA,
                "Verification detected ($captchaTrigger) — solve manually, then tap Auto"
            )
            return false
        }

        var parsed = withContext(Dispatchers.Default) {
            ProductParser.parseScreenBlocks(treeBlocks, activeMarketplace, keyword)
        }

        // Layer 2: Bundled ML Kit Chinese OCR Fallback for DinamicX / Canvas Views (API 30+)
        if (parsed.isEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bitmap = captureScreenBitmapApi30()
            if (bitmap != null) {
                try {
                    val ocrBlocks = withContext(Dispatchers.Default) {
                        ocrReader.extractBlocks(bitmap)
                    }
                    val ocrCaptcha = ProductParser.detectCaptchaOrLogin(ocrBlocks.map { it.text })
                    if (ocrCaptcha != null) {
                        stopAutoScan(
                            CoPilotState.PAUSED_CAPTCHA,
                            "Verification detected via OCR — solve manually, then resume"
                        )
                        return false
                    }
                    parsed = withContext(Dispatchers.Default) {
                        ProductParser.parseScreenBlocks(ocrBlocks, activeMarketplace, keyword)
                    }
                } finally {
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
            }
        }

        var newlyAdded = 0
        withContext(Dispatchers.IO) {
            for (candidate in parsed) {
                if (repository.saveOrMerge(candidate)) {
                    newlyAdded++
                }
            }
        }

        if (newlyAdded > 0) {
            ScanCoordinator.incrementCaptured(newlyAdded)
        }
        refreshOverlayUi(ScanCoordinator.coPilotState.value, ScanCoordinator.sessionCapturedCount.value)
        return true
    }

    private fun detectActiveMarketplace(): Marketplace {
        return Marketplace.entries.firstOrNull { it.packageName == currentForegroundPackage }
            ?: ScanCoordinator.activeMarketplace.value
    }

    private fun collectAccessibilityBlocks(): List<TextBlock> {
        val root = rootInActiveWindow ?: return emptyList()
        val out = mutableListOf<TextBlock>()
        val bounds = Rect()

        fun traverse(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40) return
            val label = node.text?.toString()?.trim().takeUnless { it.isNullOrEmpty() }
                ?: node.contentDescription?.toString()?.trim().takeUnless { it.isNullOrEmpty() }

            if (label != null && node.isVisibleToUser) {
                node.getBoundsInScreen(bounds)
                if (bounds.width() > 0 && bounds.height() > 0) {
                    out += TextBlock(label, bounds.left, bounds.top, bounds.right, bounds.bottom)
                }
            }
            val childCount = node.childCount
            for (i in 0 until childCount) {
                traverse(node.getChild(i), depth + 1)
            }
        }

        traverse(root, 0)
        return out
    }

    private suspend fun captureScreenBitmapApi30(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { cont ->
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(result: ScreenshotResult) {
                            val hwBuffer = result.hardwareBuffer
                            try {
                                val wrapped = Bitmap.wrapHardwareBuffer(hwBuffer, result.colorSpace)
                                if (wrapped == null) {
                                    if (cont.isActive) cont.resume(null)
                                    return
                                }
                                try {
                                    val softwareCopy = wrapped.copy(Bitmap.Config.ARGB_8888, false)
                                    if (cont.isActive) cont.resume(softwareCopy)
                                } finally {
                                    wrapped.recycle()
                                }
                            } catch (_: Throwable) {
                                if (cont.isActive) cont.resume(null)
                            } finally {
                                hwBuffer.close()
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                )
            } catch (_: SecurityException) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    private suspend fun performHumanBezierScrollUp() {
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels.toFloat()
        val height = metrics.heightPixels.toFloat()

        val startX = width * (0.45f + Random.nextFloat() * 0.14f)
        val startY = height * (0.76f + Random.nextFloat() * 0.06f)
        val endX = startX + (Random.nextFloat() - 0.5f) * (width * 0.08f)
        val endY = height * (0.24f + Random.nextFloat() * 0.07f)

        val ctrl1X = startX + (Random.nextFloat() - 0.5f) * 60f
        val ctrl1Y = startY - (startY - endY) * 0.33f
        val ctrl2X = endX + (Random.nextFloat() - 0.5f) * 60f
        val ctrl2Y = startY - (startY - endY) * 0.68f

        val path = Path().apply {
            moveTo(startX, startY)
            cubicTo(ctrl1X, ctrl1Y, ctrl2X, ctrl2Y, endX, endY)
        }

        val durationMs = Random.nextLong(420L, 680L)
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()

        suspendCancellableCoroutine<Unit> { cont ->
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(Unit)
                    }
                },
                null
            )
            if (!dispatched && cont.isActive) {
                cont.resume(Unit)
            }
        }
    }

    private fun attachOverlayPill() {
        if (overlayRoot != null) return
        val wm = windowManager ?: return

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(22, 14, 22, 14)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6111827"))
                cornerRadius = 48f
            }
            visibility = View.GONE
        }

        val status = TextView(this).apply {
            text = "0 items"
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding(0, 0, 16, 0)
        }

        fun makePillButton(label: String, bgHex: String, onClick: () -> Unit): Button {
            return Button(this).apply {
                text = label
                textSize = 11f
                isAllCaps = false
                setTextColor(Color.WHITE)
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                setPadding(20, 10, 20, 10)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(bgHex))
                    cornerRadius = 32f
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(6, 0, 6, 0) }
                setOnClickListener { onClick() }
            }
        }

        val captureBtn = makePillButton("Capture", "#1A73E8") {
            ScanCoordinator.sendCommand(ScanCommand.CAPTURE_CURRENT_SCREEN)
        }
        val autoBtn = makePillButton("Auto", "#0F9D58") {
            if (ScanCoordinator.coPilotState.value == CoPilotState.SCANNING) {
                ScanCoordinator.sendCommand(ScanCommand.PAUSE)
            } else {
                ScanCoordinator.sendCommand(ScanCommand.START_AUTO_SCAN)
            }
        }
        val rankBtn = makePillButton("Rank", "#D93025") {
            ScanCoordinator.sendCommand(ScanCommand.STOP_AND_RETURN)
        }

        container.addView(status)
        container.addView(captureBtn)
        container.addView(autoBtn)
        container.addView(rankBtn)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 110
        }

        runCatching {
            wm.addView(container, params)
            overlayRoot = container
            statusTextView = status
            autoToggleButton = autoBtn
        }
    }

    private fun refreshOverlayUi(state: CoPilotState, count: Int) {
        statusTextView?.text = when (state) {
            CoPilotState.SCANNING -> "Scanning ($count)"
            CoPilotState.PAUSED_CAPTCHA -> "Verify! ($count)"
            CoPilotState.PAUSED_MANUAL -> "Ready ($count)"
            CoPilotState.IDLE -> "$count items"
        }
        autoToggleButton?.text = if (state == CoPilotState.SCANNING) "Pause" else "Auto"
    }

    private fun detachOverlayPill() {
        val view = overlayRoot ?: return
        runCatching { windowManager?.removeViewImmediate(view) }
        overlayRoot = null
        statusTextView = null
        autoToggleButton = null
    }

    private fun returnToRankerApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { startActivity(intent) }
    }
}
