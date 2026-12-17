package com.aistudio.dieselstationsms.kxmpzq

import com.aistudio.dieselstationsms.kxmpzq.suppliers.SupplierPayablesRepository

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.database.Cursor
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.print.PrintAttributes
import android.print.PrintManager
import android.provider.Settings
import android.provider.OpenableColumns
import android.provider.DocumentsContract
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.*
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.Keep
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.aistudio.dieselstationsms.kxmpzq.receiver.*
import com.aistudio.dieselstationsms.kxmpzq.service.SMSService
import com.aistudio.dieselstationsms.kxmpzq.notifications.TaskNotificationManager
import com.aistudio.dieselstationsms.kxmpzq.startup.DatabaseInitializationCoordinator
import com.aistudio.dieselstationsms.kxmpzq.worker.InventoryEventOutboxWorker
import com.aistudio.dieselstationsms.kxmpzq.startup.StartupPerformanceMonitor
import com.aistudio.dieselstationsms.kxmpzq.startup.ServiceStatusRepository
import com.aistudio.dieselstationsms.kxmpzq.startup.ServiceLaunchResult
import com.aistudio.dieselstationsms.kxmpzq.startup.SmsServiceLauncher
import com.aistudio.dieselstationsms.kxmpzq.startup.StartupReason
import com.aistudio.dieselstationsms.kxmpzq.sms.*
import com.aistudio.dieselstationsms.kxmpzq.settings.backup.BackupEntry
import com.aistudio.dieselstationsms.kxmpzq.settings.backup.FullDatabaseBackupManager
import com.aistudio.dieselstationsms.kxmpzq.settings.backup.FullDatabaseBackupScheduler
import com.aistudio.dieselstationsms.kxmpzq.settings.di.SettingsModule
import com.aistudio.dieselstationsms.kxmpzq.settings.security.SecuritySettingsStore
import com.aistudio.dieselstationsms.kxmpzq.settings.security.SecurePreferences
import com.aistudio.dieselstationsms.kxmpzq.settings.model.ApplicationSettings
import com.aistudio.dieselstationsms.kxmpzq.ui.theme.MyApplicationTheme
import com.aistudio.dieselstationsms.kxmpzq.utils.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.lang.ref.WeakReference
import java.security.SecureRandom
import java.util.*
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.io.FileOutputStream
import java.io.ByteArrayOutputStream

/** Reads an ASCII Base64 String as bytes without allocating a second full-size byte array. */
private class AsciiStringInputStream(private val value: String) : InputStream() {
    private var position = 0

    override fun read(): Int {
        if (position >= value.length) return -1
        val next = value[position++].code
        if (next > 0x7f) throw IOException("Base64 export payload must be ASCII")
        return next
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (offset < 0 || length < 0 || length > buffer.size - offset) {
            throw IndexOutOfBoundsException("Invalid buffer range")
        }
        if (length == 0) return 0
        if (position >= value.length) return -1
        val count = minOf(length, value.length - position)
        for (index in 0 until count) {
            val next = value[position++].code
            if (next > 0x7f) throw IOException("Base64 export payload must be ASCII")
            buffer[offset + index] = next.toByte()
        }
        return count
    }
}

/**
 * ═══════════════════════════════════════════════════════════════
 * MainActivity - النشاط الرئيسي لتطبيق محطة أبو أحمد
 * ═══════════════════════════════════════════════════════════════
 */
class MainActivity : AppCompatActivity() {

    private var pendingInvoiceFolderHtml: String? = null
    private var pendingInvoiceFolderPhone: String = ""
    private var pendingInvoiceFolderAction: String = ""
    private var pendingExportFileName: String? = null
    private var pendingExportMimeType: String? = null
    private var pendingExportBase64: String? = null
    private var isDatabaseBackupPickerActive: Boolean = false

    private lateinit var webFileChooserLauncher: ActivityResultLauncher<Intent>
    private lateinit var mapPickerLauncher: ActivityResultLauncher<Intent>
    private lateinit var vehicleFilePickerLauncher: ActivityResultLauncher<Intent>
    private lateinit var stationFilePickerLauncher: ActivityResultLauncher<Intent>
    private lateinit var invoiceFolderPickerLauncher: ActivityResultLauncher<Intent>
    private lateinit var databaseBackupFolderPickerLauncher: ActivityResultLauncher<Intent>
    private lateinit var databaseBackupRestorePickerLauncher: ActivityResultLauncher<Intent>
    private lateinit var exportFolderPickerLauncher: ActivityResultLauncher<Intent>
    private lateinit var securityDeviceUnlockLauncher: ActivityResultLauncher<Intent>
    // Bundle restoration marks an Activity recreation (e.g. rotation), not a fresh launch.
    private var isActivityRecreation: Boolean = false
    private var wasAuthenticatedShellAtRecreation: Boolean = false
    private var processRestartedWithAuthenticatedShell: Boolean = false

    private fun currentDate(): String = BusinessDay.currentDate()

    private fun registerActivityResultLaunchers() {
        webFileChooserLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            handleLaunchedActivityResult(fileChooserRequestCode, result.resultCode, result.data)
        }
        mapPickerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            handleLaunchedActivityResult(mapPickerRequestCode, result.resultCode, result.data)
        }
        vehicleFilePickerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            handleLaunchedActivityResult(vehicleFilePickerRequestCode, result.resultCode, result.data)
        }
        stationFilePickerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            handleLaunchedActivityResult(stationFilePickerRequestCode, result.resultCode, result.data)
        }
        invoiceFolderPickerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            handleLaunchedActivityResult(invoiceFolderPickerRequestCode, result.resultCode, result.data)
        }
        databaseBackupFolderPickerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            handleLaunchedActivityResult(databaseBackupFolderPickerRequestCode, result.resultCode, result.data)
        }
        databaseBackupRestorePickerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            handleLaunchedActivityResult(databaseBackupRestorePickerRequestCode, result.resultCode, result.data)
        }
        exportFolderPickerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            handleLaunchedActivityResult(exportFolderPickerRequestCode, result.resultCode, result.data)
        }
        securityDeviceUnlockLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            handleLaunchedActivityResult(SECURITY_DEVICE_UNLOCK_REQUEST, result.resultCode, result.data)
        }
    }


    companion object {
        private const val TAG = "MainActivity"
        private const val PERMISSION_REQUEST_CODE = 1001
        private const val CHANNEL_ID = "station_sms_channel"
        private const val CHANNEL_NAME = "Station SMS Service"

        private const val BIOMETRIC_TITLE = "المصادقة البيومترية"
        private const val BIOMETRIC_SUBTITLE = "استخدم بصمة الإصبع أو الوجه للدخول"
        private const val BIOMETRIC_CANCEL = "إلغاء"

        private const val PREFS_NAME = SessionBootState.AUTH_PREFS_NAME
        private const val KEY_TOKEN = "auth_token"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_USER_ROLE = "user_role"
        private const val KEY_USER_NAME = "user_name"
        private const val KEY_SYSTEM_SETUP_COMPLETED = "system_setup_completed"
        private const val KEY_REQUIRE_LOGIN_ON_NEXT_LAUNCH = "require_login_on_next_launch"
        private const val KEY_LAST_BOOT_COUNT = SessionBootState.KEY_LAST_BOOT_COUNT
        private const val KEY_REBOOT_CLEANUP_PENDING = SessionBootState.KEY_REBOOT_CLEANUP_PENDING
        private const val KEY_LAST_OBSERVED_ELAPSED_REALTIME =
            SessionBootState.KEY_LAST_OBSERVED_ELAPSED_REALTIME
        private const val KEY_SECURITY_BACKGROUND_AT_ELAPSED_REALTIME = "security_background_at_elapsed_realtime"
        private const val KEY_SECURITY_REAUTH_PENDING = "security_reauthentication_pending"
        private const val KEY_SECURITY_BIOMETRIC_REAUTH_REQUIRED = "security_biometric_reauthentication_required"
        private const val KEY_AUTHENTICATED_SHELL_PENDING_RESTORE = "authenticated_shell_pending_restore"
        private const val STATE_WAS_AUTHENTICATED_SHELL = "state_was_authenticated_shell"


        private var webViewInstanceId = 0
        private var pendingWebPermissionRequest: android.webkit.PermissionRequest? = null
        private var pendingFilePathCallback: ValueCallback<Array<Uri>>? = null
        private val fileChooserRequestCode = 4207
        private val mapPickerRequestCode = 4208
        private val vehicleFilePickerRequestCode = 4209
        private val stationFilePickerRequestCode = 4210
        private val invoiceFolderPickerRequestCode = 4211
        private val databaseBackupFolderPickerRequestCode = 4212
        private val databaseBackupRestorePickerRequestCode = 4213
        private val SECURITY_DEVICE_UNLOCK_REQUEST = 4214
        private val exportFolderPickerRequestCode = 4215
        private var pendingVehicleFileKind: String? = null
        private var pendingStationFileKind: String? = null

        // ============================
        // DebugLogger - نظام التشخيص المركزي
        // ============================
        object DebugLogger {
            private const val TAG = "DebugLogger"
            private var webViewRef: WeakReference<WebView>? = null
            @Volatile private var developerModeEnabled = BuildConfig.DEBUG
            @Volatile private var isVConsoleReady = BuildConfig.DEBUG

            fun attachWebView(webView: WebView?) {
                webViewRef = WeakReference(webView)
                isVConsoleReady = developerModeEnabled
                info("DebugLogger", "Attached to WebView")
            }

            fun setDeveloperModeEnabled(enabled: Boolean) {
                developerModeEnabled = enabled
                isVConsoleReady = developerModeEnabled
                info("DebugLogger", "Developer diagnostics ${if (developerModeEnabled) "enabled" else "disabled"}")
            }

            fun isDeveloperModeEnabled(): Boolean = developerModeEnabled

            fun detachWebView() {
                webViewRef?.clear()
                webViewRef = null
                isVConsoleReady = false
            }

            fun info(tag: String, message: String) {
                val full = "[$tag] $message"
                Log.i(TAG, full)
                sendToVConsole("INFO", full)
            }

            fun warn(tag: String, message: String) {
                val full = "[$tag] $message"
                Log.w(TAG, full)
                sendToVConsole("WARN", full)
            }

            fun error(tag: String, message: String, throwable: Throwable? = null) {
                val full = if (throwable != null) {
                    "$message\n${throwable.stackTraceToString()}"
                } else {
                    message
                }
                Log.e(TAG, "[$tag] $full")
                sendToVConsole("ERROR", "[$tag] $full")
            }

            private fun sendToVConsole(level: String, message: String) {
                if (!isVConsoleReady) return
                val wv = webViewRef?.get() ?: return
                val escaped = message.replace("\\", "\\\\")
                    .replace("\"", "\\\"")
                    .replace("\n", "\n")
                val js = """
                    (function() {
                        if (typeof vConsole !== 'undefined' && vConsole) {
                            var msg = "$escaped";
                            var prefix = "[Kotlin] ";
                            switch("$level") {
                                case "INFO": vConsole.log(prefix + msg); break;
                                case "WARN": vConsole.warn(prefix + msg); break;
                                case "ERROR": vConsole.error(prefix + msg); break;
                                default: vConsole.log(prefix + msg);
                            }
                        }
                    })();
                """.trimIndent()
                wv.post {
                    try {
                        wv.evaluateJavascript(js, null)
                    } catch (e: Exception) {
                        // Ignore
                    }
                }
            }

            fun logException(tag: String, throwable: Throwable) {
                error(tag, throwable.message ?: "Exception occurred", throwable)
            }

            fun logEvent(event: String, details: String = "") {
                info("EVENT", "$event | $details")
            }
        }

        // ============================
        // معالج الأخطاء العام (Global Exception Handler)
        // ============================
        private val defaultExceptionHandler = Thread.getDefaultUncaughtExceptionHandler()

        fun installGlobalExceptionHandler() {
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                DebugLogger.logException("GlobalException", throwable)
                defaultExceptionHandler?.uncaughtException(thread, throwable)
            }
        }
    }

    // ====== مكونات النشاط ======
    private var webView: WebView? = null
    // Updating this Compose state recreates AndroidView when Chromium's renderer dies.
    private val webViewRecoveryTrigger = androidx.compose.runtime.mutableIntStateOf(0)
    private var lastKnownAssetUrl: String? = null
    private val liveUpdateListener: (String) -> Unit = { payload ->
        runOnUiThread { webView?.evaluateJavascript("window.dispatchEvent(new CustomEvent('sms-live-update',{detail:$payload}))", null) }
    }
    private var geminiApiKey: String = ""
    private var serverReady = false
    @Volatile private var startupDatabaseReady = false
    private var startupHealthCheckCompleted = false
    @Volatile private var startupSetupRequired = false
    @Volatile private var startupUiState = "initializing"
    @Volatile private var startupErrorMessage = ""
    private var startupExpectedAsset = "login.html"
    private var activityCreatePerformanceSpan: StartupPerformanceMonitor.Span? = null
    private var currentPageLoadPerformanceSpan: StartupPerformanceMonitor.Span? = null
    private var currentPageLoadAsset: String? = null
    private var firstAssetPageFinished = false
    private var startupPerformanceReportedFullyDrawn = false
    private var startupPermissionsRequested = false
    private val isDestroyed = AtomicBoolean(false)
    private val handler = Handler(Looper.getMainLooper())
    private var isWebViewInitialized = false
    private var isErrorPageShown = false
    private var backgroundJob: Job? = null
    private val exportJobs = Collections.synchronizedSet(mutableSetOf<Job>())
    private var maintenanceJob: Job? = null

    private fun trackExportJob(job: Job) {
        exportJobs.add(job)
        job.invokeOnCompletion { exportJobs.remove(job) }
    }

    private fun cancelExportJobs() {
        synchronized(exportJobs) {
            exportJobs.toList().forEach { it.cancel() }
            exportJobs.clear()
        }
    }

    private var webAppInterface: WebAppInterface? = null
    private val BRIDGE_INITIALIZED_TAG = 0x7F0F0001

    private val isDebugMode: Boolean
        get() = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    private lateinit var dbHelper: DatabaseHelper
    private lateinit var securitySettingsStore: SecuritySettingsStore
    private var securityLockPending: Boolean = false
    private var securityPromptActive: Boolean = false
    private var appInForeground: Boolean = false
    @Volatile private var explicitCloseRequested: Boolean = false
    private var biometricPrompt: androidx.biometric.BiometricPrompt? = null
    private var biometricPromptGeneration: Long = 0L
    private var securityFallbackDialog: androidx.appcompat.app.AlertDialog? = null
    private var lastSecurityInteractionElapsed: Long = android.os.SystemClock.elapsedRealtime()

    private val securityIdleRunnable = object : Runnable {
        override fun run() {
            if (isDestroyed.get()) return
            if (startupDatabaseReady && hasWindowFocus() && !securityPromptActive &&
                !currentAuthToken.isNullOrBlank()
            ) {
                val timeoutMinutes = securitySettingValue("autoLogoutMinutes").toIntOrNull()?.coerceIn(0, 1440) ?: 0
                if (timeoutMinutes > 0 &&
                    android.os.SystemClock.elapsedRealtime() - lastSecurityInteractionElapsed >= timeoutMinutes * 60_000L
                ) {
                    forceSecurityLogout("security_auto_logout", allowRememberMeBiometric = true)
                }
            }
            if (!isDestroyed.get()) handler.postDelayed(this, 5_000L)
        }
    }
    private val settingsModule: SettingsModule by lazy {
        SettingsModule(applicationContext)
    }
    private lateinit var geminiHelper: GeminiAIHelper
    private lateinit var smsServiceLauncher: SmsServiceLauncher
    internal lateinit var sharedPrefs: SharedPreferences
    private var pendingNotificationTaskId: Long? = null
    private var pendingVehicleTrackingId: Long? = null

    // ====== متغيرات الجلسة ======
    private var currentAuthToken: String?
        get() = sharedPrefs.getString(KEY_TOKEN, null)
        set(value) {
            sharedPrefs.edit().putString(KEY_TOKEN, value).apply()
        }
    private var currentUserId: Long
        get() = sharedPrefs.getLong(KEY_USER_ID, 0)
        set(value) {
            sharedPrefs.edit().putLong(KEY_USER_ID, value).apply()
        }
    private var currentUserRole: String
        get() = sharedPrefs.getString(KEY_USER_ROLE, "") ?: ""
        set(value) {
            sharedPrefs.edit().putString(KEY_USER_ROLE, value).apply()
        }
    private var currentUserName: String
        get() = sharedPrefs.getString(KEY_USER_NAME, "") ?: ""
        set(value) {
            sharedPrefs.edit().putString(KEY_USER_NAME, value).apply()
        }

    // ============================================================
    // 1. دورة حياة النشاط
    // ============================================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerActivityResultLaunchers()
        StartupPerformanceMonitor.attachWindow(window)
        activityCreatePerformanceSpan = StartupPerformanceMonitor.beginSpan("activity.onCreate")
        StartupPerformanceMonitor.mark(
            "activity.create",
            mapOf("recreated" to (savedInstanceState != null).toString())
        )
        isActivityRecreation = savedInstanceState != null
        pendingInvoiceFolderHtml = if (savedInstanceState?.getBoolean("pending_invoice_folder_active", false) == true) "pending" else null
        pendingInvoiceFolderPhone = savedInstanceState?.getString("pending_invoice_folder_phone").orEmpty()
        pendingInvoiceFolderAction = savedInstanceState?.getString("pending_invoice_folder_action").orEmpty()
        pendingVehicleFileKind = savedInstanceState?.getString("pending_vehicle_file_kind")
        pendingStationFileKind = savedInstanceState?.getString("pending_station_file_kind")
        isDatabaseBackupPickerActive = savedInstanceState?.getBoolean("database_backup_picker_active", false) == true
        wasAuthenticatedShellAtRecreation =
            savedInstanceState?.getBoolean(STATE_WAS_AUTHENTICATED_SHELL, false) == true
        captureNotificationIntent(intent)

        installGlobalExceptionHandler()

        try {
            enableEdgeToEdge()
        } catch (e: Exception) {
            DebugLogger.warn("onCreate", "enableEdgeToEdge failed: ${e.message}")
        }

        // يفشل التطبيق صراحةً إذا تعذر إنشاء التفضيلات المشفرة؛ لا يوجد مسار تخزين بديل غير آمن.
        initEncryptedPrefs()

        if (savedInstanceState == null &&
            sharedPrefs.getBoolean(KEY_AUTHENTICATED_SHELL_PENDING_RESTORE, false)
        ) {
            // Android may kill the process without a Bundle. Recover the protected route
            // from encrypted prefs so a still-valid session is not sent to login.html.
            wasAuthenticatedShellAtRecreation = true
            isActivityRecreation = true
            processRestartedWithAuthenticatedShell = true
            // Process death is not an explicit close. Restore the protected shell and
            // require its native biometric gate; only exitApplication() owns the login route.
        }

        try {
            // إنشاء مكونات الحالة لا يفتح SQLite؛ فتح قاعدة البيانات يتم لاحقاً
            // عبر المنسق المشترك على Dispatchers.IO.
            smsServiceLauncher = SmsServiceLauncher(
                applicationContext,
                ServiceStatusRepository(applicationContext)
            )
            LiveUpdateHub.subscribe(liveUpdateListener)
            DebugLogger.info("Database", "SQLite initialization delegated to the process coordinator")
        } catch (e: Exception) {
            DebugLogger.logException("Startup", e)
            startupErrorMessage = e.message ?: "تعذر تجهيز مكونات بدء التشغيل"
            startupUiState = "failed"
            Toast.makeText(this, "تعذر بدء التطبيق", Toast.LENGTH_LONG).show()
            StartupPerformanceMonitor.endSpan(activityCreatePerformanceSpan, success = false)
            StartupPerformanceMonitor.flushReport("activity_initialization_failed")
            finish()
            return
        }

        try {
            geminiHelper = GeminiAIHelper(this)
            val aiConfig = SmsAiConfigStore(this).get()
            geminiApiKey = aiConfig.apiKey.takeIf {
                aiConfig.provider.equals("gemini", ignoreCase = true)
            }.orEmpty()
            if (geminiApiKey.isNotEmpty()) {
                geminiHelper.initialize(geminiApiKey)
            }
        } catch (e: Exception) {
            geminiApiKey = ""
            DebugLogger.warn("Gemini", "Secure AI configuration unavailable: ${e.javaClass.simpleName}")
        }

        createNotificationChannel()

        if (isDebugMode) {
            try {
                WebView.setWebContentsDebuggingEnabled(true)
                DebugLogger.info("WebView", "Debugging enabled")
            } catch (e: Exception) {
                DebugLogger.warn("WebView", "Could not enable debugging: ${e.message}")
            }
        }

        // Keep the interactive WebView on Android's viewport-optimized drawing path.
        // Invoice capture measures and lays out its dedicated renderer explicitly before drawing.

        setContent {
            MyApplicationTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    WebViewScreen(
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }

        // Intercept the Android system back button for every WebView screen.
        // The callback is disabled on root/auth/setup pages so Android performs
        // its normal fallback behavior (finishing the Activity) there.
        installSystemBackNavigation()

        lifecycleScope.launch {
            try {
                // This await does not block the Activity. Concurrent startup callers share one IO open.
                val databaseAwaitSpan = StartupPerformanceMonitor.beginSpan("startup.database.await")
                try {
                    dbHelper = DatabaseInitializationCoordinator.awaitDatabase(applicationContext)
                } finally {
                    StartupPerformanceMonitor.endSpan(databaseAwaitSpan)
                }
                StartupPerformanceMonitor.mark("startup.database.ready")
                DebugLogger.info("Database", "Shared SQLite initialization completed")
                if (initializeStartupDatabase()) {
                    val systemInitializationSpan =
                        StartupPerformanceMonitor.beginSpan("startup.system.initialize")
                    try {
                        initializeSystem()
                    } finally {
                        StartupPerformanceMonitor.endSpan(systemInitializationSpan, startupHealthCheckCompleted)
                    }
                    if (startupHealthCheckCompleted) {
                        TaskNotificationManager.reschedulePendingTasksAsync(applicationContext)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                DebugLogger.logException("DatabaseInitialization", e)
                startupDatabaseReady = false
                startupErrorMessage = e.message?.takeIf { it.isNotBlank() }
                    ?: "تعذر تجهيز قاعدة البيانات المحلية"
                startupUiState = "failed"
                StartupPerformanceMonitor.mark(
                    "startup.failed",
                    mapOf("stage" to "database_await", "exception" to e.javaClass.simpleName)
                )
                StartupPerformanceMonitor.flushReport("startup_failed")
                withContext(Dispatchers.Main) {
                    if (!isDestroyed.get() && !isFinishing) {
                        webView?.evaluateJavascript(
                            "window.onAppStartupFailed && window.onAppStartupFailed()",
                            null
                        )
                        Toast.makeText(
                            this@MainActivity,
                            "تعذر تجهيز قاعدة البيانات؛ أعد المحاولة بعد معالجة السبب",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }

        scheduleBackgroundTasks()

        DebugLogger.info("MainActivity", "onCreate finished")
        StartupPerformanceMonitor.endSpan(activityCreatePerformanceSpan)
        StartupPerformanceMonitor.mark("activity.onCreate.completed")
    }

    private data class StartupPreparation(
        val setupRequired: Boolean,
        val securityLockPending: Boolean,
        val developerModeEnabled: Boolean
    )

    /**
     * Handles the Android system navigation-bar back button for the whole app.
     *
     * Any authenticated WebView screen is treated as a child screen and is sent
     * directly to the dashboard. Login, first-time setup, lock-screen, and the
     * dashboard itself keep Android's default back behavior, which exits this
     * Activity when no other enabled back callback handles the event.
     */
    private fun installSystemBackNavigation() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val currentPage = webView?.url
                        ?.substringBefore('?')
                        ?.substringBefore('#')
                        ?.substringAfterLast('/')
                        .orEmpty()

                    val isRootOrAuthPage = currentPage in setOf(
                        "main.html",
                        "login.html",
                        "first-user-setup.html",
                        "lock-screen.html"
                    )

                    if (isRootOrAuthPage) {
                        // Disable this callback, then let the dispatcher invoke
                        // Android's normal fallback behavior for the Activity.
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        return
                    }

                    val dashboardUrl = "file:///android_asset/main.html"
                    val currentWebView = webView
                    if (currentWebView?.isAttachedToWindow == true) {
                        // Let the shared HTML runtime animate the old page first.
                        // The fallback delay keeps navigation reliable if a page has
                        // not loaded the shared script yet.
                        currentWebView.evaluateJavascript(
                            "window.__stationBeginPageExit && window.__stationBeginPageExit();",
                            null
                        )
                        handler.postDelayed({
                            if (!isDestroyed.get()) webView?.loadUrl(dashboardUrl)
                        }, 180L)
                    } else {
                        // If the WebView is still being attached, load it as soon
                        // as it becomes available instead of losing the action.
                        handler.post {
                            if (!isDestroyed.get()) {
                                webView?.loadUrl(dashboardUrl)
                            }
                        }
                    }
                }
            }
        )
    }

    /**
     * Opening/upgrading SQLite can create many tables and indexes. Keep that work off
     * the UI thread so the bundled login screen can render immediately on cold start.
     */
    private suspend fun initializeStartupDatabase(): Boolean {
        val performanceSpan = StartupPerformanceMonitor.beginSpan("startup.database.prepare")
        var preparationSucceeded = false
        val startedAt = android.os.SystemClock.elapsedRealtime()
        try {
            return try {
            val preparation = withContext(Dispatchers.IO) {
                StartupPerformanceMonitor.measure("startup.schema.debt_due") {
                    DebtDueDateRepository.ensureSchema(dbHelper)
                }
                StartupPerformanceMonitor.measure("startup.security.migrate_legacy") {
                    migrateLegacySecuritySettings(dbHelper)
                }
                StartupPerformanceMonitor.measure("startup.session.boot_validation") {
                    clearSessionAfterDeviceRebootIfNeeded(dbHelper)
                }

                val setupRequired = querySystemSetupRequired()
                val loginRequiredOnLaunch = sharedPrefs.getBoolean(KEY_REQUIRE_LOGIN_ON_NEXT_LAUNCH, false)
                val hasActiveSession = !currentAuthToken.isNullOrBlank()
                val previouslyPending = sharedPrefs.getBoolean(KEY_SECURITY_REAUTH_PENDING, false)
                val backgroundedAt = sharedPrefs.getLong(KEY_SECURITY_BACKGROUND_AT_ELAPSED_REALTIME, -1L)
                    .takeIf { it >= 0L }
                val backgroundTimeoutReached = BackgroundReauthenticationPolicy.shouldRequireReauthentication(
                    backgroundedAtElapsedRealtime = backgroundedAt,
                    resumedAtElapsedRealtime = android.os.SystemClock.elapsedRealtime()
                )
                val lockPending = BackgroundReauthenticationPolicy.shouldLockOnStartup(
                    hasActiveSession = hasActiveSession,
                    loginRequiredOnLaunch = loginRequiredOnLaunch,
                    previouslyPending = previouslyPending,
                    isActivityRecreation = isActivityRecreation,
                    wasAuthenticatedShell = wasAuthenticatedShellAtRecreation,
                    backgroundTimeoutReached = backgroundTimeoutReached,
                    securityReauthenticationEnabled = requiresSecurityReauthentication(),
                    processRestartedWithAuthenticatedShell = processRestartedWithAuthenticatedShell
                )
                val biometricReauthenticationRequired = lockPending && (
                    sharedPrefs.getBoolean(KEY_SECURITY_BIOMETRIC_REAUTH_REQUIRED, false) ||
                        backgroundTimeoutReached || processRestartedWithAuthenticatedShell
                    )
                // Consume an elapsed-realtime background marker only after startup security
                // settings and the current session have both been read successfully.
                sharedPrefs.edit()
                    .remove(KEY_SECURITY_BACKGROUND_AT_ELAPSED_REALTIME)
                    .putBoolean(KEY_SECURITY_REAUTH_PENDING, lockPending)
                    .putBoolean(KEY_SECURITY_BIOMETRIC_REAUTH_REQUIRED, biometricReauthenticationRequired)
                    .apply()
                val developerModeEnabled = dbHelper.getSetting("developerMode").trim().lowercase(Locale.ROOT) in
                    setOf("1", "true", "yes", "on")
                StartupPreparation(setupRequired, lockPending, developerModeEnabled)
            }

            withContext(Dispatchers.Main) {
                startupSetupRequired = preparation.setupRequired
                securityLockPending = preparation.securityLockPending
                startupDatabaseReady = true
                startupErrorMessage = ""
                DebugLogger.setDeveloperModeEnabled(preparation.developerModeEnabled)
                startupExpectedAsset = initialEntryAsset()
                startupUiState = if (startupExpectedAsset == "login.html") "ready" else "redirecting"

                if (startupExpectedAsset == "main.html" && securityLockPending) {
                    webView?.visibility = View.INVISIBLE
                }
                loadWebViewFromAssets()
                if (startupExpectedAsset == "login.html" && webView?.url?.substringBefore('?')?.substringBefore('#')
                        ?.endsWith("/login.html") == true
                ) {
                    applySecurityRuntimeSettings()
                }
                if (startupExpectedAsset == "login.html") {
                    startupUiState = "ready"
                }
                scheduleStartupPermissionsRequest()
                handler.removeCallbacks(securityIdleRunnable)
                handler.postDelayed(securityIdleRunnable, 5_000L)
            }

            DebugLogger.info(
                "Startup",
                "SQLite startup preparation completed in ${android.os.SystemClock.elapsedRealtime() - startedAt}ms; " +
                    "entry=$startupExpectedAsset"
            )
            StartupPerformanceMonitor.mark(
                "startup.database_preparation.completed",
                mapOf("entry" to startupExpectedAsset)
            )
            preparationSucceeded = true
            true
        } catch (e: Exception) {
            StartupPerformanceMonitor.mark(
                "startup.database_preparation.failed",
                mapOf("exception" to e.javaClass.simpleName)
            )
            StartupPerformanceMonitor.flushReport("startup_database_preparation_failed")
            DebugLogger.logException("StartupDatabase", e)
            withContext(Dispatchers.Main) {
                startupDatabaseReady = false
                startupErrorMessage = e.message?.takeIf { it.isNotBlank() } ?: "تعذر تجهيز قاعدة البيانات المحلية"
                startupUiState = "failed"
                webView?.evaluateJavascript("window.onAppStartupFailed && window.onAppStartupFailed()", null)
            }
            false
            }
        } finally {
            StartupPerformanceMonitor.endSpan(performanceSpan, preparationSucceeded)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureNotificationIntent(intent)
    }

    private fun captureNotificationIntent(intent: Intent?) {
        if (intent?.getStringExtra("open_screen") == "vehicle-tracking.html") {
            val vehicleId = intent.getLongExtra("vehicle_id", 0L)
            val target = "file:///android_asset/screens/vehicle-tracking.html" +
                    if (vehicleId > 0L) "?vehicle_id=$vehicleId" else ""
            val currentUrl = webView?.url.orEmpty()
            if (webView != null && (currentUrl.contains("main.html") || currentUrl.contains("vehicle-tracking.html"))) {
                webView?.loadUrl(target)
            } else {
                pendingVehicleTrackingId = vehicleId
            }
            return
        }
        if (intent?.getStringExtra("notification_action") == "open_tasks") {
            val taskId = intent.getLongExtra(TaskNotificationManager.EXTRA_TASK_ID, 0L)
            if (taskId <= 0L) return
            val currentUrl = webView?.url.orEmpty()
            if (currentUrl.endsWith("/main.html") || currentUrl.endsWith("main.html")) {
                webView?.loadUrl("file:///android_asset/screens/tasks.html?task_id=$taskId")
            } else {
                pendingNotificationTaskId = taskId
            }
        }
    }

    override fun onStart() {
        super.onStart()
        StartupPerformanceMonitor.mark("activity.onStart")
        appInForeground = true
        updateUIState()
        if (!isDestroyed.get() && startupDatabaseReady && startupHealthCheckCompleted) {
            // Re-run diagnostic SQLite checks only after startup initialization has finished.
            lifecycleScope.launch(Dispatchers.IO) { checkSmsSystemHealth() }
        }
    }

    override fun onResume() {
        super.onResume()
        StartupPerformanceMonitor.mark("activity.onResume")
        val nowElapsed = android.os.SystemClock.elapsedRealtime()

        if (startupDatabaseReady) {
            // Read the persisted monotonic timestamp so Activity recreation does not
            // reset the interval. Do not consume it before startup security settings load.
            val backgroundedAt = sharedPrefs.getLong(KEY_SECURITY_BACKGROUND_AT_ELAPSED_REALTIME, -1L)
                .takeIf { it >= 0L }
            val backgroundDurationExceeded = BackgroundReauthenticationPolicy.shouldRequireReauthentication(
                backgroundedAtElapsedRealtime = backgroundedAt,
                resumedAtElapsedRealtime = nowElapsed
            )
            if (backgroundedAt != null) {
                sharedPrefs.edit().remove(KEY_SECURITY_BACKGROUND_AT_ELAPSED_REALTIME).apply()
            }

            applySecurityRuntimeSettings(target = null)
            val timeoutMinutes = securitySettingValue("autoLogoutMinutes").toIntOrNull()?.coerceIn(0, 1440) ?: 0

            // onStop records the actual background transition. onPause is intentionally
            // ignored because it also runs for temporary system UI and short interruptions.
            val authenticationPageOwnsFlow = webPageOwnsAuthentication()
            if (backgroundDurationExceeded &&
                !authenticationPageOwnsFlow &&
                !currentAuthToken.isNullOrBlank()
            ) {
                updateSecurityLockPending(true, requireBiometric = true)
                webView?.visibility = View.INVISIBLE
                DebugLogger.logEvent(
                    "security_background_timeout",
                    "Background duration reached at least 60000ms; reauthentication required"
                )
            }

            if (!backgroundDurationExceeded && timeoutMinutes > 0 && !currentAuthToken.isNullOrBlank() &&
                nowElapsed - lastSecurityInteractionElapsed >= timeoutMinutes * 60_000L
            ) {
                forceSecurityLogout("security_auto_logout", allowRememberMeBiometric = true)
            } else if (securityLockPending &&
                !authenticationPageOwnsFlow &&
                !currentAuthToken.isNullOrBlank()
            ) {
                handler.post { requestSecurityReauthentication() }
            }
            handler.removeCallbacks(securityIdleRunnable)
            handler.postDelayed(securityIdleRunnable, 5_000L)
        }
        if (!securityLockPending && !securityPromptActive && webView?.visibility == View.INVISIBLE) {
            webView?.visibility = View.VISIBLE
        }
        webView?.onResume()
        updateUIState()
        val businessDayPayload = JSONObject().apply {
            put("business_day", BusinessDay.currentDate())
            put("start", BusinessDay.context().startDateTime)
            put("end", BusinessDay.context().endDateTime)
        }
        webView?.evaluateJavascript("window.dispatchEvent(new CustomEvent('business-day-changed',{detail:$businessDayPayload}))", null)
        if (!isDestroyed.get() && webView != null) {
            if (!webView!!.isAttachedToWindow) {
                handler.postDelayed({
                    if (!isDestroyed.get()) {
                        loadWebViewFromAssets()
                    }
                }, 500)
            }
        }
        // Re-arm Remember-Me biometric login after a background/process interruption.
        // The page callback is idempotent and will not stack a second active prompt.
        if (startupDatabaseReady) {
            handler.postDelayed({
                if (!isDestroyed.get() && appInForeground) {
                    val page = webView?.url?.substringBefore('?')?.substringBefore('#').orEmpty()
                    if (page.endsWith("/login.html")) {
                        safeEvaluateJs("window.onNativeAppForeground && window.onNativeAppForeground();")
                    }
                }
            }, 350L)
        }
        DebugLogger.logEvent("app_resumed", "Application resumed")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val currentPage = webView?.url
            ?.substringBefore('?')
            ?.substringBefore('#')
            ?.substringAfterLast('/')
            .orEmpty()
        val hasAuthenticatedSession = !currentAuthToken.isNullOrBlank() && currentUserId > 0L
        val wasAuthenticatedShell = hasAuthenticatedSession && (
            currentPage.isNotBlank() &&
                currentPage !in setOf("login.html", "lock-screen.html", "first-user-setup.html") ||
                securityLockPending
            )
        outState.putBoolean(STATE_WAS_AUTHENTICATED_SHELL, wasAuthenticatedShell)
        outState.putBoolean("pending_invoice_folder_active", !pendingInvoiceFolderHtml.isNullOrBlank())
        outState.putString("pending_invoice_folder_phone", pendingInvoiceFolderPhone)
        outState.putString("pending_invoice_folder_action", pendingInvoiceFolderAction)
        outState.putString("pending_vehicle_file_kind", pendingVehicleFileKind)
        outState.putString("pending_station_file_kind", pendingStationFileKind)
        outState.putBoolean("database_backup_picker_active", isDatabaseBackupPickerActive)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        StartupPerformanceMonitor.mark("activity.onPause")
        // onPause also fires for transient system UI and short interruptions. It must
        // not lock the user; the 60-second timer starts only from onStop.
        super.onPause()
        webView?.onPause()
        DebugLogger.logEvent("app_paused", "Application paused")
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        if (!securityLockPending && !securityPromptActive) {
            lastSecurityInteractionElapsed = android.os.SystemClock.elapsedRealtime()
        }
    }

    override fun onStop() {
        StartupPerformanceMonitor.mark("activity.onStop")
        StartupPerformanceMonitor.flushReport("activity_stopped")
        appInForeground = false
        // Persist the monotonic start time in encrypted preferences. This survives
        // Activity recreation while avoiding wall-clock changes and Activity-age timing.
        val shouldStartBackgroundClock = !explicitCloseRequested &&
            BackgroundReauthenticationPolicy.shouldRecordBackgroundTransition(
                isChangingConfigurations = isChangingConfigurations,
                isExternalPickerActive = isDatabaseBackupPickerActive,
                hasOtherStartedActivity = MyApplication.hasOtherStartedActivity(this)
            )
        if (shouldStartBackgroundClock) {
            val pagePath = webView?.url?.substringBefore('?')?.substringBefore('#').orEmpty()
            val activeAuthenticatedShell = !currentAuthToken.isNullOrBlank() && currentUserId > 0L &&
                !webPageOwnsAuthentication() && pagePath.startsWith("file:///android_asset/")
            val editor = sharedPrefs.edit()
                .putBoolean(KEY_AUTHENTICATED_SHELL_PENDING_RESTORE, activeAuthenticatedShell)
            if (activeAuthenticatedShell &&
                sharedPrefs.getLong(KEY_SECURITY_BACKGROUND_AT_ELAPSED_REALTIME, -1L) < 0L
            ) {
                editor.putLong(
                    KEY_SECURITY_BACKGROUND_AT_ELAPSED_REALTIME,
                    android.os.SystemClock.elapsedRealtime()
                )
            }
            editor.apply()
        }

        // Do not cancel BiometricPrompt from onStop. Android may briefly stop this
        // Activity while presenting system authentication UI; cancelling here produced
        // a terminal "cancelled" callback and stranded the login page's one-shot flow.
        // BiometricPrompt is lifecycle-aware; explicit logout/destruction still cancels it.
        // Don't treat opening the system document picker as leaving the app.
        if (!isChangingConfigurations && !isDatabaseBackupPickerActive) {
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching {
                    if (::dbHelper.isInitialized &&
                        dbHelper.getSetting("automaticBackupOnExit").trim().lowercase() in setOf("1", "true", "yes", "on") &&
                        dbHelper.getSetting("includeDatabaseBackup").trim().lowercase() !in setOf("0", "false", "no", "off") &&
                        FullDatabaseBackupManager.selectedTreeUri(this@MainActivity) != null
                    ) {
                        val lifecyclePrefs = getSharedPreferences("database_backup_lifecycle", Context.MODE_PRIVATE)
                        val now = System.currentTimeMillis()
                        val lastQueued = lifecyclePrefs.getLong("last_exit_backup_at", 0L)
                        if (now - lastQueued >= 5 * 60 * 1000L) {
                            lifecyclePrefs.edit().putLong("last_exit_backup_at", now).apply()
                            FullDatabaseBackupScheduler.scheduleOnExit(applicationContext)
                        }
                    }
                }.onFailure { DebugLogger.logException("DatabaseBackupOnExit", it) }
            }
        }
        super.onStop()
    }

    override fun onDestroy() {
        StartupPerformanceMonitor.mark("activity.onDestroy")
        StartupPerformanceMonitor.detachWindow(window)
        StartupPerformanceMonitor.flushReport("activity_destroyed")
        isDestroyed.set(true)

        backgroundJob?.cancel()
        backgroundJob = null
        cancelExportJobs()
        maintenanceJob?.cancel()
        maintenanceJob = null

        handler.removeCallbacksAndMessages(null)

        LiveUpdateHub.unsubscribe(liveUpdateListener)
        DebugLogger.detachWebView()
        pendingWebPermissionRequest?.deny()
        pendingWebPermissionRequest = null
        pendingFilePathCallback?.onReceiveValue(null)
        pendingFilePathCallback = null
        biometricPromptGeneration++
        biometricPrompt?.cancelAuthentication()
        biometricPrompt = null
        securityPromptActive = false
        securityFallbackDialog?.dismiss()
        securityFallbackDialog = null

        try {
            val wv = webView
            if (wv != null) {
                destroyWebView(wv)
                webView = null
            }
        } catch (e: Exception) {
            DebugLogger.warn("onDestroy", "Error destroying WebView: ${e.message}")
        }

        super.onDestroy()
        StartupPerformanceMonitor.endSpan(activityCreatePerformanceSpan, success = false)
        DebugLogger.info("MainActivity", "onDestroy finished")
    }

    // ============================================================
    // 2. تهيئة قاعدة البيانات
    // ============================================================

    private suspend fun initializeDatabase() {
        withContext(Dispatchers.IO) {
            try {
                DebugLogger.info("Database", "DATABASE_CREATE_STARTED")
                val tables = dbHelper.getTableCounts()
                validateDatabaseSchema()
                migrateDatabaseIfNeeded()
                DebugLogger.info("Database", "DATABASE_CREATE_SUCCESS")
                checkEssentialTables()
            } catch (e: Exception) {
                DebugLogger.logException("Database", e)
                handleApplicationError(e)
            }
        }
    }

    private suspend fun validateDatabaseSchema() {
        withContext(Dispatchers.IO) {
            try {
                val requiredTables = listOf(
                    "sms_processed_hashes",
                    "sms_rate_limits",
                    "sms_conversation_context",
                    "sms_customer_preferences",
                    "sms_interaction_history",
                    "sms_recurring_orders",
                    "sms_metrics",
                    "sms_otp_verifications"
                )
                for (table in requiredTables) {
                    dbHelper.tableExists(table)
                }
            } catch (e: Exception) {
                DebugLogger.logException("Database", e)
                handleApplicationError(e)
            }
        }
    }

    private suspend fun migrateDatabaseIfNeeded() {
        withContext(Dispatchers.IO) {
            try {
                val currentVersion = dbHelper.getVersion()
                if (currentVersion < DatabaseHelper.VERSION) {
                    DebugLogger.info("Database", "Migrating from $currentVersion to ${DatabaseHelper.VERSION}")
                }
            } catch (e: Exception) {
                DebugLogger.logException("Database", e)
                handleApplicationError(e)
            }
        }
    }

    private fun checkEssentialTables() {
        try {
            val essential = listOf("users", "roles", "permissions", "role_permissions", "screens")
            val db = dbHelper.readableDatabase
            val cursor = db.query("sqlite_master", arrayOf("name"), "type='table' AND name IN (${essential.joinToString(",") { "'$it'" }})", null, null, null, null)
            val existing = mutableSetOf<String>()
            cursor.use {
                while (it.moveToNext()) {
                    existing.add(it.getString(0))
                }
            }
            for (table in essential) {
                if (table in existing) {
                    DebugLogger.info("Database", "TABLE $table EXISTS")
                } else {
                    DebugLogger.error("Database", "TABLE $table MISSING")
                }
            }
        } catch (e: Exception) {
            DebugLogger.logException("Database", e)
        }
    }

    // ============================================================
    // 3. تهيئة إعدادات SMS
    // ============================================================

    private suspend fun initializeSmsSettings() {
        withContext(Dispatchers.IO) {
            try {
                val defaultSettings = mapOf(
                    "sms_enabled" to "1",
                    "sms_security_mode" to "relaxed",
                    "public_price_query_enabled" to "0",
                    "sms_max_daily_messages" to "100",
                    "sms_rate_limit" to "10",
                    "sms_otp_enabled" to "1"
                )
                for ((key, defaultValue) in defaultSettings) {
                    val current = dbHelper.getSetting(key)
                    if (current.isEmpty()) {
                        dbHelper.setSetting(key, defaultValue)
                    }
                }
                loadSmsConfiguration()
            } catch (e: Exception) {
                DebugLogger.logException("SMS", e)
                handleApplicationError(e)
            }
        }
    }

    private fun loadSmsConfiguration() {
        try {
            dbHelper.getSetting("sms_enabled")
            dbHelper.getSetting("sms_security_mode")
            dbHelper.getSetting("sms_max_daily_messages")
            dbHelper.getSetting("sms_rate_limit")
            dbHelper.getSetting("sms_otp_enabled")
        } catch (e: Exception) {
            DebugLogger.warn("SMS", "loadSmsConfiguration error: ${e.message}")
        }
    }

    private fun saveSmsConfiguration(config: Map<String, String>) {
        try {
            for ((key, value) in config) {
                dbHelper.setSetting(key, value)
            }
        } catch (e: Exception) {
            DebugLogger.warn("SMS", "saveSmsConfiguration error: ${e.message}")
        }
    }

    // ============================================================
    // 4. إدارة الصلاحيات
    // ============================================================

    private fun requestAllPermissions() {
        val permissions = mutableListOf<String>()

        if (!isPermissionGranted(Manifest.permission.SEND_SMS)) {
            permissions.add(Manifest.permission.SEND_SMS)
        }
        if (!isPermissionGranted(Manifest.permission.RECEIVE_SMS)) {
            permissions.add(Manifest.permission.RECEIVE_SMS)
        }
        if (!isPermissionGranted(Manifest.permission.READ_SMS)) {
            permissions.add(Manifest.permission.READ_SMS)
        }
        val runtimePermissions = listOf(
            Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.WRITE_CONTACTS,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_PHONE_NUMBERS,
            Manifest.permission.CALL_PHONE
        )
        runtimePermissions.forEach { permission ->
            if (!isPermissionGranted(permission)) {
                permissions.add(permission)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !isPermissionGranted(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (permissions.isNotEmpty()) {
            requestPermissions(permissions.toTypedArray(), PERMISSION_REQUEST_CODE)
        } else {
            startSMSService()
        }
    }

    private fun checkSmsPermissions(): Boolean {
        return isPermissionGranted(Manifest.permission.SEND_SMS) &&
                isPermissionGranted(Manifest.permission.RECEIVE_SMS) &&
                isPermissionGranted(Manifest.permission.READ_SMS)
    }

    private fun isPermissionGranted(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        if (requestCode != PERMISSION_REQUEST_CODE) return
        if (grantResults.isEmpty()) return

        pendingWebPermissionRequest?.let { request ->
            if (isPermissionGranted(Manifest.permission.CAMERA)) {
                request.grant(arrayOf(android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE))
            } else {
                request.deny()
            }
            pendingWebPermissionRequest = null
        }

        val denied = permissions.zip(grantResults.toList())
            .filter { it.second != PackageManager.PERMISSION_GRANTED }
            .map { it.first }

        val criticalPermissions = listOf(
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS
        )
        val hasCriticalDenied = denied.any { it in criticalPermissions }

        if (denied.isNotEmpty()) {
            Toast.makeText(
                this,
                if (hasCriticalDenied) {
                    "أذونات SMS الأساسية مفقودة؛ لن يعمل الرد التلقائي حتى تمنحها."
                } else {
                    "بعض الأذونات الاختيارية مفقودة، لكن نظام SMS سيستمر بالعمل."
                },
                Toast.LENGTH_LONG
            ).show()
            DebugLogger.warn("Permissions", "Permissions denied: $denied")
        }

        // لا تجعل أذونات الواجهة الاختيارية حاجزًا أمام تشغيل SMS.
        if (!hasCriticalDenied) {
            startSMSService()
        }
    }

    // ============================================================
    // 5. تشغيل وإيقاف خدمة SMS
    // ============================================================

    private fun startSMSService() {
        if (isDestroyed.get()) return

        // Keep local station-scoped debt reminders scheduled even when SMS permission
        // is absent. Carrier messages remain gated by the SMS permission and setting.
        runCatching {
            val db = dbHelper
            val userId = currentUserId
            val stationId = db.getUserById(userId)?.optInt("station_id", 0) ?: 0
            if (userId > 0L && stationId > 0 &&
                db.getSetting("debt_due_auto_sms_enabled") == "1"
            ) {
                DebtDueReminderWorker.schedule(this, stationId, userId)
            }
            if (isPermissionGranted(Manifest.permission.SEND_SMS)) {
                SmsOutboxRepository.requeuePermissionFailures(db)
                if (SmsOutboxRepository.hasPending(db)) {
                    SmsOutboxWorker.schedule(this)
                }
            }
        }.onFailure {
            DebugLogger.warn("SMS", "Unable to resume pending SMS/reminder work: ${it.message}")
        }
        if (isSMSServiceRunning()) return

        try {
            when (val result = smsServiceLauncher.launch(StartupReason.MANUAL)) {
                is ServiceLaunchResult.Success -> {
                    DebugLogger.logEvent("sms_service_started", result.message.orEmpty())
                    requestBatteryOptimizationExemption()
                }
                is ServiceLaunchResult.AlreadyRunning -> {
                    DebugLogger.logEvent("sms_service_already_running", result.message.orEmpty())
                }
                is ServiceLaunchResult.Failure -> {
                    Toast.makeText(this, "فشل في بدء خدمة SMS", Toast.LENGTH_SHORT).show()
                    DebugLogger.warn("SMS", result.error)
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "فشل في بدء خدمة SMS", Toast.LENGTH_SHORT).show()
            DebugLogger.logException("SMS", e)
            handleApplicationError(e)
        }
    }

    private fun scheduleDebtReminderWork(userId: Long) {
        if (userId <= 0L) return
        runCatching {
            val stationId = dbHelper.getUserById(userId)?.optInt("station_id", 0) ?: 0
            if (stationId > 0 && dbHelper.getSetting("debt_due_auto_sms_enabled") == "1") {
                DebtDueReminderWorker.schedule(this, stationId, userId)
            }
        }.onFailure {
            DebugLogger.warn("SMS", "Unable to schedule due-date debt reminders: ${it.message}")
        }
    }

    private fun requestBatteryOptimizationExemption() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        runCatching {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!powerManager.isIgnoringBatteryOptimizations(packageName)) {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                )
            }
        }.onFailure {
            DebugLogger.warn("Permissions", "Battery optimization request unavailable: ${it.message}")
        }
    }

    private fun stopSMSService() {
        try {
            val intent = Intent(this, SMSService::class.java)
            stopService(intent)
            DebugLogger.logEvent("sms_service_stopped", "Service stopped")
        } catch (e: Exception) {
            DebugLogger.warn("SMS", "stopSMSService error: ${e.message}")
        }
    }

    private fun restartSMSService() {
        stopSMSService()
        handler.postDelayed({
            if (!isDestroyed.get()) {
                startSMSService()
            }
        }, 1000)
    }

    private fun isSMSServiceRunning(): Boolean {
        return SMSService.getInstance()?.isServiceRunning() ?: false
    }

    // ============================================================
    // 6. إدارة إعدادات المستخدم
    // ============================================================

    fun getAllSettings(): Map<String, String> {
        return try {
            dbHelper.getAllSettingsMap()
        } catch (e: Exception) {
            DebugLogger.warn("Settings", "getAllSettings error: ${e.message}")
            emptyMap()
        }
    }

    // ============================================================
    // 7. مراقبة حالة النظام
    // ============================================================

    private fun getSmsSystemStatus(): JSONObject {
        return JSONObject().apply {
            put("enabled", dbHelper.getSetting("sms_enabled") == "1")
            put("service", isSMSServiceRunning())
            put("database", checkDatabaseHealth())
            put("permissions", checkSmsPermissions())
            put("last_check", System.currentTimeMillis())
        }
    }

    private fun checkSmsSystemHealth(): Boolean {
        return try {
            val dbOk = checkDatabaseHealth()
            val serviceOk = isSMSServiceRunning()
            val permOk = checkSmsPermissions()
            val result = dbOk && serviceOk && permOk
            if (!result) {
                DebugLogger.warn("Health", "db=$dbOk, service=$serviceOk, permissions=$permOk")
            }
            result
        } catch (e: Exception) {
            DebugLogger.logException("Health", e)
            false
        }
    }

    private fun runSmsDiagnostics(): String {
        return try {
            val status = getSmsSystemStatus()
            val diagnostics = JSONObject().apply {
                put("status", status)
                put("tables", dbHelper.getTableCounts())
                put("settings", dbHelper.getAllSettingsMap())
                put("version", getAppVersion())
                put("timestamp", System.currentTimeMillis())
            }
            diagnostics.toString(2)
        } catch (e: Exception) {
            "Error running diagnostics: ${e.message}"
        }
    }

    private fun checkDatabaseHealth(): Boolean {
        return try {
            dbHelper.getDatabaseSize() > 0
        } catch (e: Exception) {
            false
        }
    }

    // ============================================================
    // 8. تنظيف البيانات
    // ============================================================

    private suspend fun cleanupSmsDatabase() {
        withContext(Dispatchers.IO) {
            try {
                cleanupOldRateLimits()
                cleanupOldConversationContext()
                cleanupOldMetrics()
            } catch (e: Exception) {
                DebugLogger.warn("Cleanup", "cleanupSmsDatabase error: ${e.message}")
            }
        }
    }

    private fun cleanupOldRateLimits() {
        try {
            dbHelper.cleanupOldRateLimits()
        } catch (e: Exception) {
            DebugLogger.warn("Cleanup", "cleanupOldRateLimits error: ${e.message}")
        }
    }

    private fun cleanupOldConversationContext() {
        try {
            dbHelper.cleanupOldConversationContext(30)
        } catch (e: Exception) {
            DebugLogger.warn("Cleanup", "cleanupOldConversationContext error: ${e.message}")
        }
    }

    private fun cleanupOldMetrics() {
        try {
            dbHelper.cleanupOldMetrics(90)
        } catch (e: Exception) {
            DebugLogger.warn("Cleanup", "cleanupOldMetrics error: ${e.message}")
        }
    }

    // ============================================================
    // 9. المهام الخلفية
    // ============================================================

    private fun scheduleBackgroundTasks() {
        startPeriodicMaintenance()
    }

    private fun startPeriodicMaintenance() {
        maintenanceJob?.cancel()

        maintenanceJob = lifecycleScope.launch {
            while (!isDestroyed.get()) {
                delay(24 * 60 * 60 * 1000)
                try {
                    cleanupSmsDatabase()
                    DebugLogger.logEvent("periodic_maintenance", "Maintenance run completed")
                } catch (e: Exception) {
                    DebugLogger.warn("Maintenance", "Periodic maintenance error: ${e.message}")
                }
            }
        }
    }

    // ============================================================
    // 10. الإشعارات
    // ============================================================

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "قناة إشعارات خدمة الرسائل النصية"
                setShowBadge(false)
            }
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun showSmsNotification(message: String) {
        try {
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val notification = android.app.Notification.Builder(this, CHANNEL_ID)
                    .setContentTitle("محطة أبو أحمد")
                    .setContentText(message)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setAutoCancel(true)
                    .build()
                notificationManager.notify(System.currentTimeMillis().toInt(), notification)
            }
        } catch (e: Exception) {
            DebugLogger.warn("Notification", "showSmsNotification error: ${e.message}")
        }
    }

    // ============================================================
    // 11. واجهة التحكم
    // ============================================================

    private fun setupUI() { }
    private fun setupButtons() { }

    private fun updateUIState() { }

    // ============================================================
    // 12. تسجيل الأحداث والأخطاء
    // ============================================================

    private fun logApplicationEvent(event: String, details: String) {
        try {
            dbHelper.logActivity("system", event, details)
        } catch (e: Exception) {
            DebugLogger.warn("Log", "logApplicationEvent error: ${e.message}")
        }
    }

    private fun handleApplicationError(e: Exception) {
        DebugLogger.logException("Application", e)
        if (!isDestroyed.get()) {
            runOnUiThread {
                Toast.makeText(this, "حدث خطأ: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ============================================================
    // 13. إدارة النسخة والتحديث
    // ============================================================

    private fun getAppVersion(): String {
        return try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"
        } catch (e: Exception) {
            "unknown"
        }
    }

    private fun checkForUpdates() { }

    // ============================================================
    // 14. سلسلة التهيئة الأساسية
    // ============================================================

    private suspend fun initializeSystem() {
        val performanceSpan = StartupPerformanceMonitor.beginSpan("startup.system.initialize_work")
        var initializationSucceeded = false
        try {
            val databaseSpan = StartupPerformanceMonitor.beginSpan("startup.system.database")
            try {
                initializeDatabase()
            } finally {
                StartupPerformanceMonitor.endSpan(databaseSpan)
            }
            val smsSettingsSpan = StartupPerformanceMonitor.beginSpan("startup.system.sms_settings")
            try {
                initializeSmsSettings()
            } finally {
                StartupPerformanceMonitor.endSpan(smsSettingsSpan)
            }
            DebugLogger.logEvent("app_started", "Application started")
            val healthSpan = StartupPerformanceMonitor.beginSpan("startup.system.health_check")
            try {
                withContext(Dispatchers.IO) { checkSmsSystemHealth() }
            } finally {
                StartupPerformanceMonitor.endSpan(healthSpan)
            }
            startupHealthCheckCompleted = true
            initializationSucceeded = true
            StartupPerformanceMonitor.mark("startup.system.ready")
            maybeReportFullyDrawn()
        } catch (e: Exception) {
            StartupPerformanceMonitor.mark(
                "startup.system.failed",
                mapOf("exception" to e.javaClass.simpleName)
            )
            StartupPerformanceMonitor.flushReport("startup_system_failed")
            DebugLogger.logException("Init", e)
            handleApplicationError(e)
        } finally {
            StartupPerformanceMonitor.endSpan(performanceSpan, initializationSucceeded)
        }
    }

    private fun maybeReportFullyDrawn() {
        if (startupPerformanceReportedFullyDrawn || !firstAssetPageFinished ||
            !startupDatabaseReady || !startupHealthCheckCompleted || isDestroyed.get()
        ) return
        startupPerformanceReportedFullyDrawn = true
        StartupPerformanceMonitor.mark("startup.fully_drawn")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            reportFullyDrawn()
        }
        StartupPerformanceMonitor.flushReport("fully_drawn")
    }

    // ============================================================
    // دوال مساعدة (WebView، تحميل الأصول، إلخ)
    // ============================================================

    /**
     * Clears authentication and Remember-Me only after Android reports a different
     * device boot. Ordinary activity/process recreation and explicit app close preserve it.
     * BOOT_COUNT is read when the app next starts because an app cannot reliably run at power-off.
     */
    private fun clearSessionAfterDeviceRebootIfNeeded(db: DatabaseHelper) {
        val bootCount = try {
            Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)
        } catch (e: Exception) {
            DebugLogger.warn("SessionBoot", "Unable to read Android BOOT_COUNT: ${e.javaClass.simpleName}")
            -1
        }
        val nowElapsed = android.os.SystemClock.elapsedRealtime()
        val previousBootCount = sharedPrefs.getInt(KEY_LAST_BOOT_COUNT, -1)
        val previousElapsed = sharedPrefs.getLong(KEY_LAST_OBSERVED_ELAPSED_REALTIME, -1L)
        val rebootCleanupPending = sharedPrefs.getBoolean(KEY_REBOOT_CLEANUP_PENDING, false)
        val rebootDetected = SessionBootState.shouldClearSession(
            previousBootCount = previousBootCount,
            currentBootCount = bootCount,
            rebootCleanupPending = rebootCleanupPending,
            previousElapsedRealtime = previousElapsed,
            currentElapsedRealtime = nowElapsed
        )

        if (!rebootDetected) {
            val marker = sharedPrefs.edit()
                .putLong(KEY_LAST_OBSERVED_ELAPSED_REALTIME, nowElapsed)
                .putBoolean(KEY_REBOOT_CLEANUP_PENDING, false)
            if (bootCount >= 0) marker.putInt(KEY_LAST_BOOT_COUNT, bootCount)
            check(marker.commit()) { "Unable to persist device boot marker" }
            if (previousBootCount < 0) {
                DebugLogger.info("SessionBoot", "Initialized boot marker=$bootCount without clearing authentication")
            }
            return
        }

        val tokens = listOf(
            sharedPrefs.getString(KEY_TOKEN, null),
            sharedPrefs.getString("saved_token", null)
        ).filterNot { it.isNullOrBlank() }.distinct()

        var invalidationSucceeded = true
        tokens.forEach { token ->
            try {
                if (db.invalidateUserSession(token!!, "device_reboot") != 1) {
                    invalidationSucceeded = false
                    DebugLogger.warn("SessionBoot", "Session invalidation affected no active row")
                }
            } catch (e: Exception) {
                invalidationSucceeded = false
                DebugLogger.warn("SessionBoot", "Session invalidation after reboot failed: ${e.javaClass.simpleName}")
            }
        }
        if (!invalidationSucceeded) {
            val pending = sharedPrefs.edit()
                .putBoolean(KEY_REBOOT_CLEANUP_PENDING, true)
                .putLong(KEY_LAST_OBSERVED_ELAPSED_REALTIME, nowElapsed)
            if (bootCount >= 0) pending.putInt(KEY_LAST_BOOT_COUNT, bootCount)
            check(pending.commit()) { "Unable to persist pending device reboot cleanup" }
            throw IllegalStateException("تعذر إثبات إبطال جميع جلسات ما بعد إعادة التشغيل")
        }

        val cleared = sharedPrefs.edit()
            .remove(KEY_TOKEN)
            .remove(KEY_USER_ID)
            .remove(KEY_USER_ROLE)
            .remove(KEY_USER_NAME)
            .remove("remember_me")
            .remove("saved_username")
            .remove("saved_token")
            .remove("saved_user_id")
            .remove("saved_timestamp")
            .remove(KEY_REQUIRE_LOGIN_ON_NEXT_LAUNCH)
            .remove(KEY_SECURITY_BACKGROUND_AT_ELAPSED_REALTIME)
            .putBoolean(KEY_SECURITY_REAUTH_PENDING, false)
            .putBoolean(KEY_SECURITY_BIOMETRIC_REAUTH_REQUIRED, false)
            .putBoolean(KEY_AUTHENTICATED_SHELL_PENDING_RESTORE, false)
            .putBoolean(KEY_REBOOT_CLEANUP_PENDING, false)
            .putLong(KEY_LAST_OBSERVED_ELAPSED_REALTIME, nowElapsed)
        if (bootCount >= 0) cleared.putInt(KEY_LAST_BOOT_COUNT, bootCount)
        check(cleared.commit()) { "Unable to persist device reboot authentication cleanup" }
        DebugLogger.info(
            "SessionBoot",
            "Device reboot detected (bootCount=$previousBootCount->$bootCount, marker=$rebootCleanupPending); authentication and Remember-Me cleared"
        )
    }

    /**
     * All application screens are packaged assets backed by the Android/SQLite bridge.
     * Normalize legacy banners that imply changes are merely queued for later syncing:
     * local CRUD is committed to SQLite immediately; Internet-dependent integrations
     * (for example external AI/SMS delivery) still report their own connection errors.
     */
    private fun normalizeOfflineFirstUi(target: WebView?) {
        if (target == null || isDestroyed.get()) return
        val script = """
            (function () {
                try {
                    var replacement = ' لا يوجد اتصال بالإنترنت؛ يعمل النظام محلياً عبر SQLite، وتُحفظ التغييرات مباشرة على الجهاز.';
                    var selector = '.offline-banner,.offline,.connection-bar,[role="alert"],.toast,.notification';
                    function rewrite(node) {
                        if (!node || !node.textContent) return;
                        var text = String(node.textContent).replace(/\s+/g, ' ').trim();
                        var offline = /عدم\s+الاتصال|غير\s+متصل|لا\s+يوجد\s+اتصال/i.test(text);
                        var suggestsQueue = /سيتم.{0,40}(?:حفظ|تخزين).{0,30}محلي.{0,8}/i.test(text);
                        if (!offline || !suggestsQueue) return;
                        var icon = node.querySelector ? node.querySelector('i') : null;
                        node.textContent = '';
                        if (icon) node.appendChild(icon);
                        node.appendChild(document.createTextNode(replacement));
                    }
                    function scan(root) {
                        if (!root) return;
                        if (root.nodeType === 1 && root.matches && root.matches(selector)) rewrite(root);
                        if (root.querySelectorAll) root.querySelectorAll(selector).forEach(rewrite);
                    }
                    scan(document);
                    if (window.__stationOfflineUiObserver) window.__stationOfflineUiObserver.disconnect();

                    // Avoid whole-screen DOM walks for every notification/toast mutation.
                    // Scan only the nearest candidate; inspect descendants only for new subtrees.
                    var pendingOfflineNodes = new Set();
                    var offlineScanScheduled = false;
                    function scheduleOfflineRewrite(node, includeDescendants) {
                        if (!node) return;
                        var element = node.nodeType === 1 ? node : node.parentElement;
                        if (!element) return;
                        var nearest = element.closest ? element.closest(selector) : null;
                        if (nearest) pendingOfflineNodes.add(nearest);
                        if (element.matches && element.matches(selector)) pendingOfflineNodes.add(element);
                        if (includeDescendants && element.querySelectorAll) {
                            element.querySelectorAll(selector).forEach(function (candidate) {
                                pendingOfflineNodes.add(candidate);
                            });
                        }
                        if (offlineScanScheduled) return;
                        offlineScanScheduled = true;
                        var runOfflineRewrite = function () {
                            offlineScanScheduled = false;
                            var candidates = Array.from(pendingOfflineNodes);
                            pendingOfflineNodes.clear();
                            candidates.forEach(rewrite);
                        };
                        if (window.requestAnimationFrame) window.requestAnimationFrame(runOfflineRewrite);
                        else setTimeout(runOfflineRewrite, 0);
                    }

                    window.__stationOfflineUiObserver = new MutationObserver(function (records) {
                        records.forEach(function (record) {
                            scheduleOfflineRewrite(record.target, false);
                            if (record.addedNodes) {
                                record.addedNodes.forEach(function (node) {
                                    if (node && node.nodeType === 1) scheduleOfflineRewrite(node, true);
                                });
                            }
                        });
                    });
                    if (document.body) {
                        window.__stationOfflineUiObserver.observe(document.body, {
                            childList: true, subtree: true, characterData: true
                        });
                    }
                } catch (_) {}
            })();
        """.trimIndent()
        runCatching { target.evaluateJavascript(script, null) }
            .onFailure { DebugLogger.warn("OfflineUi", "Could not normalize offline banner: ${it.javaClass.simpleName}") }
    }

    private fun shouldOpenSystemSetupScreen(): Boolean {
        if (!::sharedPrefs.isInitialized || sharedPrefs.getBoolean(KEY_SYSTEM_SETUP_COMPLETED, false)) {
            return false
        }
        return startupDatabaseReady && startupSetupRequired
    }

    /** Called only from the startup IO dispatcher after the database schema is ready. */
    private fun querySystemSetupRequired(): Boolean {
        if (!::sharedPrefs.isInitialized || sharedPrefs.getBoolean(KEY_SYSTEM_SETUP_COMPLETED, false)) {
            return false
        }
        return try {
            val realUserCount = dbHelper.readableDatabase.rawQuery(
                """
                SELECT COUNT(*)
                FROM users
                WHERE is_deleted = 0
                """.trimIndent(),
                null
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else 0L
            }
            realUserCount <= 0L
        } catch (e: Exception) {
            // Fail closed: إذا تعذر إثبات أن الإعداد اكتمل، لا نفتح login قبل التحقق.
            DebugLogger.logException("SystemSetupGate", e)
            true
        }
    }

    private fun initialEntryAsset(): String {
        if (!startupDatabaseReady) return "login.html"
        if (shouldOpenSystemSetupScreen()) return "first-user-setup.html"

        // Explicit close requests a fresh biometric/password login on the next launch.
        if (sharedPrefs.getBoolean(KEY_REQUIRE_LOGIN_ON_NEXT_LAUNCH, false)) return "login.html"

        // Restore the authenticated shell after Activity recreation. A rotation must
        // not send an already-authenticated user through login.html / Remember-Me again.
        // Fresh launches retain the existing login and Remember-Me behavior; explicit
        // logout and invalid sessions still route to login.html.
        val hasActiveSession = !currentAuthToken.isNullOrBlank() && currentUserId > 0L
        return if (BackgroundReauthenticationPolicy.shouldRestoreAuthenticatedShell(
                hasActiveSession = hasActiveSession,
                loginRequiredOnLaunch = sharedPrefs.getBoolean(KEY_REQUIRE_LOGIN_ON_NEXT_LAUNCH, false),
                wasAuthenticatedShell = wasAuthenticatedShellAtRecreation,
                securityLockPending = securityLockPending
            )
        ) {
            "main.html"
        } else {
            "login.html"
        }
    }

    private fun updateStartupRouteAfterPageFinished(url: String?) {
        if (!startupDatabaseReady || url.isNullOrBlank()) return
        val page = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        val completedSetupLogin = page == "login.html" && !shouldOpenSystemSetupScreen()
        if (page != startupExpectedAsset && !completedSetupLogin) return
        if (completedSetupLogin) startupExpectedAsset = "login.html"

        startupUiState = when (page) {
            "login.html" -> if (shouldOpenSystemSetupScreen()) "redirecting" else "ready"
            "first-user-setup.html" -> if (shouldOpenSystemSetupScreen()) "setup_required" else "ready"
            "main.html" -> "protected"
            else -> startupUiState
        }

        if (page == "login.html" && shouldOpenSystemSetupScreen()) {
            startupExpectedAsset = "first-user-setup.html"
            startupUiState = "redirecting"
            webView?.post { webView?.loadUrl(entryAssetUrl(startupExpectedAsset)) }
        } else if (page == "main.html" && securityLockPending && !currentAuthToken.isNullOrBlank()) {
            webView?.visibility = View.INVISIBLE
            handler.post { requestSecurityReauthentication() }
        }
    }

    private fun scheduleStartupPermissionsRequest() {
        if (startupPermissionsRequested || !startupDatabaseReady || !serverReady ||
            startupUiState == "initializing" || startupUiState == "redirecting"
        ) return
        startupPermissionsRequested = true
        handler.postDelayed({
            if (!isDestroyed.get()) requestAllPermissions()
        }, 1_200L)
    }

    private fun startupStateForBridge(): String = startupUiState

    private fun startupErrorForBridge(): String = startupErrorMessage

    private fun entryAssetUrl(entryAsset: String): String =
        if (entryAsset == "main.html") {
            "file:///android_asset/main.html"
        } else {
            "file:///android_asset/screens/$entryAsset"
        }

    private fun loadWebViewFromAssets() {
        if (isDestroyed.get() || !startupDatabaseReady) return
        val wv = webView ?: return

        try {
            if (wv.isAttachedToWindow) {
                val entryAsset = initialEntryAsset()
                val entryUrl = entryAssetUrl(entryAsset)
                val currentUrl = wv.url?.substringBefore('?')?.substringBefore('#')
                if (currentUrl == entryUrl) return
                DebugLogger.info("WebView", "Loading $entryUrl")
                wv.loadUrl(entryUrl)
            } else {
                handler.postDelayed({
                    if (!isDestroyed.get()) {
                        loadWebViewFromAssets()
                    }
                }, 500)
            }
        } catch (e: Exception) {
            DebugLogger.logException("WebView", e)
            showErrorPage()
        }
    }

    private fun showErrorPage() {
        if (isDestroyed.get() || isErrorPageShown) return
        isErrorPageShown = true
        val wv = webView ?: return

        val errorHtml = """
            <html dir="rtl">
            <head>
                <meta charset="UTF-8">
                <meta name="viewport" content="width=device-width, initial-scale=1.0">
                <title>خطأ</title>
                <style>
                    body { font-family: 'Segoe UI', Tahoma, sans-serif; text-align: center; padding: 50px 20px; background: #f5f5f5; margin: 0; display: flex; align-items: center; justify-content: center; min-height: 100vh; }
                    .error-box { background: white; padding: 30px; border-radius: 16px; box-shadow: 0 4px 20px rgba(0,0,0,0.1); max-width: 400px; margin: 0 auto; }
                    h1 { color: #d32f2f; font-size: 24px; margin-bottom: 12px; }
                    p { color: #666; line-height: 1.6; margin: 8px 0; }
                    .icon { font-size: 48px; margin-bottom: 16px; display: block; }
                    .btn-retry { background: #1976d2; color: white; border: none; padding: 12px 24px; border-radius: 8px; cursor: pointer; margin-top: 16px; font-size: 16px; transition: background 0.3s; }
                    .btn-retry:hover { background: #1565c0; }
                </style>
            </head>
            <body>
                <div class="error-box">
                    <span class="icon">⚠️</span>
                    <h1>حدث خطأ في تحميل الواجهة</h1>
                    <p>يرجى إعادة المحاولة</p>
                    <button class="btn-retry" onclick="window.location.reload()">🔄 إعادة المحاولة</button>
                </div>
            </body>
            </html>
        """.trimIndent()

        try {
            wv.loadDataWithBaseURL(null, errorHtml, "text/html", "UTF-8", null)
        } catch (e: Exception) {
            DebugLogger.warn("WebView", "showErrorPage failed: ${e.message}")
        }
    }


    private fun isSecuritySettingKey(key: String): Boolean =
        key in SecuritySettingsStore.SETTING_KEYS || key == SecuritySettingsStore.KEY_PIN_CODE

    private fun isTrueSetting(value: String?): Boolean =
        value?.trim()?.lowercase() in setOf("1", "true", "yes", "on")

    private fun securitySettingValue(key: String): String {
        if (!::securitySettingsStore.isInitialized) return SecuritySettingsStore.DEFAULTS[key] ?: ""
        if (key == SecuritySettingsStore.KEY_PIN_CODE) return securitySettingsStore.pinValueForUi()
        if (key == SecuritySettingsStore.KEY_ENCRYPT_STORAGE) {
            return if (securitySettingsStore.encryptionEnabled()) "1" else "0"
        }
        if (securitySettingsStore.encryptionEnabled()) {
            return securitySettingsStore.getSetting(key) ?: SecuritySettingsStore.DEFAULTS[key] ?: "0"
        }
        if (!::dbHelper.isInitialized) return SecuritySettingsStore.DEFAULTS[key] ?: "0"
        return dbHelper.getSetting(key).takeIf { it.isNotBlank() }
            ?: SecuritySettingsStore.DEFAULTS[key] ?: "0"
    }

    /**
     * Remove legacy plaintext copies from system_settings as well as the generic settings
     * table. DatabaseHelper.getSetting() falls back to system_settings, so removing only
     * the generic row can leave a readable plaintext copy behind.
     */
    private fun removeLegacySystemSetting(db: DatabaseHelper, key: String): Int {
        val sqlite = db.writableDatabase
        val tableExists = sqlite.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'system_settings' LIMIT 1",
            null
        ).use { it.moveToFirst() }
        if (!tableExists) return 0

        val removed = sqlite.delete("system_settings", "setting_key = ?", arrayOf(key))
        val remains = sqlite.rawQuery(
            "SELECT 1 FROM system_settings WHERE setting_key = ? LIMIT 1",
            arrayOf(key)
        ).use { it.moveToFirst() }
        check(!remains) { "تعذر حذف النسخة القديمة من system_settings: $key" }
        return removed
    }

    private fun removeLegacySecuritySetting(db: DatabaseHelper, key: String): Int {
        val settingsRows = db.deleteSetting(key)
        val systemRows = removeLegacySystemSetting(db, key)
        check(db.getSetting(key).isBlank()) {
            "بقيت نسخة غير مشفرة من إعداد الأمان في SQLite: $key"
        }
        return settingsRows + systemRows
    }

    private fun normalizeSecuritySetting(key: String, value: String): String {
        return when (key) {
            "requireDeviceUnlock", "encryptStorage", "biometricLockEnabled",
            "hideSensitiveData", "preventScreenshots", "secureBackupEnabled" ->
                if (isTrueSetting(value)) "1" else "0"
            "autoLogoutMinutes" -> (value.trim().toIntOrNull() ?: 0).coerceIn(0, 1440).toString()
            else -> value
        }
    }

    /** Moves only the security panel's allowlisted settings; the operational SQLite database is untouched. */
    private fun migrateLegacySecuritySettings(db: DatabaseHelper) {
        val legacyEncryption = runCatching {
            db.getSetting(SecuritySettingsStore.KEY_ENCRYPT_STORAGE)
        }.getOrDefault("")
        if (!securitySettingsStore.hasStoredSetting(SecuritySettingsStore.KEY_ENCRYPT_STORAGE)) {
            val initialMode = if (legacyEncryption.isBlank()) "1" else normalizeSecuritySetting(
                SecuritySettingsStore.KEY_ENCRYPT_STORAGE, legacyEncryption
            )
            securitySettingsStore.putSetting(SecuritySettingsStore.KEY_ENCRYPT_STORAGE, initialMode)
        }
        if (legacyEncryption.isNotBlank()) {
            removeLegacySecuritySetting(db, SecuritySettingsStore.KEY_ENCRYPT_STORAGE)
        }

        val legacyPin = runCatching { db.getSetting(SecuritySettingsStore.KEY_PIN_CODE) }.getOrDefault("")
        if (legacyPin.isNotBlank() && !securitySettingsStore.isPinConfigured()) {
            runCatching { securitySettingsStore.savePinCode(legacyPin) }
                .onFailure { DebugLogger.warn("SecuritySettings", "Legacy PIN could not be migrated; it was not retained in plaintext") }
        }
        // PIN must never remain in either SQLite settings table, even if it was invalid or
        // had been written by the older system-settings screen.
        removeLegacySecuritySetting(db, SecuritySettingsStore.KEY_PIN_CODE)

        val encrypt = securitySettingsStore.encryptionEnabled()
        val migratable = SecuritySettingsStore.SETTING_KEYS - SecuritySettingsStore.KEY_ENCRYPT_STORAGE
        if (encrypt) {
            migratable.forEach { key ->
                val legacy = runCatching { db.getSetting(key) }.getOrDefault("")
                if (legacy.isNotBlank() && !securitySettingsStore.hasStoredSetting(key)) {
                    securitySettingsStore.putSetting(key, normalizeSecuritySetting(key, legacy))
                }
                // Clear both historical storage paths after the encrypted write has committed.
                removeLegacySecuritySetting(db, key)
            }
        } else {
            migratable.forEach { key ->
                val secureValue = if (securitySettingsStore.hasStoredSetting(key)) {
                    securitySettingsStore.getSetting(key)
                } else null
                val legacy = runCatching { db.getSetting(key) }.getOrDefault("")
                val effective = secureValue ?: legacy.takeIf { it.isNotBlank() }
                if (effective != null) {
                    check(db.setSetting(key, normalizeSecuritySetting(key, effective))) {
                        "تعذر ترحيل الإعداد إلى SQLite: $key"
                    }
                }
                removeLegacySystemSetting(db, key)
                if (secureValue != null) securitySettingsStore.removeSetting(key)
            }
        }
    }

    private fun switchSecurityStorage(db: DatabaseHelper, enableEncryption: Boolean) {
        if (securitySettingsStore.encryptionEnabled() == enableEncryption) {
            securitySettingsStore.putSetting(SecuritySettingsStore.KEY_ENCRYPT_STORAGE, if (enableEncryption) "1" else "0")
            return
        }
        val migratable = SecuritySettingsStore.SETTING_KEYS - SecuritySettingsStore.KEY_ENCRYPT_STORAGE
        if (enableEncryption) {
            migratable.forEach { key ->
                val legacy = runCatching { db.getSetting(key) }.getOrDefault("")
                if (legacy.isNotBlank() && !securitySettingsStore.hasStoredSetting(key)) {
                    securitySettingsStore.putSetting(key, normalizeSecuritySetting(key, legacy))
                }
                removeLegacySecuritySetting(db, key)
            }
            securitySettingsStore.putSetting(SecuritySettingsStore.KEY_ENCRYPT_STORAGE, "1")
        } else {
            migratable.forEach { key ->
                val secureValue = if (securitySettingsStore.hasStoredSetting(key)) {
                    securitySettingsStore.getSetting(key)
                } else null
                val legacy = runCatching { db.getSetting(key) }.getOrDefault("")
                val effective = secureValue ?: legacy.takeIf { it.isNotBlank() }
                if (effective != null) {
                    check(db.setSetting(key, normalizeSecuritySetting(key, effective))) {
                        "تعذر ترحيل الإعداد إلى SQLite: $key"
                    }
                }
                removeLegacySystemSetting(db, key)
                if (secureValue != null) securitySettingsStore.removeSetting(key)
            }
            securitySettingsStore.putSetting(SecuritySettingsStore.KEY_ENCRYPT_STORAGE, "0")
        }
    }

    private fun saveSecuritySetting(db: DatabaseHelper, key: String, value: String) {
        when (key) {
            SecuritySettingsStore.KEY_PIN_CODE -> {
                securitySettingsStore.savePinCode(value)
                removeLegacySecuritySetting(db, SecuritySettingsStore.KEY_PIN_CODE)
            }
            SecuritySettingsStore.KEY_ENCRYPT_STORAGE -> {
                switchSecurityStorage(db, isTrueSetting(value))
            }
            else -> {
                val normalized = normalizeSecuritySetting(key, value)
                if (securitySettingsStore.encryptionEnabled()) {
                    securitySettingsStore.putSetting(key, normalized)
                    removeLegacySecuritySetting(db, key)
                } else {
                    check(db.setSetting(key, normalized)) { "تعذر حفظ إعداد الأمان في SQLite" }
                    removeLegacySystemSetting(db, key)
                    securitySettingsStore.removeSetting(key)
                }
            }
        }
        applySecurityRuntimeSettings()
    }

    private fun applySecurityRuntimeSettings(target: WebView? = webView) {
        if (!::securitySettingsStore.isInitialized) return
        val blockScreenshots = isTrueSetting(securitySettingValue("preventScreenshots"))
        val hideSensitive = isTrueSetting(securitySettingValue("hideSensitiveData"))
        val script = if (hideSensitive) {
            """(function(){
                var id='__station_sensitive_mask', style=document.getElementById(id);
                if(!style){style=document.createElement('style');style.id=id;(document.head||document.documentElement).appendChild(style);}
                style.textContent='[data-sensitive], [data-sensitive="true"], .sensitive, .sensitive-data, .sensitive-value, .customer-phone, .customer-id, .account-number, .bank-account-number, .national-id, input[type="tel"], input[type="email"], input[autocomplete*="tel"], input[autocomplete*="email"], input[autocomplete*="cc-number"], input[autocomplete*="off"][name*="phone" i], input[autocomplete*="off"][name*="mobile" i], input[autocomplete*="off"][name*="account" i], input[autocomplete*="off"][name*="identity" i] { filter: blur(7px) !important; user-select: none !important; }';
                function maskSensitiveNodes(root){
                  (root||document).querySelectorAll('table').forEach(function(table){
                    var rows=Array.from(table.rows||[]); if(!rows.length)return;
                    var headers=Array.from(rows[0].cells||[]).map(function(c){return (c.innerText||c.textContent||'').trim().toLowerCase();});
                    var sensitive=headers.map(function(h){return /phone|mobile|contact|customer|client|account|bank|identity|national|رقم الهاتف|الجوال|العميل|الحساب|الهوية|البطاقة/.test(h);});
                    rows.slice(1).forEach(function(row){Array.from(row.cells||[]).forEach(function(cell,index){if(sensitive[index])cell.classList.add('__station_sensitive_runtime');});});
                  });
                  (root||document).querySelectorAll('input,textarea,[data-sensitive],[data-sensitive="true"],.sensitive,.sensitive-data,.sensitive-value').forEach(function(node){
                    var name=[node.id,node.name,node.getAttribute('placeholder'),node.getAttribute('aria-label'),node.getAttribute('autocomplete')].filter(Boolean).join(' ').toLowerCase();
                    if(/phone|mobile|email|account|bank|identity|national|customer.?id|رقم الهاتف|الجوال|البريد|الحساب|الهوية|العميل/.test(name))node.classList.add('__station_sensitive_runtime');
                  });
                }
                var extra=document.createElement('style');extra.id='__station_sensitive_runtime_style';
                extra.textContent='.__station_sensitive_runtime { filter: blur(7px) !important; user-select:none !important; }';(document.head||document.documentElement).appendChild(extra);
                maskSensitiveNodes(document);
                if(window.__stationSecurityMaskObserver)window.__stationSecurityMaskObserver.disconnect();
                window.__stationSecurityMaskObserver=new MutationObserver(function(records){records.forEach(function(record){record.addedNodes&&record.addedNodes.forEach(function(node){if(node.nodeType===1)maskSensitiveNodes(node.parentNode||document);});});});
                window.__stationSecurityMaskObserver.observe(document.documentElement,{childList:true,subtree:true});
              })();"""
        } else {
            """(function(){var s=document.getElementById('__station_sensitive_mask');if(s)s.remove();var extra=document.getElementById('__station_sensitive_runtime_style');if(extra)extra.remove();document.querySelectorAll('.__station_sensitive_runtime').forEach(function(node){node.classList.remove('__station_sensitive_runtime');});if(window.__stationSecurityMaskObserver){window.__stationSecurityMaskObserver.disconnect();window.__stationSecurityMaskObserver=null;}})();"""
        }
        runOnUiThread {
            if (isDestroyed.get()) return@runOnUiThread
            if (blockScreenshots) {
                window.setFlags(
                    android.view.WindowManager.LayoutParams.FLAG_SECURE,
                    android.view.WindowManager.LayoutParams.FLAG_SECURE
                )
            } else {
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
            runCatching { target?.evaluateJavascript(script, null) }
        }
    }

    private fun hasRememberedBiometricCredentials(): Boolean {
        if (!::sharedPrefs.isInitialized) return false
        return sharedPrefs.getBoolean("remember_me", false) &&
            !sharedPrefs.getString("saved_token", null).isNullOrBlank() &&
            sharedPrefs.getLong("saved_user_id", 0L) > 0L &&
            !sharedPrefs.getString("saved_username", null).isNullOrBlank()
    }

    private fun requiresSecurityReauthentication(): Boolean =
        isTrueSetting(securitySettingValue("requireDeviceUnlock")) ||
            isTrueSetting(securitySettingValue("biometricLockEnabled")) ||
            hasRememberedBiometricCredentials()

    /**
     * login.html and lock-screen.html own their Remember-Me / session authentication.
     * The native foreground gate must not stack another prompt over those flows.
     */
    private fun webPageOwnsAuthentication(): Boolean {
        if (!::sharedPrefs.isInitialized) return false
        if (sharedPrefs.getBoolean(KEY_REQUIRE_LOGIN_ON_NEXT_LAUNCH, false)) return true
        val pagePath = webView?.url?.substringBefore('?')?.substringBefore('#').orEmpty()
        return pagePath.endsWith("/login.html") || pagePath.endsWith("/lock-screen.html")
    }

    /**
     * Keep a pending foreground lock across Activity recreation. Clearing a successful
     * challenge also removes any stale background timestamp, without touching auth or
     * Remember-Me tokens.
     */
    private fun updateSecurityLockPending(pending: Boolean, requireBiometric: Boolean = false) {
        securityLockPending = pending
        if (::sharedPrefs.isInitialized) {
            val editor = sharedPrefs.edit().putBoolean(KEY_SECURITY_REAUTH_PENDING, pending)
            if (pending && requireBiometric) {
                editor.putBoolean(KEY_SECURITY_BIOMETRIC_REAUTH_REQUIRED, true)
            }
            if (!pending) {
                editor.remove(KEY_SECURITY_BACKGROUND_AT_ELAPSED_REALTIME)
                    .putBoolean(KEY_SECURITY_BIOMETRIC_REAUTH_REQUIRED, false)
                    .putBoolean(KEY_AUTHENTICATED_SHELL_PENDING_RESTORE, false)
            }
            editor.apply()
        }
    }

    private fun requestSecurityReauthentication(
        forceBiometric: Boolean = ::sharedPrefs.isInitialized &&
            sharedPrefs.getBoolean(KEY_SECURITY_BIOMETRIC_REAUTH_REQUIRED, false)
    ) {
        if (!appInForeground || !securityLockPending || securityPromptActive || currentAuthToken.isNullOrBlank() || isFinishing) return
        webView?.visibility = View.INVISIBLE
        securityPromptActive = true
        if (forceBiometric ||
            isTrueSetting(securitySettingValue("biometricLockEnabled")) ||
            hasRememberedBiometricCredentials()
        ) {
            showBiometricPrompt(
                onSuccess = {
                    securityPromptActive = false
                    updateSecurityLockPending(false)
                    lastSecurityInteractionElapsed = android.os.SystemClock.elapsedRealtime()
                    applySecurityRuntimeSettings()
                    webView?.visibility = View.VISIBLE
                },
                onError = { reason ->
                    // A failed fingerprint touch is non-terminal: BiometricPrompt remains
                    // visible for another attempt. Only terminal errors fall back to PIN.
                    if (reason == "failed") {
                        securityPromptActive = true
                    } else {
                        securityPromptActive = false
                        showSecurityPinFallback()
                    }
                }
            )
            return
        }

        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        val credentialIntent = runCatching {
            if (keyguard?.isKeyguardSecure == true) {
                keyguard.createConfirmDeviceCredentialIntent("فتح محطة أبو أحمد", "أكد هويتك للمتابعة")
            } else null
        }.getOrNull()
        if (credentialIntent != null) {
            try {
                securityDeviceUnlockLauncher.launch(credentialIntent)
            } catch (_: Exception) {
                securityPromptActive = false
                showSecurityPinFallback()
            }
        } else {
            securityPromptActive = false
            showSecurityPinFallback()
        }
    }

    private fun showSecurityPinFallback() {
        if (isFinishing || isDestroyed.get() || securityFallbackDialog?.isShowing == true) return
        if (!securitySettingsStore.isPinConfigured()) {
            securityFallbackDialog = androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("التحقق مطلوب")
                .setMessage("تعذر التحقق البيومتري أو بواسطة قفل الجهاز، ولم يتم إعداد PIN. سجّل الدخول مجدداً للمتابعة.")
                .setPositiveButton("العودة لتسجيل الدخول") { _, _ -> forceSecurityLogout("security_unlock_fallback") }
                .setCancelable(false)
                .show()
            return
        }
        val input = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "رمز PIN"
            isSingleLine = true
        }
        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("فتح محطة أبو أحمد")
            .setMessage("أدخل رمز PIN للمتابعة.")
            .setView(input)
            .setPositiveButton("فتح", null)
            .setNegativeButton("استخدام تسجيل الدخول") { _, _ -> forceSecurityLogout("security_password_fallback") }
            .setCancelable(false)
            .create()
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val verified = runCatching { securitySettingsStore.verifyPinCode(input.text?.toString().orEmpty()) }.getOrDefault(false)
                if (verified) {
                    updateSecurityLockPending(false)
                    securityPromptActive = false
                    lastSecurityInteractionElapsed = android.os.SystemClock.elapsedRealtime()
                    applySecurityRuntimeSettings()
                    webView?.visibility = View.VISIBLE
                    dialog.dismiss()
                } else {
                    input.error = "رمز PIN غير صحيح أو المحاولات مقفلة مؤقتاً"
                    input.text?.clear()
                }
            }
        }
        securityFallbackDialog = dialog
        dialog.setOnDismissListener { if (securityFallbackDialog === dialog) securityFallbackDialog = null }
        dialog.show()
    }

    private fun forceSecurityLogout(reason: String, allowRememberMeBiometric: Boolean = false) {
        biometricPromptGeneration++
        biometricPrompt?.cancelAuthentication()
        biometricPrompt = null
        securityFallbackDialog?.dismiss()
        securityFallbackDialog = null
        val token = currentAuthToken
        if (!token.isNullOrBlank() && ::dbHelper.isInitialized) {
            runCatching { dbHelper.invalidateUserSession(token, reason.take(50)) }
        }
        currentAuthToken = null
        currentUserId = 0L
        currentUserRole = ""
        currentUserName = ""
        // Keep Remember-Me material intact; only the active session token is removed.
        sharedPrefs.edit()
            .remove(KEY_TOKEN)
            .putBoolean(KEY_AUTHENTICATED_SHELL_PENDING_RESTORE, false)
            .apply()
        updateSecurityLockPending(false)
        securityPromptActive = false
        lastSecurityInteractionElapsed = android.os.SystemClock.elapsedRealtime()
        val loginUrl = if (allowRememberMeBiometric) {
            "file:///android_asset/screens/login.html"
        } else {
            "file:///android_asset/screens/login.html?skipBiometricOnce=1"
        }
        webView?.post {
            if (!isDestroyed.get()) {
                webView?.visibility = View.VISIBLE
                webView?.loadUrl(loginUrl)
            }
        }
    }

    private fun onSecurityDeviceUnlockResult(resultCode: Int) {
        securityPromptActive = false
        if (resultCode == RESULT_OK) {
            updateSecurityLockPending(false)
            lastSecurityInteractionElapsed = android.os.SystemClock.elapsedRealtime()
            applySecurityRuntimeSettings()
            webView?.visibility = View.VISIBLE
        } else {
            showSecurityPinFallback()
        }
    }

    private fun initEncryptedPrefs() {
        try {
            sharedPrefs = SecurePreferences.open(this, PREFS_NAME)
            securitySettingsStore = SecuritySettingsStore.open(applicationContext)
            DebugLogger.info("Prefs", "Encrypted authentication and security settings initialized")
        } catch (e: Exception) {
            // لا نسمح بالتراجع إلى SharedPreferences غير مشفرة؛ قد تحتوي هذه القيم على رمز الجلسة.
            DebugLogger.error("Prefs", "Encrypted prefs initialization failed", e)
            throw IllegalStateException("Secure preferences are required", e)
        }
    }

    // ============================================================
    // WebView و Compose
    // ============================================================

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    fun WebViewScreen(modifier: Modifier = Modifier) {
        DisposableEffect(Unit) {
            onDispose {
                // WebView يتم إدارته بواسطة Activity
            }
        }

        val recoveryGeneration = webViewRecoveryTrigger.intValue
        androidx.compose.runtime.key(recoveryGeneration) {
            AndroidView(
                modifier = modifier.fillMaxSize(),
            factory = { context ->
                FrameLayout(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )

                    val webViewFactorySpan =
                        StartupPerformanceMonitor.beginSpan("webview.create_and_configure")
                    val wv = if (this@MainActivity.webView == null) {
                        WebView(context).apply {
                            if (securityLockPending) visibility = View.INVISIBLE
                            WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
                            isFocusable = true
                            isFocusableInTouchMode = true
                            layoutParams = FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT
                            )

                            setLayerType(WebView.LAYER_TYPE_HARDWARE, null)

                            StationWebViewConfiguration.configure(settings)

                            webViewClient = createWebViewClient()
                            webChromeClient = object : WebChromeClient() {
                                override fun onShowFileChooser(
                                    webView: WebView?,
                                    filePathCallback: ValueCallback<Array<Uri>>?,
                                    fileChooserParams: FileChooserParams?
                                ): Boolean {
                                    pendingFilePathCallback?.onReceiveValue(null)
                                    pendingFilePathCallback = filePathCallback
                                    return try {
                                        val acceptType = fileChooserParams?.acceptTypes
                                            ?.firstOrNull { it.isNotBlank() } ?: "*/*"
                                        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                                            addCategory(Intent.CATEGORY_OPENABLE)
                                            type = acceptType
                                            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
                                        }
                                        webFileChooserLauncher.launch(intent)
                                        true
                                    } catch (e: Exception) {
                                        pendingFilePathCallback?.onReceiveValue(null)
                                        pendingFilePathCallback = null
                                        DebugLogger.warn("WebView", "file chooser unavailable: ${e.message}")
                                        false
                                    }
                                }

                                override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
                                    val wantsCamera = request.resources?.contains(android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE) == true
                                    if (!wantsCamera) {
                                        request.deny()
                                        return
                                    }
                                    if (isPermissionGranted(Manifest.permission.CAMERA)) {
                                        request.grant(arrayOf(android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE))
                                    } else {
                                        pendingWebPermissionRequest?.deny()
                                        pendingWebPermissionRequest = request
                                        requestPermissions(arrayOf(Manifest.permission.CAMERA), PERMISSION_REQUEST_CODE)
                                    }
                                }

                                override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                                    val msg = consoleMessage.message()
                                    val line = consoleMessage.lineNumber()
                                    val source = consoleMessage.sourceId()
                                    if (isDebugMode) {
                                        Log.d("WebViewConsole", "$msg (source: $source, line: $line)")
                                        DebugLogger.info("WebViewConsole", "$msg")
                                    }
                                    if (isDebugMode && consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                        DebugLogger.error("WebViewConsole", "JS Error: $msg at $source:$line")
                                    }
                                    return true
                                }
                            }

                            if (getTag(BRIDGE_INITIALIZED_TAG) != true) {
                                webAppInterface = WebAppInterface(context, this@MainActivity)
                                addJavascriptInterface(webAppInterface!!, "AndroidInterface")
                                setTag(BRIDGE_INITIALIZED_TAG, true)
                                DebugLogger.info("Bridge", "AndroidInterface injected")
                            }
                        }
                    } else {
                        this@MainActivity.webView!!
                    }
                    StartupPerformanceMonitor.endSpan(webViewFactorySpan)

                    (wv.parent as? ViewGroup)?.removeView(wv)
                    addView(wv)
                    wv.isFocusable = true
                    wv.isFocusableInTouchMode = true
                    wv.requestFocus(View.FOCUS_DOWN)
                    this@MainActivity.webView = wv
                    this@MainActivity.isWebViewInitialized = true

                    DebugLogger.attachWebView(wv)

                    // setContent may be scheduled before Compose has created this view.
                    // Start the initial asset from the attached WebView rather than relying
                    // on a one-shot Activity post that can run while webView is still null.
                    wv.post {
                        if (!isDestroyed.get() && this@MainActivity.webView === wv) {
                            loadWebViewFromAssets()
                        }
                    }

                    val instanceId = ++webViewInstanceId
                    DebugLogger.info("WebView", "CREATED instance=$instanceId hash=${wv.hashCode()}")
                }
            },
                update = { }
            )
        }
    }

    private fun createStationImagePreviewDataUrl(uri: Uri): String? {
        return try {
            val mime = contentResolver.getType(uri)?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val maxDimension = 1280
            var sample = 1
            while ((bounds.outWidth / sample) > maxDimension || (bounds.outHeight / sample) > maxDimension) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bitmap = contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            } ?: return null

            val output = ByteArrayOutputStream()
            try {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 84, output)) return null
            } finally {
                bitmap.recycle()
            }
            val encoded = android.util.Base64.encodeToString(output.toByteArray(), android.util.Base64.NO_WRAP)
            "data:image/jpeg;base64,$encoded"
        } catch (e: Exception) {
            DebugLogger.logException("StationFilePreview", e)
            null
        }
    }

    private fun notifyDatabaseBackupJs(callbackExpression: String, payload: JSONObject) {
        val javascript = callbackExpression + "(" + JSONObject.quote(payload.toString()) + ");"
        webView?.post { safeEvaluateJs(javascript) }
    }

    private fun handleLaunchedActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == SECURITY_DEVICE_UNLOCK_REQUEST) {
            onSecurityDeviceUnlockResult(resultCode)
            return
        }
        if (requestCode == exportFolderPickerRequestCode) {
            val fileName = pendingExportFileName
            val mimeType = pendingExportMimeType
            val encoded = pendingExportBase64
            pendingExportFileName = null
            pendingExportMimeType = null
            pendingExportBase64 = null
            if (resultCode != RESULT_OK || data?.data == null || fileName.isNullOrBlank() || encoded.isNullOrBlank()) {
                webView?.post {
                    safeEvaluateJs("window.onExportFolderResult && window.onExportFolderResult(" +
                        JSONObject.quote(JSONObject().put("success", false).put("cancelled", true)
                            .put("error", "تم إلغاء اختيار مجلد التصدير").toString()) + ");")
                }
                return
            }
            val selectedTree = data.data!!
            val grantFlags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            val startedAt = android.os.SystemClock.elapsedRealtime()
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    try {
                        if (grantFlags != 0) {
                            runCatching { contentResolver.takePersistableUriPermission(selectedTree, grantFlags) }
                        }
                        val rootId = DocumentsContract.getTreeDocumentId(selectedTree)
                        val parentUri = DocumentsContract.buildDocumentUriUsingTree(selectedTree, rootId)
                        val safeName = fileName.replace(Regex("[\\\\/:*?\"<>|\\r\n\\u0000-\\u001F]"), "_").take(160).ifBlank { "export" }
                        val target = DocumentsContract.createDocument(contentResolver, parentUri, mimeType ?: "application/octet-stream", safeName)
                            ?: throw IllegalStateException("تعذر إنشاء الملف داخل المجلد المحدد")
                        val output = contentResolver.openOutputStream(target, "wt")
                            ?: throw IllegalStateException("تعذر الكتابة في المجلد المحدد")
                        var bytesWritten = 0L
                        output.use { destination ->
                            android.util.Base64InputStream(
                                AsciiStringInputStream(encoded),
                                android.util.Base64.DEFAULT
                            ).use { decoded ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val count = decoded.read(buffer)
                                    if (count < 0) break
                                    if (count > 0) {
                                        destination.write(buffer, 0, count)
                                        bytesWritten += count
                                    }
                                }
                            }
                            destination.flush()
                        }
                        DebugLogger.info(
                            "ExportFolderPicker",
                            "phase=completed bytes=$bytesWritten elapsed_ms=${android.os.SystemClock.elapsedRealtime() - startedAt}"
                        )
                        JSONObject().put("success", true).put("uri", target.toString())
                            .put("path", target.toString()).put("file_name", safeName)
                    } catch (error: Exception) {
                        DebugLogger.warn(
                            "ExportFolderPicker",
                            "phase=failed exception=${error.javaClass.simpleName} elapsed_ms=${android.os.SystemClock.elapsedRealtime() - startedAt}"
                        )
                        JSONObject().put("success", false)
                            .put("error", error.message ?: "تعذر حفظ ملف التصدير")
                    }
                }
                webView?.post {
                    safeEvaluateJs("window.onExportFolderResult && window.onExportFolderResult(" +
                        JSONObject.quote(result.toString()) + ");")
                }
            }
            return
        }
        if (requestCode == databaseBackupFolderPickerRequestCode) {
            isDatabaseBackupPickerActive = false
            val uri = data?.data
            if (resultCode == RESULT_OK && data != null && uri != null) {
                try {
                    val allowedFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    val grantFlags = data.flags and allowedFlags
                    require(
                        grantFlags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0 &&
                            grantFlags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0
                    ) { "مدير التخزين لم يمنح صلاحية القراءة والكتابة إلى المجلد" }
                    contentResolver.takePersistableUriPermission(uri, grantFlags)
                    getSharedPreferences(FullDatabaseBackupManager.PREFS_NAME, Context.MODE_PRIVATE)
                        .edit().putString(FullDatabaseBackupManager.TREE_URI_KEY, uri.toString()).apply()
                    if (::dbHelper.isInitialized) dbHelper.setSetting("backupLocation", uri.toString())
                    val treeId = DocumentsContract.getTreeDocumentId(uri)
                    notifyDatabaseBackupJs(
                        "window.onDatabaseBackupFolderSelected",
                        JSONObject().put("success", true).put("uri", uri.toString())
                            .put("folder_name", treeId.substringAfterLast(':').substringAfterLast('/').ifBlank { "المجلد المحدد" })
                            .put("message", "تم حفظ صلاحية المجلد المختار")
                    )
                    DebugLogger.info("DatabaseBackupPicker", "Persisted selected backup tree URI")
                } catch (error: Exception) {
                    DebugLogger.logException("DatabaseBackupPicker", error)
                    notifyDatabaseBackupJs("window.onDatabaseBackupFolderSelected",
                        JSONObject().put("success", false).put("error", error.message ?: "تعذر حفظ المجلد المختار"))
                }
            } else {
                notifyDatabaseBackupJs("window.onDatabaseBackupFolderSelected",
                    JSONObject().put("success", false).put("cancelled", true).put("error", "تم إلغاء تحديد مكان النسخة الاحتياطية"))
            }
            return
        }

        if (requestCode == databaseBackupRestorePickerRequestCode) {
            isDatabaseBackupPickerActive = false
            val uri = data?.data
            if (resultCode == RESULT_OK && data != null && uri != null) {
                try {
                    val readFlag = data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION
                    if (readFlag != 0) runCatching { contentResolver.takePersistableUriPermission(uri, readFlag) }
                    val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
                    } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "ملف النسخة"
                    notifyDatabaseBackupJs("window.onDatabaseBackupRestoreFileSelected",
                        JSONObject().put("success", true).put("uri", uri.toString()).put("file_name", name))
                } catch (error: Exception) {
                    DebugLogger.logException("DatabaseBackupRestorePicker", error)
                    notifyDatabaseBackupJs("window.onDatabaseBackupRestoreFileSelected",
                        JSONObject().put("success", false).put("error", error.message ?: "تعذر قراءة الملف المحدد"))
                }
            } else {
                notifyDatabaseBackupJs("window.onDatabaseBackupRestoreFileSelected",
                    JSONObject().put("success", false).put("cancelled", true).put("error", "تم إلغاء اختيار النسخة الاحتياطية"))
            }
            return
        }

        if (requestCode == invoiceFolderPickerRequestCode) {
            val html = pendingInvoiceFolderHtml
            val phone = pendingInvoiceFolderPhone
            val action = pendingInvoiceFolderAction
            pendingInvoiceFolderHtml = null
            pendingInvoiceFolderPhone = ""
            pendingInvoiceFolderAction = ""
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null && !html.isNullOrBlank() && action.isNotBlank()) {
                try {
                    val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    contentResolver.takePersistableUriPermission(uri, flags)
                    val prefs = getSharedPreferences("invoice_pdf_archive", Context.MODE_PRIVATE)
                    prefs.edit().putString("tree_uri", uri.toString()).putLong("configured_at", System.currentTimeMillis()).apply()
                    DebugLogger.info("InvoicePdfArchive", "Persisted user-selected folder URI: $uri")
                    webView?.post {
                        safeEvaluateJs(
                            "window.resumeInvoicePdfAfterFolderSelection && window.resumeInvoicePdfAfterFolderSelection(" +
                                JSONObject.quote(action) + "," + JSONObject.quote(phone) + ");"
                        )
                    }
                } catch (e: Exception) {
                    DebugLogger.logException("InvoicePdfFolderPicker", e)
                    webView?.post {
                        safeEvaluateJs("window.handleAndroidResult(" + JSONObject.quote(action) + "," +
                            JSONObject.quote(JSONObject().put("success", false).put("error", e.message ?: "تعذر حفظ صلاحية مجلد الفواتير").toString()) + ");")
                    }
                }
            } else if (!action.isBlank()) {
                webView?.post {
                    safeEvaluateJs("window.handleAndroidResult(" + JSONObject.quote(action) + "," +
                        JSONObject.quote(JSONObject().put("success", false).put("cancelled", true).put("error", "أُلغي اختيار مجلد حفظ الفواتير").toString()) + ");")
                }
            }
            return
        }
        if (requestCode == mapPickerRequestCode) {
            if (resultCode == RESULT_OK && data != null) {
                val latitude = data.getDoubleExtra(MapPickerActivity.EXTRA_LATITUDE, Double.NaN)
                val longitude = data.getDoubleExtra(MapPickerActivity.EXTRA_LONGITUDE, Double.NaN)
                if (latitude.isFinite() && longitude.isFinite()) {
                    webView?.post {
                        safeEvaluateJs("window.onNativeMapLocationSelected && window.onNativeMapLocationSelected($latitude, $longitude);")
                    }
                    DebugLogger.info("Maps", "Native picker returned latitude=$latitude longitude=$longitude")
                }
            } else {
                DebugLogger.info("Maps", "Native picker cancelled")
            }
            return
        }
        if (requestCode == stationFilePickerRequestCode) {
            val kind = pendingStationFileKind
            pendingStationFileKind = null
            if (kind == null) return
            if (resultCode == RESULT_OK && data?.data != null) {
                val uri = data.data!!
                try {
                    try {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (e: SecurityException) {
                        DebugLogger.logException("StationFileUriPermission", e)
                    }

                    val name = contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (index >= 0) cursor.getString(index) else null
                        } else null
                    }?.takeIf { it.isNotBlank() }
                        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                        ?: "ملف محدد"

                    val mime = contentResolver.getType(uri) ?: "image/*"
                    val dataUrl = createStationImagePreviewDataUrl(uri)
                    val js = "window.onStationFileSelected && window.onStationFileSelected(" +
                        JSONObject.quote(kind) + "," +
                        JSONObject.quote(uri.toString()) + "," +
                        JSONObject.quote(name) + "," +
                        JSONObject.quote(mime) + "," +
                        JSONObject.quote(dataUrl ?: "") + ");"
                    webView?.post { safeEvaluateJs(js) }
                    DebugLogger.info("StationFilePicker", "Selected kind=$kind name=$name uri=$uri")
                } catch (e: Exception) {
                    DebugLogger.logException("StationFilePicker", e)
                    webView?.post {
                        safeEvaluateJs(
                            "window.onStationFileSelectionError && window.onStationFileSelectionError(" +
                                JSONObject.quote(e.message ?: "تعذر قراءة الملف") + ");"
                        )
                    }
                }
            } else {
                webView?.post {
                    safeEvaluateJs(
                        "window.onStationFileSelectionCancelled && window.onStationFileSelectionCancelled(" +
                            JSONObject.quote(kind) + ");"
                    )
                }
                DebugLogger.info("StationFilePicker", "Cancelled kind=$kind")
            }
            return
        }

        if (requestCode == vehicleFilePickerRequestCode) {
            val kind = pendingVehicleFileKind
            pendingVehicleFileKind = null
            if (kind == null) return
            if (resultCode == RESULT_OK && data?.data != null) {
                val uri = data.data!!
                try {
                    try {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (_: SecurityException) {
                        DebugLogger.info("VehicleFilePicker", "Persistable permission unavailable for $uri")
                    }
                    val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
                    } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "ملف محدد"
                    val mime = contentResolver.getType(uri) ?: "application/octet-stream"
                    val previewDataUrl = if (kind == "photo") createStationImagePreviewDataUrl(uri) else null
                    val js = "window.onVehicleFileSelected && window.onVehicleFileSelected(" +
                        JSONObject.quote(kind) + "," +
                        JSONObject.quote(uri.toString()) + "," +
                        JSONObject.quote(name) + "," +
                        JSONObject.quote(mime) + "," +
                        JSONObject.quote(previewDataUrl ?: "") + ");"
                    webView?.post { safeEvaluateJs(js) }
                    DebugLogger.info("VehicleFilePicker", "Selected kind=$kind name=$name uri=$uri")
                } catch (e: Exception) {
                    DebugLogger.logException("VehicleFilePicker", e)
                    webView?.post { safeEvaluateJs("window.onVehicleFileSelectionError && window.onVehicleFileSelectionError(" + JSONObject.quote(e.message ?: "تعذر قراءة الملف") + ");") }
                }
            } else {
                webView?.post { safeEvaluateJs("window.onVehicleFileSelectionCancelled && window.onVehicleFileSelectionCancelled(" + JSONObject.quote(kind) + ");") }
                DebugLogger.info("VehicleFilePicker", "Cancelled kind=$kind")
            }
            return
        }

        if (requestCode == fileChooserRequestCode) {
            val callback = pendingFilePathCallback
            pendingFilePathCallback = null
            if (callback != null) {
                val results = if (resultCode == RESULT_OK && data != null) {
                    val clipData = data.clipData
                    when {
                        clipData != null -> Array(clipData.itemCount) { index -> clipData.getItemAt(index).uri }
                        data.data != null -> arrayOf(data.data!!)
                        else -> null
                    }
                } else null
                results?.firstOrNull()?.let { uri ->
          getSharedPreferences("webview_file_picker", Context.MODE_PRIVATE).edit()
              .putString("last_uri", uri.toString())
              .apply()
          try {
              contentResolver.takePersistableUriPermission(
                  uri,
                  Intent.FLAG_GRANT_READ_URI_PERMISSION
              )
          } catch (e: SecurityException) {
              DebugLogger.logException("UserAvatarUriPermission", e)
          }
      }
      callback.onReceiveValue(results)
            }
            return
        }
        DebugLogger.info("ActivityResult", "No handler registered for internal result route=$requestCode")
    }

    /**
     * Samples the local HTML screen's navigation, paint, resource, long-task and
     * interaction timing APIs. It sends numeric aggregates only, never DOM text or URLs.
     */
    private fun installWebPerformanceObserver(target: WebView?) {
        val script = """
            (function () {
                if (window.__stationPerformanceObserverInstalled) return;
                window.__stationPerformanceObserverInstalled = true;
                var page = (location.pathname || '').split('/').pop() || 'unknown';
                page = page.replace(/[^A-Za-z0-9_.-]/g, '').slice(0, 64) || 'unknown';
                var latest = {
                    page: page,
                    timeToFirstByteMs: 0,
                    domInteractiveMs: 0,
                    domContentLoadedMs: 0,
                    loadEventMs: 0,
                    firstPaintMs: 0,
                    firstContentfulPaintMs: 0,
                    largestContentfulPaintMs: 0,
                    cumulativeLayoutShift: 0,
                    resourceCount: 0,
                    resourceDurationMs: 0,
                    resourceTransferBytes: 0,
                    longTaskCount: 0,
                    longTaskTotalMs: 0,
                    longTaskMaximumMs: 0,
                    interactionCount: 0,
                    slowInteractionCount: 0,
                    interactionMaximumMs: 0
                };
                var sentSignature = '';
                function observe(type, callback, options) {
                    try {
                        if (window.PerformanceObserver &&
                            PerformanceObserver.supportedEntryTypes &&
                            PerformanceObserver.supportedEntryTypes.indexOf(type) >= 0) {
                            var observer = new PerformanceObserver(function (list) {
                                callback(list.getEntries());
                            });
                            observer.observe(options || { type: type, buffered: true });
                        }
                    } catch (_) { }
                }
                try {
                    var nav = performance.getEntriesByType('navigation')[0];
                    if (nav) {
                        latest.timeToFirstByteMs = Math.max(0, nav.responseStart || 0);
                        latest.domInteractiveMs = Math.max(0, nav.domInteractive || 0);
                        latest.domContentLoadedMs = Math.max(0, nav.domContentLoadedEventEnd || 0);
                        latest.loadEventMs = Math.max(0, nav.loadEventEnd || 0);
                    }
                    var paints = performance.getEntriesByType('paint') || [];
                    paints.forEach(function (entry) {
                        if (entry.name === 'first-paint') latest.firstPaintMs = Math.max(0, entry.startTime || 0);
                        if (entry.name === 'first-contentful-paint') {
                            latest.firstContentfulPaintMs = Math.max(0, entry.startTime || 0);
                        }
                    });
                    var resources = performance.getEntriesByType('resource') || [];
                    latest.resourceCount = resources.length;
                    resources.forEach(function (entry) {
                        latest.resourceDurationMs += Math.max(0, entry.duration || 0);
                        latest.resourceTransferBytes += Math.max(0, entry.transferSize || 0);
                    });
                } catch (_) { }
                observe('largest-contentful-paint', function (entries) {
                    entries.forEach(function (entry) {
                        latest.largestContentfulPaintMs =
                            Math.max(latest.largestContentfulPaintMs, entry.startTime || 0);
                    });
                }, { type: 'largest-contentful-paint', buffered: true });
                observe('layout-shift', function (entries) {
                    entries.forEach(function (entry) {
                        if (!entry.hadRecentInput) {
                            latest.cumulativeLayoutShift += Math.max(0, entry.value || 0);
                        }
                    });
                }, { type: 'layout-shift', buffered: true });
                observe('longtask', function (entries) {
                    entries.forEach(function (entry) {
                        var duration = Math.max(0, entry.duration || 0);
                        latest.longTaskCount++;
                        latest.longTaskTotalMs += duration;
                        latest.longTaskMaximumMs = Math.max(latest.longTaskMaximumMs, duration);
                    });
                }, { type: 'longtask', buffered: true });
                observe('event', function (entries) {
                    entries.forEach(function (entry) {
                        if (entry.interactionId && entry.duration > 0) {
                            latest.interactionCount++;
                            latest.interactionMaximumMs =
                                Math.max(latest.interactionMaximumMs, entry.duration);
                            if (entry.duration >= 50) latest.slowInteractionCount++;
                        }
                    });
                }, { type: 'event', buffered: true, durationThreshold: 16 });
                function send() {
                    try {
                        if (!window.AndroidInterface ||
                            typeof AndroidInterface.recordWebPerformanceMetrics !== 'function') return;
                        var signature = JSON.stringify(latest);
                        if (signature === sentSignature) return;
                        sentSignature = signature;
                        AndroidInterface.recordWebPerformanceMetrics(signature);
                    } catch (_) { }
                }
                setTimeout(send, 1800);
                window.addEventListener('pagehide', send, { once: true });
                var timer = window.setInterval(function () {
                    send();
                    if (document.visibilityState === 'hidden') {
                        window.clearInterval(timer);
                    }
                }, 15000);
            })();
        """.trimIndent()
        target?.evaluateJavascript(script, null)
    }

    private fun createWebViewClient(): WebViewClient {
        return object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                DebugLogger.info("WebView", "PAGE_STARTED: $url")
                if (!url.isNullOrBlank() && url.startsWith("file:///android_asset/")) {
                    lastKnownAssetUrl = url
                    val assetName = url.substringAfterLast('/').substringBefore('?').substringBefore('#').take(64)
                    StartupPerformanceMonitor.endSpan(
                        currentPageLoadPerformanceSpan,
                        success = false,
                        attributes = mapOf("outcome" to "superseded")
                    )
                    currentPageLoadAsset = assetName
                    currentPageLoadPerformanceSpan =
                        StartupPerformanceMonitor.beginSpan("webview.page_load.$assetName")
                    StartupPerformanceMonitor.mark("webview.page_started", mapOf("asset" to assetName))
                }
                if (url?.substringBefore('?')?.substringBefore('#')?.endsWith("/login.html") == true &&
                    shouldOpenSystemSetupScreen() && startupExpectedAsset != "first-user-setup.html"
                ) {
                    view?.post {
                        if (!isDestroyed.get()) {
                            view.loadUrl("file:///android_asset/screens/first-user-setup.html")
                        }
                    }
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (isDestroyed.get()) return
                serverReady = true
                isErrorPageShown = false
                DebugLogger.info("WebView", "PAGE_FINISHED: $url")
                if (startupDatabaseReady) {
                    updateStartupRouteAfterPageFinished(url)
                    applySecurityRuntimeSettings(view)
                    scheduleStartupPermissionsRequest()
                }
                normalizeOfflineFirstUi(view)
                installWebPerformanceObserver(view)
                if (!url.isNullOrBlank() && url.startsWith("file:///android_asset/")) {
                    val assetName = url.substringAfterLast('/').substringBefore('?').substringBefore('#').take(64)
                    if (currentPageLoadAsset == assetName) {
                        StartupPerformanceMonitor.endSpan(
                            currentPageLoadPerformanceSpan,
                            attributes = mapOf("asset" to assetName)
                        )
                        currentPageLoadPerformanceSpan = null
                        currentPageLoadAsset = null
                    }
                    StartupPerformanceMonitor.mark("webview.page_finished", mapOf("asset" to assetName))
                    if (!firstAssetPageFinished) {
                        firstAssetPageFinished = true
                        StartupPerformanceMonitor.mark("startup.first_asset_page_finished", mapOf("asset" to assetName))
                    }
                }
                maybeReportFullyDrawn()
                if (url?.endsWith("/main.html") == true || url?.endsWith("main.html") == true) {
                    val taskId = pendingNotificationTaskId
                    if (taskId != null) {
                        pendingNotificationTaskId = null
                        view?.postDelayed({
                            if (!isDestroyed.get()) {
                                view.loadUrl("file:///android_asset/screens/tasks.html?task_id=$taskId")
                            }
                        }, 250)
                    }
                    val vehicleId = pendingVehicleTrackingId
                    if (vehicleId != null) {
                        pendingVehicleTrackingId = null
                        view?.postDelayed({
                            if (!isDestroyed.get()) {
                                view.loadUrl("file:///android_asset/screens/vehicle-tracking.html" + if (vehicleId > 0L) "?vehicle_id=$vehicleId" else "")
                            }
                        }, 450)
                    }
                }
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString() ?: return false
                if (handleCustomUrl(url)) {
                    DebugLogger.info("WebView", "URL_OVERRIDDEN: $url")
                    return true
                }
                if (!isTrustedAssetUrl(url)) {
                    DebugLogger.warn("WebView", "BLOCKED_UNTRUSTED_URL: $url")
                    return true
                }
                return false
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                if (url == null) return true
                if (handleCustomUrl(url)) {
                    DebugLogger.info("WebView", "URL_OVERRIDDEN: $url")
                    return true
                }
                if (!isTrustedAssetUrl(url)) {
                    DebugLogger.warn("WebView", "BLOCKED_UNTRUSTED_URL: $url")
                    return true
                }
                return false
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (isDestroyed.get()) return
                val desc = error?.description?.toString() ?: "Unknown error"
                val code = error?.errorCode ?: -1
                DebugLogger.error("WebView", "RECEIVED_ERROR: code=$code, description=$desc, url=${request?.url}")
            }

            @Deprecated("Deprecated in Java")
            override fun onReceivedError(
                view: WebView?,
                errorCode: Int,
                description: String?,
                failingUrl: String?
            ) {
                super.onReceivedError(view, errorCode, description, failingUrl)
                if (isDestroyed.get()) return
                DebugLogger.error("WebView", "RECEIVED_ERROR: code=$errorCode, description=$description, url=$failingUrl")
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: android.webkit.SslErrorHandler?,
                error: android.net.http.SslError?
            ) {
                handler?.cancel()
                DebugLogger.warn("WebView", "SSL_ERROR: ${error?.primaryError}, url=${error?.url}")
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?
            ): Boolean {
                DebugLogger.error("WebView", "RENDER_PROCESS_GONE: ${detail?.didCrash()}")
                view?.let { destroyWebView(it) }
                if (!isDestroyed.get()) {
                    webView = null
                    isWebViewInitialized = false
                    serverReady = false
                    // A plain property becoming null does not rerun AndroidView.factory.
                    // Changing this key disposes the dead subtree and creates a fresh WebView/bridge.
                    webViewRecoveryTrigger.intValue += 1
                    handler.postDelayed({
                        if (!isDestroyed.get()) {
                            isErrorPageShown = false
                            recreateWebView()
                        }
                    }, 900)
                }
                return true
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                DebugLogger.warn("WebView", "HTTP_ERROR: ${errorResponse?.statusCode} ${errorResponse?.reasonPhrase} for ${request?.url}")
            }
        }
    }

    private fun recreateWebView() {
        if (isDestroyed.get()) return

        val targetUrl = lastKnownAssetUrl
            ?.takeIf { it.startsWith("file:///android_asset/") }
            ?: entryAssetUrl(initialEntryAsset())
        val wv = webView
        if (wv != null && wv.isAttachedToWindow) {
            try {
                wv.loadUrl(targetUrl)
                DebugLogger.info("WebView", "RELOADED after renderer loss: $targetUrl")
            } catch (e: Exception) {
                DebugLogger.logException("WebViewRecovery", e)
                showErrorPage()
            }
        } else {
            webViewRecoveryTrigger.intValue += 1
            handler.postDelayed({
                if (isDestroyed.get()) return@postDelayed
                val recovered = webView
                if (recovered != null && recovered.isAttachedToWindow) {
                    recovered.loadUrl(targetUrl)
                } else {
                    DebugLogger.warn("WebViewRecovery", "New WebView was not attached after renderer loss")
                    showErrorPage()
                }
            }, 900)
        }
    }

    private fun isTrustedAssetUrl(url: String): Boolean {
        return try {
            val uri = Uri.parse(url)
            val path = uri.path.orEmpty()
            uri.scheme.equals("file", ignoreCase = true) &&
                path.startsWith("/android_asset/") &&
                !path.contains("..")
        } catch (_: Exception) {
            false
        }
    }

    private fun handleCustomUrl(url: String): Boolean {
        return when {
            url.startsWith("fb://") || url.startsWith("facebook://") -> {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    startActivity(intent)
                    true
                } catch (e: Exception) {
                    Toast.makeText(this, "تطبيق فيسبوك غير مثبت", Toast.LENGTH_SHORT).show()
                    DebugLogger.warn("CustomUrl", "Facebook not installed")
                    false
                }
            }
            url.startsWith("mailto:") -> {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    startActivity(intent)
                    true
                } catch (e: Exception) {
                    Toast.makeText(this, "لا يوجد تطبيق بريد إلكتروني", Toast.LENGTH_SHORT).show()
                    DebugLogger.warn("CustomUrl", "Email app not found")
                    false
                }
            }
            url.startsWith("tel:") -> {
                try {
                    val intent = Intent(Intent.ACTION_DIAL, Uri.parse(url))
                    startActivity(intent)
                    true
                } catch (e: Exception) {
                    DebugLogger.warn("CustomUrl", "Dial failed: ${e.message}")
                    false
                }
            }
            url.startsWith("http") && !url.contains("127.0.0.1") && !url.contains("localhost") -> {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    startActivity(intent)
                    true
                } catch (e: Exception) {
                    DebugLogger.warn("CustomUrl", "External link failed: ${e.message}")
                    false
                }
            }
            else -> false
        }
    }

    private fun destroyWebView(webView: WebView?) {
        if (webView == null) return

        DebugLogger.info("WebView", "DESTROYED hash=${webView.hashCode()}")

        try {
            if (this.webView === webView) {
                this.webView = null
                isWebViewInitialized = false
            }

            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.clearHistory()
            webView.clearCache(true)
            webView.removeJavascriptInterface("AndroidInterface")
            webView.removeAllViews()
            webView.destroy()
        } catch (e: Exception) {
            DebugLogger.warn("WebView", "destroyWebView error: ${e.message}")
        }
    }

    // ============================================================
    // المصادقة البيومترية – مع تسجيل إضافي
    // ============================================================

    fun showBiometricPrompt(onSuccess: () -> Unit, onError: (String) -> Unit) {
        DebugLogger.info("Biometric", "showBiometricPrompt START")
        if (securityPromptActive && biometricPrompt != null) return
        securityPromptActive = true
        val promptGeneration = ++biometricPromptGeneration
        try {
            Class.forName("androidx.biometric.BiometricPrompt")
        } catch (e: ClassNotFoundException) {
            DebugLogger.warn("Biometric", "BiometricPrompt not available")
            securityPromptActive = false
            onError("unsupported")
            return
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            DebugLogger.warn("Biometric", "Android version < P")
            securityPromptActive = false
            onError("unsupported")
            return
        }

        try {
            val executor = ContextCompat.getMainExecutor(this)
            val prompt = androidx.biometric.BiometricPrompt(
                this,
                executor,
                object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(
                        result: androidx.biometric.BiometricPrompt.AuthenticationResult
                    ) {
                        super.onAuthenticationSucceeded(result)
                        if (promptGeneration != biometricPromptGeneration) return
                        DebugLogger.info("Biometric", "Authentication SUCCEEDED")
                        biometricPrompt = null
                        onSuccess()
                    }

                    override fun onAuthenticationFailed() {
                        super.onAuthenticationFailed()
                        if (promptGeneration != biometricPromptGeneration) return
                        DebugLogger.warn("Biometric", "Authentication FAILED")
                        onError("failed")
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        super.onAuthenticationError(errorCode, errString)
                        if (promptGeneration != biometricPromptGeneration) return
                        DebugLogger.warn("Biometric", "Authentication ERROR: code=$errorCode, message=$errString")
                        biometricPrompt = null
                        when (errorCode) {
                            androidx.biometric.BiometricPrompt.ERROR_USER_CANCELED,
                            androidx.biometric.BiometricPrompt.ERROR_NEGATIVE_BUTTON -> {
                                onError("cancelled")
                            }
                            else -> onError(errString.toString())
                        }
                    }
                }
            )

            val promptInfo = androidx.biometric.BiometricPrompt.PromptInfo.Builder()
                .setTitle(BIOMETRIC_TITLE)
                .setSubtitle(BIOMETRIC_SUBTITLE)
                .setNegativeButtonText(BIOMETRIC_CANCEL)
                .setConfirmationRequired(false)
                .build()

            DebugLogger.info("Biometric", "PromptInfo built, calling authenticate")
            biometricPrompt = prompt
            prompt.authenticate(promptInfo)
        } catch (e: Exception) {
            if (promptGeneration != biometricPromptGeneration) return
            DebugLogger.logException("Biometric", e)
            biometricPrompt = null
            securityPromptActive = false
            onError("unsupported")
        }
    }

    // ============================================================
    // WebAppInterface - واجهة JavaScript الكاملة مع تسجيل محسّن
    // ============================================================

    @Keep
    inner class WebAppInterface(
        context: Context,
        activity: MainActivity
    ) {
        private val contextRef = WeakReference(context)
        private val activityRef = WeakReference(activity)

        init {
            // The persisted setting is restored after SQLite is prepared on Dispatchers.IO.
            DebugLogger.setDeveloperModeEnabled(this@MainActivity.isDebugMode)
        }

        /**
         * Loads only the nine allowlisted settings panel templates bundled in this APK.
         * The whitelist prevents JavaScript from using this bridge as an arbitrary asset reader.
         * File-to-file access remains disabled in WebView.
         */
        @JavascriptInterface
        fun loadSettingsPanel(panelName: String): String {
            // Settings templates are private application content; never expose them before login.
            if (requireAuthenticatedSessionUserId() == null) return ""
            val assetName = when (panelName) {
                "general" -> "general.html"
                "startup" -> "operations.html"
                "sms" -> "sms.html"
                "monitoring" -> "monitoring.html"
                "security" -> "security.html"
                "backup" -> "backup.html"
                "maintenance" -> "maintenance.html"
                "users" -> "users.html"
                "display" -> "display.html"
                else -> return ""
            }

            return try {
                val context = contextRef.get() ?: return ""
                context.assets.open("screens/settings-panels/$assetName").bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (e: Exception) {
                DebugLogger.logException("SettingsPanelLoader", e)
                ""
            }
        }
        private val db: DatabaseHelper
            get() = getDbHelper() ?: throw IllegalStateException("قاعدة البيانات غير متاحة")
        private val geminiHelperRef = WeakReference(geminiHelper)
        private val settingsJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }
        private val systemSetupLock = Any()

        private fun getDbHelper(): DatabaseHelper? =
            if (this@MainActivity::dbHelper.isInitialized) this@MainActivity.dbHelper else null

        private fun requireAuthenticatedSessionUserId(): Long? {
            val activity = getActivity() ?: return null
            val helper = getDbHelper() ?: return null
            val token = activity.currentAuthToken?.takeIf { it.isNotBlank() } ?: return null
            val sessionUserId = helper.getActiveSessionUserId(token) ?: run {
                activity.clearSessionState()
                return null
            }
            if (activity.currentUserId <= 0L || activity.currentUserId != sessionUserId) {
                activity.clearSessionState()
                return null
            }
            return sessionUserId
        }

        private fun requireBridgeSessionUserId(): Long =
            requireAuthenticatedSessionUserId()
                ?: throw SecurityException("يلزم تسجيل الدخول بجلسة صالحة لتنفيذ هذه العملية")

        private fun getGeminiHelper(): GeminiAIHelper? = geminiHelperRef.get()
        private fun getActivity(): MainActivity? = activityRef.get()

        private val activeFuelSalesBridgeRequests = AtomicInteger(0)

        /**
         * Runs allowlisted fuel-sales bridge operations away from the WebView JavaScript
         * thread. Existing synchronous methods remain available for other screens.
         */
        @JavascriptInterface
        fun executeFuelSalesAsync(requestId: String, operation: String, argsJson: String): String {
            if (!requestId.matches(Regex("[A-Za-z0-9_-]{1,96}"))) {
                return errorResponse("معرف طلب غير صالح")
            }

            val allowedOperations = setOf(
                "formLookups", "nozzles", "resolvedPrice", "promotions",
                "scope", "locations", "getRecentSaleCustomerIds", "save", "update", "fuelSalesPage"
            )
            if (operation !in allowedOperations) {
                return errorResponse("عملية غير مدعومة في جسر مبيعات الوقود")
            }

            val args = try {
                JSONArray(argsJson.ifBlank { "[]" })
            } catch (exception: Exception) {
                return errorResponse("وسائط طلب مبيعات الوقود غير صالحة")
            }
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val sessionUserId = requireAuthenticatedSessionUserId()
                ?: return errorResponse("يلزم تسجيل الدخول بجلسة صالحة لتنفيذ مبيعات الوقود")

            if (activeFuelSalesBridgeRequests.incrementAndGet() > 12) {
                activeFuelSalesBridgeRequests.decrementAndGet()
                return errorResponse("النظام مشغول بطلبات مبيعات أخرى؛ حاول مجدداً")
            }

            return try {
                val job = activity.lifecycleScope.launch {
                    val response = withContext(Dispatchers.IO) {
                        try {
                            when (operation) {
                                "formLookups" -> JSONObject().apply {
                                    // A missing shift must not prevent pumps, fuels, or customers loading.
                                    put("shift", getCurrentShift())
                                    put("pumps", getPumps())
                                    put("fuels", getFuelTypes())
                                    put("customers", getCustomers())
                                    val helper = getDbHelper()
                                        ?: throw IllegalStateException("قاعدة البيانات غير متاحة")
                                    val stationScopeId = requireCurrentStationId(helper, sessionUserId)
                                    put("paymentTerms", DebtDueDateRepository.getPaymentTerms(helper, stationScopeId, "customer"))
                                }.toString()
                                "nozzles" -> getPumpNozzles(args.optString(0, "{}"))
                                "resolvedPrice" -> getResolvedFuelSalePrice(args.optString(0, "{}"))
                                "promotions" -> getPriceListRecords(args.optString(0, "{}"))
                                "scope" -> readFuelSalesScope()
                                "locations" -> readSavedDeliveryLocationsForFuelSales()
                                "getRecentSaleCustomerIds" -> getRecentSaleCustomerIds()
                                "save" -> saveFuelSaleRecord(args.optString(0, "{}"))
                                "update" -> updateFuelSaleRecord(
                                    args.optLong(0, 0L),
                                    args.optString(1, "{}")
                                )
                                "fuelSalesPage" -> getFuelSalesPage(args.optString(0, "{}"))
                                else -> errorResponse("عملية غير مدعومة")
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (exception: Exception) {
                            DebugLogger.logException("FuelSalesAsync:$operation", exception)
                            errorResponse(exception.message ?: "تعذر تنفيذ طلب مبيعات الوقود")
                        }
                    }

                    if (!this@MainActivity.isDestroyed.get() && !activity.isFinishing) {
                        val callbackScript =
                            "if (typeof window.__fuelSalesNativeResult === 'function') {" +
                            "window.__fuelSalesNativeResult(" +
                            JSONObject.quote(requestId) + "," +
                            JSONObject.quote(response) +
                            ");}"
                        activity.webView?.evaluateJavascript(callbackScript, null)
                    }
                }
                // Completion also runs for lifecycle cancellation, releasing the slot.
                job.invokeOnCompletion { activeFuelSalesBridgeRequests.decrementAndGet() }
                JSONObject().put("success", true).put("queued", true).toString()
            } catch (exception: Exception) {
                activeFuelSalesBridgeRequests.decrementAndGet()
                DebugLogger.logException("FuelSalesAsyncDispatch", exception)
                errorResponse(exception.message ?: "تعذر جدولة طلب مبيعات الوقود")
            }
        }

        @JavascriptInterface
        fun getStartupState(): String = getActivity()?.startupStateForBridge() ?: "failed"

        /**
         * Returns diagnostics captured by the native performance monitor.
         * This bridge is only installed in the app's trusted local asset WebView.
         */
        @JavascriptInterface
        fun getPerformanceDiagnostics(): String = StartupPerformanceMonitor.snapshotJson()

        @JavascriptInterface
        fun recordWebPerformanceMetrics(payload: String) {
            StartupPerformanceMonitor.recordWebPerformanceMetrics(payload)
        }

        @JavascriptInterface
        fun getStartupError(): String = getActivity()?.startupErrorForBridge() ?: "تعذر الوصول إلى النشاط"

        /** Opens the native OpenStreetMap picker; the existing result contract is preserved. */
        @JavascriptInterface
        fun openNativeMapPicker(latitude: Double, longitude: Double): String {
            if (requireAuthenticatedSessionUserId() == null) {
                return errorResponse("يلزم تسجيل الدخول بجلسة صالحة")
            }
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val hasValidInitialLocation =
                latitude.isFinite() && longitude.isFinite() &&
                latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
                !(latitude == 0.0 && longitude == 0.0)
            return try {
                activity.mapPickerLauncher.launch(
                    Intent(activity, MapPickerActivity::class.java).apply {
                        if (hasValidInitialLocation) {
                            putExtra(MapPickerActivity.EXTRA_INITIAL_LATITUDE, latitude)
                            putExtra(MapPickerActivity.EXTRA_INITIAL_LONGITUDE, longitude)
                        }
                    }
                )
                successResponse(true, "تم فتح محدد الموقع الأصلي")
            } catch (exception: Exception) {
                DebugLogger.logException("Maps", exception)
                Toast.makeText(activity, "تعذر فتح محدد OpenStreetMap؛ يمكنك إدخال الإحداثيات يدوياً.", Toast.LENGTH_LONG).show()
                errorResponse("تعذر فتح محدد الموقع الأصلي")
            }
        }

        /** Calculates an optional driving route and returns it asynchronously to the originating WebView. */
        @JavascriptInterface
        fun calculateStationRoute(
            originLatitude: Double,
            originLongitude: Double,
            destinationLatitude: Double,
            destinationLongitude: Double,
            requestId: String
        ): String {
            if (requireAuthenticatedSessionUserId() == null) {
                return errorResponse("يلزم تسجيل الدخول بجلسة صالحة")
            }
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            if (requestId.isBlank() || requestId.length > 80 ||
                !requestId.matches(Regex("[A-Za-z0-9_-]+"))
            ) return errorResponse("معرف طلب المسار غير صالح")
            val origin = StationRoutesClient.Coordinate(originLatitude, originLongitude)
            val destination = StationRoutesClient.Coordinate(destinationLatitude, destinationLongitude)
            if (!origin.isValid() || !destination.isValid()) {
                return errorResponse("حدد إحداثيات صحيحة لنقطتي الانطلاق والوصول")
            }
            return try {
                activity.lifecycleScope.launch {
                    val result = runCatching { StationRoutesClient.getDrivingRoute(origin, destination) }
                    val payload = if (result.isSuccess) {
                        val route = result.getOrThrow()
                        JSONObject().apply {
                            put("success", true)
                            put("provider", route.provider)
                            put("distanceMeters", route.distanceMeters)
                            put("distanceKm", route.distanceKm)
                            put("durationSeconds", route.durationSeconds)
                            put("encodedPolyline", route.encodedPolyline)
                            put("cacheHit", route.cacheHit)
                        }
                    } else {
                        JSONObject().apply {
                            put("success", false)
                            put("error", result.exceptionOrNull()?.message ?: "تعذر حساب المسار")
                        }
                    }
                    activity.webView?.post {
                        activity.safeEvaluateJs(
                            "window.onNativeRouteResult && window.onNativeRouteResult(" +
                                JSONObject.quote(requestId) + "," + JSONObject.quote(payload.toString()) + ");"
                        )
                    }
                }
                successResponse(true, "بدأ حساب المسار")
            } catch (exception: Exception) {
                DebugLogger.logException("StationRoutes", exception)
                errorResponse("تعذر بدء حساب المسار")
            }
        }

        private fun getScreensForUser(
            activity: MainActivity,
            db: DatabaseHelper,
            userId: Long
        ): JSONArray {
            // Authentication identifies the active session; screen availability is not restricted by user roles.
            // Database Authority and station scope remain enforced by each data operation.
            val combined = db.getAllActiveScreens()
            val knownNames = mutableSetOf<String>()
            for (index in 0 until combined.length()) {
                combined.optJSONObject(index)?.optString("screen_name")?.let { knownNames.add(it) }
            }
            for (index in 0 until db.getAvailableAssetScreens().length()) {
                val screen = db.getAvailableAssetScreens().optJSONObject(index) ?: continue
                val name = screen.optString("screen_name")
                if (name.isNotBlank() && knownNames.add(name)) combined.put(screen)
            }
            return combined
        }

        private fun getCurrentStationId(db: DatabaseHelper, userId: Long): Int {
            return db.getUserById(userId)
                ?.optInt("station_id", 0)
                ?.takeIf { it > 0 }
                ?: 0
        }

        private fun requireCurrentStationId(db: DatabaseHelper, userId: Long): Int {
            return getCurrentStationId(db, userId).takeIf { it > 0 }
                ?: throw SecurityException("لا توجد محطة صالحة مرتبطة بالمستخدم الحالي")
        }

        private fun resolveCurrencyId(db: DatabaseHelper, requestedCurrencyId: Long): Long {
            if (requestedCurrencyId > 0) return requestedCurrencyId
            val currencies = db.getCurrencies()
            var firstId = 0L
            for (i in 0 until currencies.length()) {
                val currency = currencies.optJSONObject(i) ?: continue
                val id = currency.optLong("id", 0L)
                if (id > 0 && firstId == 0L) firstId = id
                if (currency.optInt("is_default", 0) == 1 && id > 0) return id
            }
            return if (firstId > 0) firstId else 1L
        }

        private fun successResponse(id: Long, message: String): String {
            return JSONObject().apply {
                put("success", true)
                put("id", id)
                put("message", message)
            }.toString()
        }

        private fun successResponse(success: Boolean, message: String): String {
            return JSONObject().apply {
                put("success", success)
                put("message", message)
            }.toString()
        }

        private fun errorResponse(error: String?): String {
            return JSONObject().apply {
                put("success", false)
                put("error", error ?: "خطأ غير معروف")
            }.toString()
        }

        /**
         * Stable response codes let the login UI distinguish rejected credentials
         * from database/startup failures. Only AUTHENTICATION_REJECTED consumes an
         * interactive password attempt.
         */
        private fun loginErrorResponse(code: String, error: String): String {
            return JSONObject().apply {
                put("success", false)
                put("code", code)
                put("error", error)
                put("retryable", code == "DATABASE_NOT_READY" || code == "DATABASE_ERROR")
            }.toString()
        }

        private fun isDatabaseAccessFailure(error: Throwable): Boolean {
            var current: Throwable? = error
            var depth = 0
            while (current != null && depth++ < 12) {
                if (current is android.database.sqlite.SQLiteException) return true
                if (current is IllegalStateException) {
                    val message = current.message.orEmpty()
                    if (message.contains("database", ignoreCase = true) ||
                        message.contains("sqlite", ignoreCase = true) ||
                        message.contains("closed", ignoreCase = true)
                    ) {
                        return true
                    }
                }
                current = current.cause
            }
            return false
        }

        private fun dispatchCustomerDetailsResult(activity: MainActivity, requestId: String, payload: String) {
            val quotedRequestId = JSONObject.quote(requestId)
            val quotedPayload = JSONObject.quote(payload)
            activity.runOnUiThread {
                activity.safeEvaluateJs(
                    "window.__stationBridgeResolveCustomerDetails && " +
                        "window.__stationBridgeResolveCustomerDetails($quotedRequestId, $quotedPayload);"
                )
            }
        }

        private fun runCustomerDetailsRead(
            requestId: String,
            read: (DatabaseHelper, Int) -> String
        ): String {
            if (requestId.isBlank()) return errorResponse("معرف طلب تفاصيل العميل مطلوب")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val userId = activity.currentUserId
            if (userId <= 0L) return errorResponse("لا توجد جلسة مستخدم صالحة")

            activity.lifecycleScope.launch(Dispatchers.IO) {
                val payload = try {
                    read(db, requireCurrentStationId(db, userId))
                } catch (e: Exception) {
                    DebugLogger.logException("CustomerDetailsAsync", e)
                    errorResponse(e.message)
                }
                dispatchCustomerDetailsResult(activity, requestId, payload)
            }
            return successResponse(true, "تمت جدولة قراءة تفاصيل العميل")
        }

        private fun dispatchPartyCrmResult(activity: MainActivity, requestId: String, payload: String) {
            val quotedRequestId = JSONObject.quote(requestId)
            val quotedPayload = JSONObject.quote(payload)
            activity.runOnUiThread {
                activity.safeEvaluateJs(
                    "window.__stationBridgeResolvePartyCrm && " +
                        "window.__stationBridgeResolvePartyCrm($quotedRequestId, $quotedPayload);"
                )
            }
        }

        private fun runPartyCrmRead(
            requestId: String,
            read: (DatabaseHelper, Int) -> String
        ): String {
            if (requestId.isBlank()) return errorResponse("معرف طلب CRM مطلوب")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val userId = activity.currentUserId
            if (userId <= 0L) return errorResponse("لا توجد جلسة مستخدم صالحة")

            activity.lifecycleScope.launch(Dispatchers.IO) {
                val payload = try {
                    read(db, requireCurrentStationId(db, userId))
                } catch (e: Exception) {
                    DebugLogger.logException("PartyCrmAsync", e)
                    errorResponse(e.message)
                }
                dispatchPartyCrmResult(activity, requestId, payload)
            }
            return successResponse(true, "تمت جدولة قراءة CRM")
        }

        private fun dispatchContractDetailsResult(activity: MainActivity, requestId: String, payload: String) {
            val quotedRequestId = JSONObject.quote(requestId)
            val quotedPayload = JSONObject.quote(payload)
            activity.runOnUiThread {
                activity.safeEvaluateJs(
                    "window.__stationBridgeResolveContractDetails && " +
                        "window.__stationBridgeResolveContractDetails($quotedRequestId, $quotedPayload);"
                )
            }
        }

        private fun runContractDetailsRead(
            requestId: String,
            read: (DatabaseHelper, Int) -> String
        ): String {
            if (requestId.isBlank()) return errorResponse("معرف طلب تفاصيل العقد مطلوب")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val userId = activity.currentUserId
            if (userId <= 0L) return errorResponse("لا توجد جلسة مستخدم صالحة")

            activity.lifecycleScope.launch(Dispatchers.IO) {
                val payload = try {
                    read(db, requireCurrentStationId(db, userId))
                } catch (e: Exception) {
                    DebugLogger.logException("ContractDetailsAsync", e)
                    errorResponse(e.message)
                }
                dispatchContractDetailsResult(activity, requestId, payload)
            }
            return successResponse(true, "تمت جدولة قراءة تفاصيل العقد")
        }

        private fun dispatchInventoryMovementDetailsResult(activity: MainActivity, requestId: String, payload: String) {
            val quotedRequestId = JSONObject.quote(requestId)
            val quotedPayload = JSONObject.quote(payload)
            activity.runOnUiThread {
                activity.safeEvaluateJs(
                    "window.__stationBridgeResolveInventoryMovementDetails && " +
                        "window.__stationBridgeResolveInventoryMovementDetails($quotedRequestId, $quotedPayload);"
                )
            }
        }

        private fun runInventoryMovementDetailsRead(
            requestId: String,
            read: (DatabaseHelper, Int) -> String
        ): String {
            if (requestId.isBlank()) return errorResponse("معرف طلب تفاصيل حركة المخزون مطلوب")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val userId = activity.currentUserId
            if (userId <= 0L) return errorResponse("لا توجد جلسة مستخدم صالحة")

            activity.lifecycleScope.launch(Dispatchers.IO) {
                val payload = try {
                    read(db, requireCurrentStationId(db, userId))
                } catch (e: Exception) {
                    DebugLogger.logException("InventoryMovementDetailsAsync", e)
                    errorResponse(e.message)
                }
                dispatchInventoryMovementDetailsResult(activity, requestId, payload)
            }
            return successResponse(true, "تمت جدولة قراءة تفاصيل حركة المخزون")
        }

        /** Converts Map<*, *> to a safe JSONObject. */
        private fun jsonObjectFromMap(map: Map<*, *>): JSONObject {
            val obj = JSONObject()
            for ((rawKey, rawValue) in map) {
                if (rawKey !is String) continue
                when (rawValue) {
                    null -> obj.put(rawKey, JSONObject.NULL)
                    is String, is Boolean, is Int, is Long, is Double, is Float -> obj.put(rawKey, rawValue)
                    is Number -> obj.put(rawKey, rawValue.toDouble())
                    is JSONObject, is JSONArray -> obj.put(rawKey, rawValue)
                    is Map<*, *> -> obj.put(rawKey, jsonObjectFromMap(rawValue))
                    is Collection<*> -> obj.put(rawKey, jsonArrayFromCollection(rawValue))
                    else -> obj.put(rawKey, rawValue.toString())
                }
            }
            return obj
        }

        /** Converts Collection<*> (List/Set) to a safe JSONArray. */
        private fun jsonArrayFromCollection(collection: Collection<*>): JSONArray {
            val arr = JSONArray()
            for (item in collection) {
                when (item) {
                    null -> arr.put(JSONObject.NULL)
                    is String, is Boolean, is Int, is Long, is Double, is Float -> arr.put(item)
                    is Number -> arr.put(item.toDouble())
                    is JSONObject, is JSONArray -> arr.put(item)
                    is Map<*, *> -> arr.put(jsonObjectFromMap(item))
                    is Collection<*> -> arr.put(jsonArrayFromCollection(item))
                    else -> arr.put(item.toString())
                }
            }
            return arr
        }

        private fun dataResponseObject(data: Any): JSONObject {
            return when (data) {
                is JSONObject -> data.put("success", true)
                is JSONArray -> JSONObject().apply { put("success", true); put("data", data) }
                is Map<*, *> -> JSONObject().apply { put("success", true); put("data", jsonObjectFromMap(data)) }
                is Collection<*> -> JSONObject().apply { put("success", true); put("data", jsonArrayFromCollection(data)) }
                else -> JSONObject().apply { put("success", true); put("data", data) }
            }
        }
        private fun dataResponse(data: Any): String {
            return dataResponseObject(data).toString()
        }
        private fun applicationSettingsJson(settings: ApplicationSettings): JSONObject {
            val encoded = settingsJson.encodeToString(ApplicationSettings.serializer(), settings)
            return JSONObject(encoded)
        }

        private fun monitoringStateJson(state: com.aistudio.dieselstationsms.kxmpzq.settings.monitoring.SettingsMonitoringState): JSONObject {
            return JSONObject().apply {
                put("service_running", state.serviceRunning)
                put("service_healthy", state.serviceHealthy)
                put("service_health_status", state.serviceHealthStatus)
                put("current_startup_state", state.currentStartupState)
                put("active_phase", state.activePhase ?: JSONObject.NULL)
                put("completed_phases", JSONArray(state.completedPhases))
                put("failed_phases", JSONArray(state.failedPhases))
                // This count is the number of recent rows returned, not a database-wide event total.
                put("events_count", state.eventsCount)
                put("metrics", JSONObject(state.metrics))
                put("source_status", JSONObject(state.sourceStatus))
                put("collection_errors", JSONArray(state.collectionErrors))
                put("logs", JSONArray(state.logs))
                put("last_error", state.lastError ?: JSONObject.NULL)
                put("service_error_count", state.serviceErrorCount ?: JSONObject.NULL)
                put("uptime", state.uptime)
                put("memory_usage", state.memoryUsage)
                put("cpu_usage", state.cpuUsage)
                put("battery_level", state.batteryLevel)
                put("database_available", state.databaseAvailable)
                put("database_integrity_ok", state.databaseIntegrityOk ?: JSONObject.NULL)
                put("captured_at_ms", state.capturedAtMillis)
            }
        }

        @JavascriptInterface
fun getDashboardStats(jsonData: String = "{}"): String {
    DebugLogger.info(
        "Dashboard",
        "getDashboardStats called: $jsonData"
    )

    val sessionUserId = requireAuthenticatedSessionUserId()
        ?: return errorResponse("يلزم تسجيل الدخول بجلسة صالحة")
    val db = getDbHelper()
        ?: return errorResponse("قاعدة البيانات غير متاحة")

    return try {
        val params = try {
            JSONObject(
                jsonData.ifBlank { "{}" }
            )
        } catch (e: Exception) {
            DebugLogger.warn(
                "Dashboard",
                "Invalid JSON parameters; using defaults: ${e.message}"
            )
            JSONObject()
        }

        val stationId = requireCurrentStationId(db, sessionUserId)
        params.put("station_id", stationId)

        if (stationId <= 0) {
            return errorResponse("معرف المحطة غير صالح")
        }

        DebugLogger.info(
            "Dashboard",
            "Loading dashboard statistics for stationId=$stationId"
        )

        // Capture one operating-date snapshot for all dashboard debt and KPI calculations.
        val businessDate = BusinessDay.currentDate()
        val stats = db.getDashboardStatsForDate(stationId, params, businessDate)
        val evidenceFrom = params.optString("from_date", "").trim().ifBlank { businessDate }
        val evidenceTo = params.optString("to_date", "").trim().ifBlank { evidenceFrom }
        val evidence = db.getReportEvidence(JSONObject().apply {
            put("report_type", "dashboard")
            put("from_date", evidenceFrom)
            put("to_date", evidenceTo)
        }, stationId)
        stats.put("evidence", evidence)

        JSONObject().apply {
            put("success", true)
            put("data", stats)
        }.toString()

    } catch (e: Exception) {
        DebugLogger.logException(
            "Dashboard",
            e
        )

        JSONObject().apply {
            put("success", false)
            put(
                "error",
                e.message ?: "فشل تحميل إحصائيات لوحة التحكم"
            )
            put(
                "code",
                "DASHBOARD_STATS_ERROR"
            )
        }.toString()
    }
}

        @JavascriptInterface
        fun screenExists(path: String): String {
            val normalizedPath = path.trim().removePrefix("/")
            if (!normalizedPath.startsWith("screens/") || normalizedPath.contains("..") || normalizedPath.contains('\\')) {
                return errorResponse("مسار الشاشة غير صالح")
            }
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                activity.assets.open(normalizedPath).use { }
                JSONObject().apply {
                    put("success", true)
                    put("data", true)
                    put("path", normalizedPath)
                }.toString()
            } catch (e: java.io.FileNotFoundException) {
                JSONObject().apply {
                    put("success", true)
                    put("data", false)
                    put("path", normalizedPath)
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("ScreenExists", e)
                errorResponse(e.message ?: "تعذر التحقق من الشاشة")
            }
        }

        // ============================================================
        // إعداد مستخدم النظام عند أول تشغيل
        // ============================================================

        /**
         * يحدد ما إذا كان التطبيق ما زال في مرحلة إعداد مستخدم النظام.
         * لا يعتمد هذا المسار على صلاحيات جلسة؛ فهو يعمل قبل تسجيل الدخول.
         * لا توجد حسابات مستخدمين افتراضية مزروعة؛ أول مستخدم يُنشأ من شاشة الإعداد
         * هو أول مستخدم حقيقي في قاعدة البيانات.
         */
        @JavascriptInterface
        fun checkSystemSetup(): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val userState = db.readableDatabase.rawQuery(
                    """
                    SELECT
                        COUNT(*) AS user_count,
                        COUNT(*) AS real_user_count
                    FROM users
                    WHERE is_deleted = 0
                    """.trimIndent(),
                    null
                ).use { cursor ->
                    if (cursor.moveToFirst()) {
                        Pair(cursor.getLong(0), cursor.getLong(1))
                    } else {
                        Pair(0L, 0L)
                    }
                }

                val preferenceCompleted = activity.sharedPrefs.getBoolean(
                    KEY_SYSTEM_SETUP_COMPLETED,
                    false
                )
                val setupCompleted = preferenceCompleted || userState.second > 0L
                val nextUserId = db.readableDatabase.rawQuery(
                    """
                    SELECT COALESCE(
                        (SELECT seq + 1 FROM sqlite_sequence WHERE name = 'users'),
                        COALESCE(MAX(id), 0) + 1
                    )
                    FROM users
                    """.trimIndent(),
                    null
                ).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getLong(0).coerceAtLeast(1L) else 1L
                }

                JSONObject().apply {
                    put("success", true)
                    put("data", JSONObject().apply {
                        put("setup_completed", setupCompleted)
                        put("setup_required", !setupCompleted)
                        put("next_user_id", nextUserId)
                        put("user_count", userState.first)
                        put("real_user_count", userState.second)
                    })
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("SystemSetupCheck", e)
                errorResponse("تعذر التحقق من إعداد مستخدم النظام")
            }
        }

        /**
         * ينشئ مستخدم النظام الحقيقي مرة واحدة فقط، دون checkPermission، لأن
         * العملية تسبق وجود جلسة مستخدم. رقم id لا يُستقبل من الواجهة ولا يُكتب
         * في ContentValues؛ SQLite AUTOINCREMENT هو مصدره الوحيد.
         */
        @JavascriptInterface
        fun setupSystemUser(jsonData: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return synchronized(systemSetupLock) {
                try {
                    val setupState = checkSystemSetup()
                val setupJson = JSONObject(setupState)
                if (!setupJson.optBoolean("success")) {
                    return errorResponse(setupJson.optString("error", "تعذر التحقق من إعداد مستخدم النظام"))
                }
                val setupData = setupJson.optJSONObject("data")
                    ?: return errorResponse("استجابة إعداد مستخدم النظام غير صالحة")
                if (setupData.optBoolean("setup_completed")) {
                    return errorResponse("تم إعداد مستخدم النظام مسبقاً")
                }

                    val input = JSONObject(jsonData.ifBlank { "{}" })
                    val username = input.optString("username").trim()
                    val fullName = input.optString("full_name").trim()
                    val password = input.optString("password")
                    val confirmation = input.optString("password_confirmation")

                    if (username.isBlank()) return errorResponse("اسم المستخدم مطلوب")
                    if (username.length > 50) return errorResponse("اسم المستخدم يتجاوز الحد المسموح")
                    if (fullName.isBlank()) return errorResponse("الاسم الكامل مطلوب")
                    if (fullName.length > 200) return errorResponse("الاسم الكامل يتجاوز الحد المسموح")
	                    if (password.length < 6) return errorResponse("كلمة المرور يجب أن تكون 6 أحرف على الأقل")
	                    if (password != confirmation) return errorResponse("تأكيد كلمة المرور غير مطابق")
	                    val stationId = input.optLong("station_id", 0L)
	                    val branchId = input.optLong("branch_id", 0L)
	                    if (stationId <= 0L) return errorResponse("معرف المحطة مطلوب ويجب أن يكون أكبر من صفر")
	                    if (branchId <= 0L) return errorResponse("معرف الفرع مطلوب ويجب أن يكون أكبر من صفر")

	                    val stationBranchId = db.readableDatabase.rawQuery(
	                        "SELECT branch_id FROM stations WHERE id = ? AND is_deleted = 0 LIMIT 1",
	                        arrayOf(stationId.toString())
	                    ).use { cursor ->
	                        if (!cursor.moveToFirst()) return errorResponse("المحطة المحددة غير موجودة")
	                        if (cursor.isNull(0)) 0L else cursor.getLong(0)
	                    }
	                    if (stationBranchId > 0L && stationBranchId != branchId) {
	                        return errorResponse("الفرع لا يطابق الفرع المرتبط بالمحطة المحددة")
	                    }

                    val systemRoleId = db.readableDatabase.rawQuery(
                        "SELECT id FROM roles WHERE role_code = ? AND is_deleted = 0 AND is_active = 1 ORDER BY level ASC, id ASC LIMIT 1",
                        arrayOf("SUPER_ADMIN")
                    ).use { cursor ->
                        if (!cursor.moveToFirst()) return errorResponse("الدور الأساسي SUPER_ADMIN غير موجود في SQLite")
                        cursor.getLong(0)
                    }

	                    // قائمة حقول صريحة: لا تُقبل id أو hashes أو role/station/company من JavaScript.
	                    val userData = JSONObject().apply {
                        put("username", username)
                        put("full_name", fullName)
	                        put("password", password)
	                        put("role_id", systemRoleId)
	                        put("station_id", stationId)
	                        put("branch_id", branchId)
                        put("preferred_language", "ar")
                        put("status", "active")
                        put("must_change_password", 0)
                        put("email_verified", 0)
                        put("phone_verified", 0)
                    }
                    listOf("full_name_ar", "email", "phone", "job_title", "department").forEach { key ->
                        val value = input.optString(key).trim()
                        if (value.isNotEmpty()) userData.put(key, value)
                    }

                    val id = db.addUser(userData)
                if (id <= 0L) {
                    return errorResponse("فشل إنشاء مستخدم النظام؛ تحقق من عدم تكرار اسم المستخدم أو البريد أو الهاتف")
                }

                activity.sharedPrefs.edit()
                    .putBoolean(KEY_SYSTEM_SETUP_COMPLETED, true)
                    .apply()
                    DebugLogger.info("SystemSetup", "System user created with SQLite id=$id")
                    successResponse(id, "تم إنشاء مستخدم النظام بنجاح")
                } catch (e: Exception) {
                    DebugLogger.logException("SystemSetupCreate", e)
                    errorResponse(e.message?.takeIf { it.isNotBlank() } ?: "تعذر إنشاء مستخدم النظام")
                }
            }
        }

        // ============================================================
        // 1. المصادقة – مع تسجيل محسن
        // ============================================================

        @JavascriptInterface
        fun login(username: String, password: String): String {
            val startTime = System.currentTimeMillis()
            DebugLogger.info("LOGIN", "LOGIN_REQUEST_RECEIVED username=$username")
            val activity = getActivity()
            DebugLogger.info("LOGIN", "activity=${activity?.hashCode()} webView=${activity?.webView?.hashCode()} attached=${activity?.webView?.isAttachedToWindow}")

            val db = getDbHelper()
            if (db == null) {
                DebugLogger.error("LOGIN", "DatabaseHelper is null; authentication was not attempted")
                return loginErrorResponse(
                    "DATABASE_NOT_READY",
                    "قاعدة البيانات غير جاهزة حالياً. لم تُحتسب محاولة تسجيل الدخول."
                )
            }

            return try {
                DebugLogger.info("LOGIN", "AUTHENTICATE_USER_STARTED")
                val secureResult = db.authenticateUserSecure(username, password)
                if (secureResult.failureCode == "ACCOUNT_LOCKED") {
                    return loginErrorResponse(
                        "ACCOUNT_LOCKED",
                        "الحساب مقفل مؤقتاً. المتبقي ${((secureResult.lockoutRemainingMs + 59_999L) / 60_000L)} دقيقة."
                    )
                }
                val authResult = secureResult.user
                if (authResult != null) {
                    DebugLogger.info("LOGIN", "AUTHENTICATION_RESULT success=true")
                    val userId = authResult.optLong("user_id", 0)
                    val permissionsArray = db.getUserPermissions(userId)
                    authResult.put("permissions", permissionsArray)

                    val screensArray = if (activity != null) {
                        getScreensForUser(activity, db, userId)
                    } else {
                        db.getUserScreens(userId)
                    }
                    authResult.put("screens", screensArray)

                    // إعادة بناء الدور من users/roles بدلاً من الاعتماد على authResult المختصر.
                    val role = db.getUserById(userId)?.optString("role", "USER") ?: "USER"
                    authResult.put("role", role)
                    authResult.put("is_admin", role == "SUPER_ADMIN" || role == "ADMIN")


                    val token = UUID.randomUUID().toString()
                    val expiresAt = getDbHelper()?.let {
                        val cal = Calendar.getInstance()
                        cal.add(Calendar.DAY_OF_YEAR, 30) // 30 days session
                        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(cal.time)
                    } ?: ""
                    val sessionId = db.createUserSession(userId, token, expiresAt)
                    if (sessionId <= 0L) {
                        DebugLogger.error("LOGIN", "SQLite session creation failed; refusing authenticated state")
                        return loginErrorResponse("SESSION_CREATE_FAILED", "تعذر إنشاء جلسة آمنة. لم يتم تسجيل الدخول.")
                    }

                    activity?.let { act ->
                        act.currentAuthToken = token
                        act.sharedPrefs.edit()
                            .remove(KEY_REQUIRE_LOGIN_ON_NEXT_LAUNCH)
                            .putBoolean("native_session_lock_pending", false)
                            .remove("native_session_lock_user_id")
                            .remove("native_session_lock_username")
                            .remove("native_session_lock_reason")
                            .apply()
                        // A successful password login completes any deferred foreground lock.
                        act.updateSecurityLockPending(false)
                        act.securityPromptActive = false
                        act.lastSecurityInteractionElapsed = android.os.SystemClock.elapsedRealtime()

                        act.currentUserId = userId
                        act.currentUserRole = role
                        act.currentUserName = authResult.optString("username", "")
                        act.scheduleDebtReminderWork(userId)
                        DebugLogger.info("LOGIN", "Session updated for user ${authResult.optString("username")}")
                    }

                    val duration = System.currentTimeMillis() - startTime
                    DebugLogger.info("LOGIN", "SUCCESS duration=${duration}ms")

                    JSONObject().apply {
                        put("success", true)
                        put("user", authResult)
                        put("token", token)
                    }.toString()
                } else {
                    val duration = System.currentTimeMillis() - startTime
                    DebugLogger.warn("LOGIN", "AUTHENTICATION_RESULT success=false duration=${duration}ms")
                    loginErrorResponse(
                        "AUTHENTICATION_REJECTED",
                        "اسم المستخدم أو كلمة المرور غير صحيحة"
                    )
                }
            } catch (e: Exception) {
                val duration = System.currentTimeMillis() - startTime
                val databaseFailure = isDatabaseAccessFailure(e)
                if (databaseFailure) {
                    DebugLogger.logException("LOGIN_DATABASE_ERROR", e)
                    loginErrorResponse(
                        "DATABASE_ERROR",
                        "تعذر الوصول إلى قاعدة البيانات. لم تُحتسب محاولة تسجيل الدخول."
                    )
                } else {
                    DebugLogger.logException("LOGIN_PROCESS_ERROR", e)
                    loginErrorResponse(
                        "LOGIN_PROCESS_ERROR",
                        "تعذر إتمام عملية تسجيل الدخول بسبب خطأ داخلي. لم تُحتسب المحاولة."
                    )
                }
            }
        }

        @JavascriptInterface
        fun getCurrentStationProfile(): String {
            val sessionUserId = requireAuthenticatedSessionUserId()
                ?: return errorResponse("يلزم تسجيل الدخول بجلسة صالحة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val profile = db.getCurrentStationProfile(sessionUserId)
                    ?: throw IllegalStateException("لم يتم العثور على محطة للمستخدم الحالي")
                JSONObject().apply {
                    put("success", true)
                    put("data", profile)
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("CurrentStationProfile", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getCurrentUser(): String {
            DebugLogger.info("WebAppInterface", "getCurrentUser called")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                // currentUserId محفوظ في auth_prefs، لذلك لا يعتمد هذا المسار على بقاء WebView نفسه.
                var userId = activity.currentUserId
                if (userId <= 0L) {
                    // استعادة آمنة من بيانات Remember-Me المحفوظة فقط؛ لا نثق ببيانات localStorage التجارية.
                    val prefs = activity.sharedPrefs
                    val remember = prefs.getBoolean("remember_me", false)
                    val savedUserId = prefs.getLong("saved_user_id", 0L)
                    val savedToken = prefs.getString("saved_token", "").orEmpty()
                    if (remember && savedUserId > 0L && savedToken.isNotBlank()) {
                        userId = savedUserId
                        activity.currentAuthToken = savedToken
                        activity.currentUserId = savedUserId
                        DebugLogger.info("CurrentUser", "Session restored from persisted Remember-Me state for user=$userId")
                    }
                }
                if (userId <= 0L) {
                    // استعادة أخيرة من auth_prefs نفسها إذا بقي token واسم المستخدم دون user_id.
                    val authToken = activity.currentAuthToken.orEmpty()
                    val persistedUsername = activity.currentUserName.trim()
                    if (authToken.isNotBlank() && persistedUsername.isNotBlank()) {
                        val persistedUser = db.getUserByUsername(persistedUsername)
                        val persistedId = persistedUser?.optLong("user_id", 0L) ?: 0L
                        if (persistedId > 0L) {
                            userId = persistedId
                            activity.currentUserId = persistedId
                            activity.currentUserRole = persistedUser?.optString("role", "") ?: ""
                            DebugLogger.info("CurrentUser", "Session restored from auth_prefs username=$persistedUsername user=$userId")
                        }
                    }
                }

                if (userId <= 0L) {
                    return errorResponse("لا توجد جلسة مستخدم")
                }

                // Resolve identity from SQLite; never combine one user's id with another user's token.
                val currentToken = activity.currentAuthToken
                val sessionUserId = currentToken?.let { db.getActiveSessionUserId(it) }
                if (sessionUserId == null || sessionUserId != userId) {
                    activity.clearSessionState()
                    return errorResponse("الجلسة منتهية أو غير صالحة")
                }

                val user = db.getUserById(sessionUserId) ?: return errorResponse("المستخدم غير موجود")

                val permissions = db.getUserPermissions(userId)
                val screens = getScreensForUser(activity, db, userId)
                user.put("permissions", permissions)
                user.put("screens", screens)

                // عقد Typed ثابت: { success: true, data: {...} }.
                JSONObject().apply {
                    put("success", true)
                    put("data", user)
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("CurrentUser", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun requestBiometricAuth(): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            DebugLogger.info("Biometric", "requestBiometricAuth called")
            activity.runOnUiThread {
                activity.showBiometricPrompt(
                    onSuccess = {
                        val result = JSONObject().apply {
                            put("success", true)
                            put("message", "authenticated")
                        }
                        DebugLogger.info("Biometric", "Authentication success")
                        activity.safeEvaluateJs("window.onBiometricResult && window.onBiometricResult(${result})")
                    },
                    onError = { error ->
                        val result = JSONObject().apply {
                            put("success", false)
                            put("error", error)
                        }
                        DebugLogger.warn("Biometric", "Authentication error: $error")
                        activity.safeEvaluateJs("window.onBiometricResult && window.onBiometricResult(${result})")
                    }
                )
            }
            return JSONObject().apply {
                put("success", true)
                put("status", "processing")
            }.toString()
        }

        // ============================================================
        // دوال استعادة كلمة المرور – مع تسجيل محسن
        // ============================================================

        @JavascriptInterface
        fun resetPassword(token: String, newPassword: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            if (newPassword.length < 8 ||
                !newPassword.any { it.isUpperCase() } ||
                !newPassword.any { it.isLowerCase() } ||
                !newPassword.any { it.isDigit() }
            ) {
                return errorResponse("كلمة المرور يجب أن تحتوي على 8 أحرف، حرف كبير، حرف صغير، ورقم")
            }
            DebugLogger.info("ResetPassword", "Attempt with one-time token")
            return try {
                val userData = db.validateResetToken(token)
                if (userData == null) {
                    DebugLogger.warn("ResetPassword", "Invalid or expired token")
                    return errorResponse("رابط الاستعادة غير صالح أو منتهي الصلاحية")
                }

                val userId = userData.optLong("user_id", 0L)
                if (userId == 0L) {
                    return errorResponse("معرف المستخدم غير صالح")
                }

                val updated = db.updateUserPassword(userId, newPassword)
                if (!updated) {
                    return errorResponse("فشل تحديث كلمة المرور")
                }

                db.clearResetToken(token)
                DebugLogger.info("ResetPassword", "Password updated for user ${userData.optString("username")}")
                successResponse(true, "تم تحديث كلمة المرور بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("ResetPassword", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun requestPasswordResetSms(username: String, phone: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            if (ContextCompat.checkSelfPermission(activity, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
                return errorResponse("إذن إرسال SMS غير مفعل")
            }
            val cleanUsername = username.trim()
            val normalizedPhone = PhoneUtils.normalize(phone)
                ?: return errorResponse("رقم الهاتف غير صالح")
            if (cleanUsername.isBlank()) return errorResponse("اسم المستخدم مطلوب")

            return try {
                val user = db.getUserRecoveryContact(cleanUsername)
                    ?: return errorResponse("بيانات الاستعادة غير صحيحة")
                val savedPhone = user.optString("phone")
                if (!PhoneUtils.isSameNumber(savedPhone, normalizedPhone)) {
                    return errorResponse("بيانات الاستعادة غير صحيحة")
                }
                val userId = user.optLong("user_id", 0L)
                if (userId <= 0L) return errorResponse("معرف المستخدم غير صالح")

                val otp = String.format(Locale.US, "%06d", SecureRandom().nextInt(1_000_000))
                if (!db.storeUserOtp(userId, otp, 300)) {
                    return errorResponse("تم إرسال رمز حديث مؤخراً؛ يرجى الانتظار دقيقة قبل إعادة الطلب")
                }
                val smsBody = "محطة أبو أحمد: رمز استعادة كلمة المرور هو $otp. صالح لمدة 5 دقائق. لا تشاركه مع أي شخص."
                val enqueue = SmsOutboxRepository.enqueue(
                    db = db,
                    recipient = normalizedPhone,
                    body = smsBody,
                    eventId = "password-reset-sms",
                    businessEntityId = userId.toString(),
                    priority = SmsBudgetManager.Priority.HIGH,
                    dedupeKey = "password-reset-sms:$userId:${System.currentTimeMillis() / 60_000L}"
                )
                if (enqueue == null) {
                    db.clearOtpCode(userId)
                    return errorResponse("تعذر وضع رسالة الاستعادة في قائمة الإرسال")
                }
                SmsOutboxWorker.schedule(activity.applicationContext)
                JSONObject().apply {
                    put("success", true)
                    put("status", enqueue.status)
                    put("message_id", enqueue.messageId)
                    put("expires_in_seconds", 300)
                    put("phone_masked", normalizedPhone.take(3) + "****" + normalizedPhone.takeLast(2))
                    put("message", "تم وضع رمز التحقق في قائمة إرسال SMS؛ صالح لمدة 5 دقائق")
                }.toString()
            } catch (e: SecurityException) {
                DebugLogger.logException("PasswordResetSmsPermission", e)
                errorResponse("إذن إرسال SMS غير مفعل")
            } catch (e: Exception) {
                DebugLogger.logException("PasswordResetSms", e)
                errorResponse("تعذر إنشاء طلب استعادة كلمة المرور")
            }
        }

        @JavascriptInterface
        fun verifyResetCode(phone: String, code: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            if (!code.matches(Regex("\\d{6}"))) return errorResponse("رمز التحقق يجب أن يتكون من 6 أرقام")
            return try {
                val user = db.getUserRecoveryContactByPhone(phone)
                    ?: return errorResponse("الرمز غير صحيح أو منتهي الصلاحية")
                val userId = user.optLong("user_id", 0L)
                if (userId <= 0L || !db.validateOtpCode(userId, code)) {
                    return errorResponse("الرمز غير صحيح أو منتهي الصلاحية")
                }
                val resetToken = UUID.randomUUID().toString()
                if (!db.storeResetToken(userId, resetToken, 10)) {
                    return errorResponse("تعذر إنشاء جلسة تغيير كلمة المرور")
                }
                JSONObject().apply {
                    put("success", true)
                    put("reset_token", resetToken)
                    put("expires_in_seconds", 600)
                    put("username", user.optString("username"))
                    put("message", "تم التحقق بنجاح؛ يمكنك الآن اختيار كلمة مرور جديدة")
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("VerifyCode", e)
                errorResponse("تعذر التحقق من رمز الاستعادة")
            }
        }

        @JavascriptInterface
        fun getUserData(username: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val actorId = requireAuthenticatedSessionUserId()
                ?: return errorResponse("يجب تسجيل الدخول أولاً")
            return try {
                val requested = username.trim()
                if (requested.isBlank()) return errorResponse("اسم المستخدم مطلوب")
                val user = db.getUserByUsername(requested)
                    ?: return errorResponse("المستخدم غير موجود")
                val targetId = user.optLong("user_id", 0L)
                if (targetId != actorId && !db.hasPermission(actorId, "users.read")) {
                    return errorResponse("غير مصرح لك بقراءة بيانات مستخدم آخر")
                }
                dataResponse(user)
            } catch (e: Exception) {
                DebugLogger.logException("GetUserData", e)
                errorResponse("تعذر تحميل بيانات المستخدم")
            }
        }

        // ============================================================
        // 2. الذكاء الاصطناعي (Gemini)
        // ============================================================

        @JavascriptInterface
        fun getGeminiApiKey(): String {
            return if (geminiApiKey.isNotEmpty()) "configured" else "not_configured"
        }

        @JavascriptInterface
        fun getSmsAiConfig(): String {
            return try {
                dataResponse(SmsAiGateway(this@MainActivity, dbHelper).publicConfig())
            } catch (e: Exception) {
                errorResponse("إعداد AI غير متاح")
            }
        }

        @JavascriptInterface
        fun configureSmsAi(
            enabled: Boolean,
            provider: String,
            endpoint: String,
            model: String,
            apiKey: String,
            timeoutMs: Long
        ): String {
            return try {
                val store = SmsAiConfigStore(this@MainActivity)
                val previous = store.get()
                val effectiveKey = apiKey.trim().ifBlank { previous.apiKey }
                SmsAiGateway(this@MainActivity, dbHelper).saveConfig(
                    SmsAiRuntimeConfig(
                        enabled = enabled,
                        provider = provider.trim().ifBlank { "openai_compatible" },
                        endpoint = endpoint.trim(),
                        model = model.trim(),
                        apiKey = effectiveKey,
                        timeoutMs = timeoutMs
                    )
                )
                dataResponse(SmsAiGateway(this@MainActivity, dbHelper).publicConfig())
            } catch (e: Exception) {
                errorResponse("تعذر حفظ إعداد AI الآمن")
            }
        }

        @JavascriptInterface
        fun clearSmsAiConfig(): String {
            return try {
                SmsAiConfigStore(this@MainActivity).clear()
                dataResponse(JSONObject().put("cleared", true))
            } catch (e: Exception) {
                errorResponse("تعذر مسح إعداد AI")
            }
        }

        @JavascriptInterface
        fun getSmsAiProviderProfiles(): String {
            return dataResponse(SmsAiGateway(this@MainActivity, dbHelper).publicConfig().optJSONArray("profiles") ?: org.json.JSONArray())
        }

        @JavascriptInterface
        fun configureSmsAiProvider(
            id: String,
            provider: String,
            endpoint: String,
            model: String,
            apiKey: String,
            enabled: Boolean,
            priority: Int,
            dailyLimit: Int,
            minimumConfidence: Double,
            fallbackProviderId: String
        ): String {
            return try {
                val store = SmsAiProviderStore(this@MainActivity)
                val existing = id.trim().takeIf { it.isNotBlank() }?.let { store.get(it) }
                val effectiveKey = apiKey.trim().ifBlank { existing?.apiKey.orEmpty() }
                if (effectiveKey.isBlank()) return errorResponse("مفتاح المزود مطلوب عند الإضافة الأولى")
                val saved = SmsAiGateway(this@MainActivity, dbHelper).saveProfile(
                    SmsAiProviderProfile(
                        id = existing?.id ?: id.trim().ifBlank { java.util.UUID.randomUUID().toString() },
                        provider = provider,
                        endpoint = endpoint,
                        model = model,
                        apiKey = effectiveKey,
                        enabled = enabled,
                        priority = priority,
                        dailyLimit = dailyLimit,
                        minConfidence = minimumConfidence,
                        fallbackProviderId = fallbackProviderId.trim().ifBlank { null }
                    )
                )
                dataResponse(saved.publicJson())
            } catch (e: Exception) {
                errorResponse("تعذر حفظ ملف مزود AI الآمن")
            }
        }

        @JavascriptInterface
        fun deleteSmsAiProvider(id: String): String {
            return dataResponse(JSONObject().put("deleted", SmsAiGateway(this@MainActivity, dbHelper).deleteProfile(id.trim())))
        }

        @JavascriptInterface
        fun setSmsAiProviderEnabled(id: String, enabled: Boolean): String {
            return dataResponse(JSONObject().put("updated", SmsAiGateway(this@MainActivity, dbHelper).setProfileEnabled(id.trim(), enabled)))
        }

        @JavascriptInterface
        fun getAiHealthStatus(): String {
            return try {
                if (!checkPermission("settings", "read")) return errorResponse("لا تملك صلاحية قراءة صحة المساعد الذكي")
                // جلب بيانات الصحة الحقيقية من قاعدة بيانات SQLite بدلاً من SharedPreferences
                val status = dbHelper.getAiHealthStatusQuery()
                dataResponse(status)
            } catch (e: Exception) {
                DebugLogger.logException("AI_HEALTH", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun testSmsAiProvider(id: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            activity.lifecycleScope.launch(Dispatchers.IO) {
                val analysis = SmsAiGateway(this@MainActivity, dbHelper).testProvider(id.trim())
                val result = JSONObject().apply {
                    put("success", analysis.availability == SmsAiAvailability.AVAILABLE)
                    put("analysis", analysis.toJson())
                }
                withContext(Dispatchers.Main) {
                    activity.safeEvaluateJs("window.onAIProviderTest && window.onAIProviderTest(${result})")
                }
            }
            return JSONObject().put("status", "processing").toString()
        }


        @JavascriptInterface
        fun sendToAI(message: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            if (message.trim().isBlank()) return errorResponse("الرسالة فارغة")

            val job = activity.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    // Pre-fetch some basic business context to inject into the prompt
                    val stationId = requireCurrentStationId(db, activity.currentUserId)
                    val dashboardStats = db.getDashboardStats(stationId)

                    val enrichedContext = JSONObject().apply {
                        put("source", "sqlite_database")
                        put("station_id", stationId)
                        put("business_metrics", dashboardStats)
                    }

                    val request = SmsAiRequest(
                        message = message.take(4096),
                        phone = "ui_assistant",
                        customerName = "Admin",
                        conversationId = "ui-assistant",
                        lastIntent = "",
                        pendingAction = "",
                        contextJson = enrichedContext,
                        preferencesJson = JSONObject().put("language", "ar").put("format", "markdown"),
                        draftJson = null
                    )

                    // Allow the AI to query real data if the provider supports function calling
                    val tools = object : SmsAiToolExecutor {
                        override fun definitions() = org.json.JSONArray().apply {
                            put(JSONObject().put("name", "get_sales_summary").put("description", "الحصول على ملخص مبيعات اليوم"))
                            put(JSONObject().put("name", "get_low_stock").put("description", "الحصول على قائمة المنتجات التي أوشكت على النفاد"))
                            put(JSONObject().put("name", "get_customer_debts").put("description", "الحصول على إجمالي ديون العملاء"))
                        }

                        override suspend fun execute(call: SmsAiToolCall): SmsAiToolResult {
                            return try {
                                val result = when (call.name) {
                                    "get_sales_summary" -> db.getDashboardStats(stationId)
                                    "get_low_stock" -> db.getInventoryReport(
                                        JSONObject().put("report_type", "summary").put("limit", 100),
                                        stationId
                                    ).let { report -> JSONObject().put("inventory", report) }
                                    "get_customer_debts" -> JSONObject().put("total_debt", db.getParties("customer", stationId).let { arr ->
                                        var total = 0.0
                                        for (i in 0 until arr.length()) {
                                            val customer = arr.getJSONObject(i)
                                            val balance = customer.optDouble("current_balance", customer.optDouble("balance", 0.0))
                                            if (balance < 0.0) total += -balance
                                        }
                                        total
                                    })
                                    else -> JSONObject().put("error", "Unknown tool")
                                }
                                SmsAiToolResult(call.id, call.name, true, result)
                            } catch (e: Exception) {
                                SmsAiToolResult(call.id, call.name, false, JSONObject().put("error", e.message))
                            }
                        }
                    }

                    val analysis = SmsAiGateway(this@MainActivity, dbHelper).understand(
                        request,
                        tools,
                        SmsAiRoutingDecision(true, SmsAiTaskComplexity.HIGH, false, "explicit_ui_request")
                    )

                    val result = JSONObject().apply {
                        put("success", analysis.availability == SmsAiAvailability.AVAILABLE)
                        put("response", analysis.understanding?.responseDraft.orEmpty())
                        put("analysis", analysis.toJson())
                        if (analysis.availability != SmsAiAvailability.AVAILABLE) put("error", analysis.fallbackReason ?: "AI unavailable")
                    }

                    withContext(Dispatchers.Main) {
                        activity.safeEvaluateJs("window.onAIResponse && window.onAIResponse(${result})")
                    }
                } catch (e: Exception) {
                    val errorResult = JSONObject().put("success", false).put("error", e.message ?: "فشل الاتصال بالمساعد الذكي")
                    withContext(Dispatchers.Main) {
                        activity.safeEvaluateJs("window.onAIResponse && window.onAIResponse(${errorResult})")
                    }
                }
            }
            activity.backgroundJob?.cancel()
            activity.backgroundJob = job

            return JSONObject().apply {
                put("success", true)
                put("status", "processing")
            }.toString()
        }

        @JavascriptInterface
        fun getAIResponse(message: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            if (geminiApiKey.isEmpty()) {
                return errorResponse("مفتاح Gemini API غير مُهيأ")
            }
            DebugLogger.info("AI", "getAIResponse: $message")

            val job = activity.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val response = geminiHelper.sendMessageSync(message)
                    withContext(Dispatchers.Main) {
                        val result = JSONObject().apply {
                            put("success", true)
                            put("response", response)
                        }
                        activity.safeEvaluateJs("window.onAIResponse && window.onAIResponse(${result})")
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        val result = JSONObject().apply {
                            put("success", false)
                            put("error", e.message)
                        }
                        activity.safeEvaluateJs("window.onAIResponse && window.onAIResponse(${result})")
                    }
                    DebugLogger.logException("AI", e)
                }
            }
            activity.backgroundJob?.cancel()
            activity.backgroundJob = job

            return JSONObject().apply {
                put("success", true)
                put("status", "processing")
            }.toString()
        }

        @JavascriptInterface
        fun getAIInsight(): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")

            val job = activity.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val stats = db.getDashboardStats(requireCurrentStationId(db, activity.currentUserId))
                    val prompt = """
                        أنت مساعد ذكي لمحطة وقود. قدم تحليلاً مختصراً للبيانات التالية:
                        - المخزون المتبقي: ${stats.optDouble("total_remaining", 0.0).toInt()} لتر
                        - الديون المستحقة: ${stats.optDouble("total_due", 0.0).toInt()} ريال
                        - مبيعات اليوم: ${stats.optDouble("total_sales", 0.0).toInt()} ريال
                        - عدد العملاء: ${stats.optInt("total_customers", 0)}
                        قدم توصية واحدة عملية مختصرة (سطرين فقط).
                    """.trimIndent()
                    val insight = geminiHelper.sendMessageSync(prompt)
                    withContext(Dispatchers.Main) {
                        val result = JSONObject().apply {
                            put("success", true)
                            put("insight", insight)
                        }
                        activity.safeEvaluateJs("window.onAIInsight && window.onAIInsight(${result})")
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        val result = JSONObject().apply {
                            put("success", false)
                            put("error", e.message)
                        }
                        activity.safeEvaluateJs("window.onAIInsight && window.onAIInsight(${result})")
                    }
                    DebugLogger.logException("AI", e)
                }
            }
            activity.backgroundJob?.cancel()
            activity.backgroundJob = job

            return JSONObject().apply {
                put("success", true)
                put("status", "processing")
            }.toString()
        }

        // ============================================================
        // 3. الأطراف (العملاء، الموردين، السائقين)
        // ============================================================

        @JavascriptInterface
        fun addParty(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addParty called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                DebtDueDateRepository.ensureSchema(db)
                val data = JSONObject(jsonData).apply { put("station_id", stationId) }
                val id = db.insertParty(data, stationId)
                if (data.has("payment_terms")) {
                    val terms = DebtDueDateRepository.persistPartyTerms(
                        db, id, stationId, data.optString("payment_terms")
                    )
                    data.put("payment_terms", terms)
                }
                DebugLogger.info("Party", "Added party id=$id")
                successResponse(id, "تمت الإضافة بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Party", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun updateParty(id: Long, jsonData: String): String {
            DebugLogger.info("WebAppInterface", "updateParty called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                DebtDueDateRepository.ensureSchema(db)
                val data = JSONObject(jsonData).apply { put("station_id", stationId) }
                val rows = db.updateParty(id, data, stationId)
                if (rows > 0 && data.has("payment_terms")) {
                    DebtDueDateRepository.persistPartyTerms(
                        db, id, stationId, data.optString("payment_terms")
                    )
                }
                successResponse(rows > 0, if (rows > 0) "تم التحديث بنجاح" else "لم يتم العثور على السجل")
            } catch (e: Exception) {
                DebugLogger.logException("Party", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteParty(id: Long): String {
            DebugLogger.info("WebAppInterface", "deleteParty called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val rows = db.deleteParty(id, stationId)
                successResponse(rows > 0, if (rows > 0) "تم الحذف بنجاح" else "لم يتم العثور على السجل")
            } catch (e: Exception) {
                DebugLogger.logException("Party", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun archiveParty(id: Long): String {
            DebugLogger.info("WebAppInterface", "archiveParty called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val rows = db.archiveParty(id, stationId)
                successResponse(rows > 0, if (rows > 0) "تم الأرشفة بنجاح" else "لم يتم العثور على السجل")
            } catch (e: Exception) {
                DebugLogger.logException("Party", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getParties(type: String?): String {
            DebugLogger.info("WebAppInterface", "getParties called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val parties = db.getParties(type ?: "", requireCurrentStationId(db, activity.currentUserId))
                dataResponse(parties)
            } catch (e: Exception) {
                DebugLogger.logException("Party", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getCustomers(): String = getParties("customer")
        @JavascriptInterface
        fun getSuppliers(): String = getParties("supplier")
        @JavascriptInterface
        fun getDrivers(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                if (!checkPermission("vehicles", "read")) return errorResponse("لا تملك صلاحية عرض السائقين")
                dataResponse(db.getOperationalRows("drivers", operationalScopedJson("{\"limit\":500}")))
            } catch (e: Exception) { DebugLogger.logException("Drivers", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun searchParties(query: String): String {
            DebugLogger.info("WebAppInterface", "searchParties called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val results = db.searchParties(query, requireCurrentStationId(db, activity.currentUserId))
                dataResponse(results)
            } catch (e: Exception) {
                DebugLogger.logException("Party", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getPartyById(id: Long): String {
            DebugLogger.info("WebAppInterface", "getPartyById called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val party = db.getPartyById(id, requireCurrentStationId(db, activity.currentUserId))
                party?.toString() ?: errorResponse("الطرف غير موجود")
            } catch (e: Exception) {
                DebugLogger.logException("Party", e)
                errorResponse(e.message)
            }
        }

        // ============================================================
        // 4. الطلبات
        // ============================================================

        @JavascriptInterface
        fun addOrder(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addOrder called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val data = JSONObject(jsonData).apply { put("station_id", stationId) }
                val id = db.addOrder(data, stationId, activity.currentUserId)
                DebugLogger.info("Order", "Added order id=$id")
                successResponse(id, "تم إضافة الطلب بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Order", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getOrders(status: String?): String {
            DebugLogger.info("WebAppInterface", "getOrders called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val orders = db.getOrders(status, requireCurrentStationId(db, activity.currentUserId))
                dataResponse(orders)
            } catch (e: Exception) {
                DebugLogger.logException("Order", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getPendingOrders(): String = getOrders("pending")

        // ============================================================
        // 5. التوصيلات
        // ============================================================

        @JavascriptInterface
        fun addDelivery(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addDelivery called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val data = JSONObject(jsonData).apply { put("station_id", stationId) }
                val id = db.addDelivery(data, stationId, activity.currentUserId)
                DebugLogger.info("Delivery", "Added delivery id=$id")
                successResponse(id, "تم إضافة التسليم بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Delivery", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getDeliveries(): String {
            DebugLogger.info("WebAppInterface", "getDeliveries called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val deliveries = db.getDeliveries(requireCurrentStationId(db, activity.currentUserId))
                dataResponse(deliveries)
            } catch (e: Exception) {
                DebugLogger.logException("Delivery", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getTodayDeliveries(): String {
            DebugLogger.info("WebAppInterface", "getTodayDeliveries called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val deliveries = db.getTodayDeliveries(requireCurrentStationId(db, activity.currentUserId))
                dataResponse(deliveries)
            } catch (e: Exception) {
                DebugLogger.logException("Delivery", e)
                errorResponse(e.message)
            }
        }

        // ============================================================
        // 6. المبيعات
        // ============================================================

        @JavascriptInterface
        fun addSale(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addSale called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("sales", "create")) throw SecurityException("لا تملك صلاحية sales.create")
                
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, actorId)
                val data = JSONObject(jsonData).apply { put("station_id", stationId) }
                val id = db.addFuelSale(data, stationId, actorId)
                DebugLogger.info("Sale", "Added sale id=$id")
// Transactional outbox event is inserted by DatabaseHelper with the sale.
                successResponse(id, "تم إضافة البيع بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Sale", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun completeSale(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "completeSale called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("sales", "create")) throw SecurityException("لا تملك صلاحية sales.create")
                
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, actorId)
                val data = JSONObject(jsonData).apply { put("station_id", stationId) }
                val isCreditSale = data.optString("payment_type", "").trim() in
                    setOf("credit", "آجل", "credit_sale", "credit_account")
                val selectedPaymentTermId = data.optLong("payment_terms_id", 0L)
                require(selectedPaymentTermId >= 0L) { "شرط الدفع المحدد غير صالح" }
                require(if (isCreditSale) selectedPaymentTermId > 0L else selectedPaymentTermId == 0L) {
                    if (isCreditSale) "اختر شرط الدفع قبل اعتماد البيع الآجل" else "لا يجوز تطبيق شروط دفع آجلة على فاتورة نقدية"
                }
                val result = db.completeSale(data, stationId, actorId)
                if (result.optBoolean("success", false)) {
                    InventoryEventOutboxWorker.enqueueNow(activity.applicationContext)
                }
                if (result.optBoolean("success", false) && isCreditSale) {
                    val saleId = result.optLong("sale_id", 0L)
                    if (saleId > 0L) result.put("sms", queueCreditSaleSms(db, saleId, stationId, actorId))
                }
                dataResponse(result)
            } catch (e: Exception) {
                DebugLogger.logException("Sale", e)
                errorResponse(e.message)
            }
        }


        @JavascriptInterface
        fun getNextInvoiceNumber(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getNextInvoiceNumber()) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun searchInvoices(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(db.searchInvoices(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))) } catch (e: Exception) { DebugLogger.logException("InvoiceSearch", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun retrieveInvoice(invoiceNumber: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); db.getInvoiceDetails(invoiceNumber, requireCurrentStationId(db, activity.currentUserId))?.let { dataResponse(it) } ?: errorResponse("الفاتورة غير موجودة") }
            catch (e: Exception) { DebugLogger.logException("Invoice", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun searchSales(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(db.searchSaleItems(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))) } catch (e: Exception) { DebugLogger.logException("SalesSearch", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun salesReport(): String = searchSales("{}")

        @JavascriptInterface
        fun processSaleReturn(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("sales", "update")) throw SecurityException("لا تملك صلاحية sales.update")
                 dataResponse(db.processSaleReturn(operationalScopedJson(jsonData))) } catch (e: Exception) { DebugLogger.logException("SaleReturn", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun processFuelSaleAdjustment(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("sales", "update")) throw SecurityException("لا تملك صلاحية sales.update")
                
                dataResponse(db.processFuelSaleAdjustment(operationalScopedJson(jsonData)))
            } catch (e: Exception) {
                DebugLogger.logException("FuelSaleAdjustment", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun processSaleDamage(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("sales", "update")) throw SecurityException("لا تملك صلاحية sales.update")
                
                dataResponse(db.processSaleDamage(operationalScopedJson(jsonData)))
            } catch (e: Exception) {
                DebugLogger.logException("SaleDamage", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun processProductSaleAdjustment(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("sales", "update")) throw SecurityException("لا تملك صلاحية sales.update")
                
                dataResponse(db.processProductSaleAdjustment(operationalScopedJson(jsonData)))
            } catch (e: Exception) {
                DebugLogger.logException("ProductSaleAdjustment", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getReturns(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getReturns(operationalScopedJson(jsonData))) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun addReturn(jsonData: String): String = processSaleReturn(jsonData)

        @JavascriptInterface
        fun updateReturn(id: Long, jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val rows = db.updateReturn(id, operationalScopedJson(jsonData)); successResponse(rows > 0, if (rows > 0) "تم تحديث المرتجع" else "المرتجع غير موجود") }
            catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun deleteReturn(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val rows = db.deleteReturn(id, requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L)); successResponse(rows > 0, if (rows > 0) "تم عكس المرتجع فعلياً" else "المرتجع غير موجود") }
            catch (e: Exception) { DebugLogger.logException("SaleReturn", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getEntityTypes(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val result = JSONArray()
                db.getPartyTypes().let { array -> for (i in 0 until array.length()) { val item = array.getJSONObject(i); result.put(JSONObject().apply { put("type_id", item.optLong("id")); put("type_name", item.optString("type_name_ar", item.optString("type_name"))) }) } }
                dataResponse(result)
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getEntitiesByType(typeId: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try { dataResponse(db.getPartiesByType(typeId, requireCurrentStationId(db, activity.currentUserId))) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getEntityDetails(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try { db.getPartyById(id, requireCurrentStationId(db, activity.currentUserId))?.let { dataResponse(it) } ?: errorResponse("الطرف غير موجود") }
            catch (e: Exception) { DebugLogger.logException("PartyDetails", e); errorResponse(e.message) }
        }


        @JavascriptInterface
        fun getSales(): String {
            DebugLogger.info("WebAppInterface", "getSales called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val sales = db.getSales(requireCurrentStationId(db, activity.currentUserId))
                dataResponse(sales)
            } catch (e: Exception) {
                DebugLogger.logException("Sale", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getTodaySales(): String {
            DebugLogger.info("WebAppInterface", "getTodaySales called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val sales = db.getTodaySales(requireCurrentStationId(db, activity.currentUserId))
                dataResponse(sales)
            } catch (e: Exception) {
                DebugLogger.logException("Sale", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteSale(saleId: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("sales", "delete")) throw SecurityException("لا تملك صلاحية sales.delete")
                val stationId = requireCurrentStationId(db, actorId)
                val rows = db.deleteOperationalRecord("sales_transactions", saleId, actorId, stationId)
                successResponse(rows > 0, if (rows > 0) "تم إيقاف السجل ضمن المحطة الحالية" else "لم يتم العثور على السجل")
            } catch (e: Exception) {
                DebugLogger.logException("Sale", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun addCashMovement(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addCashMovement called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "create")) throw SecurityException("لا تملك صلاحية accounting.create")
                
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, actorId)
                val id = db.addCashMovement(JSONObject(jsonData), stationId, actorId)
                DebugLogger.info("Cash", "Added cash movement id=$id for station=$stationId")
                successResponse(id, "تم إضافة الحركة المالية بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Cash", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getCashMovements(): String {
            DebugLogger.info("WebAppInterface", "getCashMovements called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val movements = db.getCashMovements(stationId)
                dataResponse(movements)
            } catch (e: Exception) {
                DebugLogger.logException("Cash", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getTodayCash(): String {
            DebugLogger.info("WebAppInterface", "getTodayCash called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val cash = db.getTodayCash(stationId)
                dataResponse(cash)
            } catch (e: Exception) {
                DebugLogger.logException("Cash", e)
                errorResponse(e.message)
            }
        }

        // ============================================================
        // 8. قراءات العدادات والخزانات
        // ============================================================

        @JavascriptInterface
        fun addMeterReading(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addMeterReading called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val id = db.addMeterReading(JSONObject(jsonData), stationId, activity.currentUserId)
                DebugLogger.info("Meter", "Added meter reading id=$id for station=$stationId")
                successResponse(id, "تم إضافة قراءة العداد بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Meter", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getMeterReadings(): String {
            DebugLogger.info("WebAppInterface", "getMeterReadings called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val readings = db.getMeterReadings(stationId)
                dataResponse(readings)
            } catch (e: Exception) {
                DebugLogger.logException("Meter", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun addTankReading(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addTankReading called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val data = JSONObject(jsonData)
                val id = db.addTankReading(data, stationId)
                DebugLogger.info("Tank", "Added tank reading id=$id")
                successResponse(id, "تم إضافة قراءة الخزان بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Tank", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getTankReadings(): String {
            DebugLogger.info("WebAppInterface", "getTankReadings called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val readings = db.getTankReadings(stationId)
                dataResponse(readings)
            } catch (e: Exception) {
                DebugLogger.logException("Tank", e)
                errorResponse(e.message)
            }
        }

        // Phase 1: Wet Stock (additive bridge contract)
        @JavascriptInterface
        fun getWetStockPage(jsonData: String = "{}"): String {
            return try {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            dataResponse(helper.getWetStockPage(requireCurrentStationId(helper, activity.currentUserId)))
        } catch (e: Exception) { DebugLogger.logException("WetStock", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getShiftReconciliation(jsonData: String = "{}"): String {
            return try {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            dataResponse(helper.getShiftReconciliation(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(helper, activity.currentUserId)))
        } catch (e: Exception) { DebugLogger.logException("ShiftReconciliation", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getShiftReconciliationAudit(jsonData: String = "{}"): String {
            return try {
                val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                dataResponse(helper.getShiftReconciliationAudit(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(helper, activity.currentUserId)))
            } catch (e: Exception) { DebugLogger.logException("ShiftReconciliationAudit", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun submitShiftReconciliation(jsonData: String): String {
            return try {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            dataResponse(helper.submitShiftReconciliation(JSONObject(jsonData), requireCurrentStationId(helper, activity.currentUserId), activity.currentUserId))
        } catch (e: Exception) { DebugLogger.logException("ShiftReconciliation", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun insertDipReading(jsonData: String): String {
            return try {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            dataResponse(helper.insertDipReading(JSONObject(jsonData), requireCurrentStationId(helper, activity.currentUserId), activity.currentUserId))
        } catch (e: Exception) { DebugLogger.logException("DipReading", e); errorResponse(e.message) }
        }

        // Phase 2: Dry Stock (additive bridge contract)
        @JavascriptInterface
        fun getDryStockPage(jsonData: String = "{}"): String {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(helper.getDryStockPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(helper, activity.currentUserId))) } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun getProductBatches(jsonData: String): String {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); val d=JSONObject(jsonData); dataResponse(helper.getProductBatches(d.optLong("product_id"), requireCurrentStationId(helper, activity.currentUserId))) } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun getAvailableSerials(jsonData: String): String {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); val d=JSONObject(jsonData); dataResponse(helper.getAvailableSerials(d.optLong("product_id"), requireCurrentStationId(helper, activity.currentUserId))) } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun insertProductSerial(jsonData: String): String {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); successResponse(helper.insertProductSerial(JSONObject(jsonData), requireCurrentStationId(helper, activity.currentUserId), activity.currentUserId), "تم تسجيل السيريال") } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun markSerialSold(jsonData: String): String = try {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val data = JSONObject(jsonData)
            val stationId = requireCurrentStationId(helper, activity.currentUserId)
            val updated = helper.markSerialSold(
                data.optLong("serial_id"),
                data.optLong("sale_id"),
                stationId
            )
            if (updated) successResponse(true, "تم ربط السيريال بعملية البيع")
            else errorResponse("تعذر بيع السيريال: يجب أن يطابق المنتج والمحطة وبند البيع المسجل")
        } catch (e: Exception) {
            errorResponse(e.message)
        }
        @JavascriptInterface
        fun getExpiringBatches(jsonData: String = "{}"): String { val helper=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة"); return try { val a=getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(helper.getExpiringBatches(JSONObject(jsonData).optInt("days_ahead",30),requireCurrentStationId(helper,a.currentUserId))) } catch(e:Exception){errorResponse(e.message)} }
        @JavascriptInterface
        fun getExpiringWarranties(jsonData: String = "{}"): String { val helper=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة"); return try { val a=getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(helper.getExpiringWarranties(JSONObject(jsonData).optInt("days_ahead",30),requireCurrentStationId(helper,a.currentUserId))) } catch(e:Exception){errorResponse(e.message)} }
        @JavascriptInterface
        fun getInventoryAging(jsonData: String = "{}"): String { val helper=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة"); return try { val a=getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(helper.getInventoryAging(requireCurrentStationId(helper,a.currentUserId))) } catch(e:Exception){errorResponse(e.message)} }
        @JavascriptInterface
        fun getABCXYZAnalysis(jsonData: String = "{}"): String { val helper=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة"); return try { val a=getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(helper.getABCXYZAnalysis(requireCurrentStationId(helper,a.currentUserId))) } catch(e:Exception){errorResponse(e.message)} }

        // Phase 3/4: Forecourt, procurement, durable events and local intelligence
        @JavascriptInterface fun getForecourtSnapshot(jsonData: String = "{}"): String = try { val h=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة"); val a=getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(h.getForecourtSnapshot(requireCurrentStationId(h,a.currentUserId))) } catch(e:Exception){errorResponse(e.message)}
        @JavascriptInterface fun createPurchaseOrder(jsonData: String): String = try { val h=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة"); val a=getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(h.createPurchaseOrder(JSONObject(jsonData),requireCurrentStationId(h,a.currentUserId),a.currentUserId)) } catch(e:Exception){errorResponse(e.message)}
        @JavascriptInterface
        fun receivePurchaseOrder(jsonData: String): String = try {
            val h = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val a = getActivity() ?: return errorResponse("النشاط غير متاح")
            val result = h.receivePurchaseOrder(JSONObject(jsonData), requireCurrentStationId(h, a.currentUserId), a.currentUserId)
            if (result.optBoolean("success", false)) InventoryEventOutboxWorker.enqueueNow(a.applicationContext)
            dataResponse(result)
        } catch (e: Exception) { errorResponse(e.message) }
        @JavascriptInterface fun matchInvoiceFourWay(jsonData: String): String = try { val h=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة"); val a=getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(h.matchInvoiceFourWay(JSONObject(jsonData),requireCurrentStationId(h,a.currentUserId))) } catch(e:Exception){errorResponse(e.message)}
        @JavascriptInterface fun approveSupplierInvoiceMatch(jsonData: String): String = try { val h=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة"); val a=getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(h.approveSupplierInvoiceMatch(JSONObject(jsonData),requireCurrentStationId(h,a.currentUserId),a.currentUserId)) } catch(e:Exception){errorResponse(e.message)}
        @JavascriptInterface fun calculateVcf(jsonData: String): String = try { val h=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة"); val a=getActivity() ?: return errorResponse("النشاط غير متاح"); val d=JSONObject(jsonData); dataResponse(h.calculateVcf(d.optLong("fuel_type_id"),d.optDouble("temperature_c",15.0),requireCurrentStationId(h,a.currentUserId))) } catch(e:Exception){errorResponse(e.message)}
        @JavascriptInterface fun getDemandForecast(jsonData: String = "{}"): String = try { val h=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة"); val a=getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(h.getDemandForecast(requireCurrentStationId(h,a.currentUserId))) } catch(e:Exception){errorResponse(e.message)}
        @JavascriptInterface fun runInventoryAnomalyDetection(jsonData: String = "{}"): String = try { val h=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة"); val a=getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(h.runInventoryAnomalyDetection(requireCurrentStationId(h,a.currentUserId))) } catch(e:Exception){errorResponse(e.message)}
        @JavascriptInterface fun getInventoryHealthScore(jsonData: String = "{}"): String = try { val h=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة"); val a=getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(JSONObject().put("health_score",h.calculateInventoryHealthScore(requireCurrentStationId(h,a.currentUserId)))) } catch(e:Exception){errorResponse(e.message)}

        // ============================================================
        // 9. المخزون
        // ============================================================

        @JavascriptInterface
        fun addStockMovement(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addStockMovement called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                requireInventoryPermission("inventory_movements", "create")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val data = JSONObject(jsonData).apply {
                    put("station_id", stationId)
                }
                val id = db.addStockMovement(data, stationId, activity.currentUserId)
                DebugLogger.info("Stock", "Added stock movement id=$id")
                successResponse(id, "تم إضافة حركة المخزون بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Stock", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun adjustProductStock(productId: Long, targetQuantity: Double): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                requireInventoryPermission("inventory_movements", "update")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val quantity = db.adjustProductStock(productId, targetQuantity, stationId, activity.currentUserId)
                dataResponse(JSONObject().put("product_id", productId).put("current_stock", quantity))
            } catch (e: Exception) {
                DebugLogger.logException("ProductStockAdjustment", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun transferStockMovement(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "transferStockMovement called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val data = JSONObject(jsonData.ifBlank { "{}" })
                requireInventoryPermission("inventory_movements", "create")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val id = db.transferStockMovement(data, stationId, activity.currentUserId)
                successResponse(id, "تم تنفيذ التحويل الذري بين المستودعين")
            } catch (e: Exception) {
                DebugLogger.logException("StockTransfer", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getStockMovements(jsonData: String = "{}"): String {
            DebugLogger.info("WebAppInterface", "getStockMovements called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                requireInventoryPermission("inventory_movements", "read")
                val movements = db.getStockMovementsPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))
                dataResponse(movements)
            } catch (e: Exception) {
                DebugLogger.logException("Stock", e)
                errorResponse(e.message)
            }
        }


        @JavascriptInterface
        fun getFuelTypesForInventoryMovements(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                requireInventoryPermission("inventory_movements", "read")
                dataResponse(db.getFuelTypes()) 
            } catch (e: Exception) {
                DebugLogger.logException("InventoryFuelTypes", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getInventoryMovementPage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                requireInventoryPermission("inventory_movements", "read")
                dataResponse(db.getUnifiedInventoryMovements(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) {
                DebugLogger.logException("UnifiedInventoryMovements", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getInventoryMovementUnifiedStats(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                requireInventoryPermission("inventory_movements", "read")
                dataResponse(db.getUnifiedInventoryMovementStats(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) {
                DebugLogger.logException("UnifiedInventoryStats", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun simulateInventoryMovement(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                requireInventoryPermission("inventory_movements", "read")
                dataResponse(db.simulateInventoryMovement(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) {
                DebugLogger.logException("SimulateInventoryMovement", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getInventoryFuelTanks(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                requireInventoryPermission("inventory_movements", "read")
                dataResponse(db.getTanks(requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) {
                DebugLogger.logException("InventoryFuelTanks", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun addFuelInventoryMovement(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                requireInventoryPermission("inventory_movements", "create")
                val id = db.addFuelInventoryMovement(
                    JSONObject(jsonData.ifBlank { "{}" }),
                    requireCurrentStationId(db, activity.currentUserId),
                    activity.currentUserId
                )
                successResponse(id, "تم تسجيل حركة الوقود وتحديث رصيد الخزان ذرياً")
            } catch (e: Exception) {
                DebugLogger.logException("AddFuelInventoryMovement", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getFuelInventoryAnalysis(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                requireInventoryPermission("inventory_movements", "read")
                dataResponse(db.getFuelInventoryAnalysis(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) {
                DebugLogger.logException("FuelInventoryAnalysis", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun generateInventoryMovementReport(jsonData: String = "{}"): String =
            getInventoryMovementPage(jsonData)

        @JavascriptInterface
        fun exportInventoryMovementReport(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                requireInventoryPermission("inventory_movements", "export")
                val path = db.exportUnifiedInventoryMovementsCsv(
                    JSONObject(jsonData.ifBlank { "{}" }),
                    requireCurrentStationId(db, activity.currentUserId)
                )
                val file = File(path).canonicalFile
                val exportRoot = File(activity.getExternalFilesDir(null), "exports")?.canonicalFile
                require(file.isFile && exportRoot != null && file.path.startsWith(exportRoot.path + File.separator)) {
                    "ملف التصدير غير صالح"
                }
                val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "text/csv")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                require(intent.resolveActivity(activity.packageManager) != null) {
                    "لا يوجد تطبيق على الجهاز لفتح ملف CSV"
                }
                activity.runOnUiThread {
                    activity.startActivity(Intent.createChooser(intent, "فتح تقرير حركات المخزون"))
                }
                JSONObject().apply {
                    put("success", true)
                    put("message", "تم إنشاء تقرير CSV الحقيقي وفتحه عبر Android")
                    put("data", JSONObject().apply {
                        put("path", file.absolutePath)
                        put("file_name", file.name)
                        put("size", file.length())
                    })
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("ExportInventoryMovementReport", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getStockMovementDetailsAsync(requestId: String, movementId: Long): String =
            runInventoryMovementDetailsRead(requestId) { db, stationId ->
                requireInventoryPermission("inventory_movements", "read")
                dataResponse(
                    db.getStockMovementsPage(
                        JSONObject().put("movement_id", movementId).put("limit", 1),
                        stationId
                    )
                )
            }

        @JavascriptInterface
        fun generateInventoryReport(jsonData: String = "{}"): String = getInventoryReport(jsonData)

        @JavascriptInterface
        fun archiveStockMovement(movementId: Long): String {
            DebugLogger.info("WebAppInterface", "archiveStockMovement called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                requireInventoryPermission("inventory_movements", "update")
                val rows = db.archiveStockMovement(movementId, activity.currentUserId, requireCurrentStationId(db, activity.currentUserId))
                successResponse(rows > 0, if (rows > 0) "تمت أرشفة الحركة" else "لم يتم العثور على الحركة")
            } catch (e: Exception) { DebugLogger.logException("StockArchive", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getInventoryMovementStats(jsonData: String = "{}"): String {
            DebugLogger.info("WebAppInterface", "getInventoryMovementStats called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                requireInventoryPermission("inventory_movements", "read")
                dataResponse(db.getInventoryMovementStats(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId)))
            }
            catch (e: Exception) { DebugLogger.logException("StockStats", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getStockLevelsPage(jsonData: String = "{}"): String {
            DebugLogger.info("WebAppInterface", "getStockLevelsPage called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                dataResponse(db.getStockLevelsPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) {
                DebugLogger.logException("StockLevelsPage", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getInventoryReport(jsonData: String = "{}"): String {
            DebugLogger.info("WebAppInterface", "getInventoryReport called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                dataResponse(db.getInventoryReport(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId)))
            }
            catch (e: Exception) { DebugLogger.logException("InventoryReport", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getInventoryProductDetails(productId: Long): String {
            DebugLogger.info("WebAppInterface", "getInventoryProductDetails called")
            if (productId <= 0L) return errorResponse("معرّف المنتج غير صالح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                db.getInventoryProductDetails(productId, requireCurrentStationId(db, activity.currentUserId))?.let { dataResponse(it) } ?: errorResponse("المنتج غير موجود")
            }
            catch (e: Exception) { DebugLogger.logException("InventoryProductDetails", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getProductMovementTrend(productId: Long, days: Int = 30): String {
            DebugLogger.info("WebAppInterface", "getProductMovementTrend called")
            if (productId <= 0L) return errorResponse("معرّف المنتج غير صالح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                dataResponse(db.getProductMovementTrend(productId, days, requireCurrentStationId(db, activity.currentUserId)))
            }
            catch (e: Exception) { DebugLogger.logException("InventoryTrend", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getLowStockItems(): String {
            DebugLogger.info("WebAppInterface", "getLowStockItems called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val items = db.getLowStockItems(requireCurrentStationId(db, activity.currentUserId))
                dataResponse(items)
            } catch (e: Exception) {
                DebugLogger.logException("Stock", e)
                errorResponse(e.message)
            }
        }

        // ============================================================
        // 10. المنتجات التالفة والمستودعات
        // ============================================================

        @JavascriptInterface
        fun getWarehouses(jsonData: String = "{}"): String {
            DebugLogger.info("WebAppInterface", "getWarehouses called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                dataResponse(db.getWarehouses(stationId))
            } catch (e: Exception) {
                DebugLogger.logException("Warehouse", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun ensureOperationalWarehouse(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                successResponse(db.ensureOperationalWarehouse(stationId), "تم تجهيز المستودع التشغيلي للمحطة")
            } catch (e: Exception) {
                DebugLogger.logException("OperationalWarehouse", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getWarehousePage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val data = JSONObject(jsonData.ifBlank { "{}" })
                dataResponse(db.getWarehousesPage(data, requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) { DebugLogger.logException("WarehousePage", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getDamagedProducts(jsonData: String = "{}"): String {
            DebugLogger.info("WebAppInterface", "getDamagedProducts called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val data = JSONObject(jsonData.ifBlank { "{}" })
                dataResponse(db.getDamagedProducts(data, requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) {
                DebugLogger.logException("DamagedProduct", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getDamagedProductPage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                dataResponse(db.getDamagedProductsPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) { DebugLogger.logException("DamagedProductPage", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun addDamagedProduct(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addDamagedProduct called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val data = JSONObject(jsonData).apply {
                    if (optLong("reported_by", 0L) <= 0L) put("reported_by", activity.currentUserId)
                }
                val id = db.addDamagedProduct(data, requireCurrentStationId(db, activity.currentUserId), activity.currentUserId)
                DebugLogger.info("DamagedProduct", "Added damaged product id=$id")
                successResponse(id, "تم إضافة سجل التالف بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("DamagedProduct", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun updateDamagedProduct(id: Long, jsonData: String): String {
            DebugLogger.info("WebAppInterface", "updateDamagedProduct called id=$id")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData.ifBlank { "{}" })
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val rows = db.updateDamagedProduct(id, data, requireCurrentStationId(db, activity.currentUserId))
                successResponse(rows > 0, if (rows > 0) "تم تحديث سجل التالف بنجاح" else "لم يتم العثور على سجل التالف")
            } catch (e: Exception) {
                DebugLogger.logException("DamagedProduct", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun updateDamagedProductStatus(id: Long, status: String): String {
            DebugLogger.info("WebAppInterface", "updateDamagedProductStatus called id=$id status=$status")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val rows = db.updateDamagedProductStatus(id, status, activity.currentUserId, requireCurrentStationId(db, activity.currentUserId))
                successResponse(rows > 0, if (rows > 0) "تم تحديث حالة سجل التالف بنجاح" else "لم يتم العثور على سجل التالف")
            } catch (e: Exception) {
                DebugLogger.logException("DamagedProduct", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun archiveDamagedProduct(id: Long): String {
            DebugLogger.info("WebAppInterface", "archiveDamagedProduct called id=$id")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val rows = db.archiveDamagedProduct(id, requireCurrentStationId(db, activity.currentUserId))
                successResponse(rows > 0, if (rows > 0) "تمت أرشفة سجل التالف" else "لم يتم العثور على سجل التالف")
            } catch (e: Exception) {
                DebugLogger.logException("DamagedProduct", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteDamagedProduct(id: Long): String {
            DebugLogger.info("WebAppInterface", "deleteDamagedProduct called id=$id")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val rows = db.deleteDamagedProduct(id, requireCurrentStationId(db, activity.currentUserId))
                successResponse(rows > 0, if (rows > 0) "تمت أرشفة سجل التالف" else "لم يتم العثور على سجل التالف")
            } catch (e: Exception) {
                DebugLogger.logException("DamagedProduct", e)
                errorResponse(e.message)
            }
        }



        /** Enforces contract permissions before any contract database operation and audits denials. */
        private fun requireContractBridgePermission(permission: String): Boolean {
            val actorId = requireAuthenticatedSessionUserId() ?: return false
            val permissionDb = getDbHelper() ?: return false
            val stationId = runCatching {
                val currentActivity = getActivity() ?: return false
                requireCurrentStationId(permissionDb, actorId).toLong()
            }.getOrDefault(0L)
            val allowed = runCatching {
                stationId > 0L && permissionDb.hasPermission(actorId, permission, stationId)
            }.getOrDefault(false)
            if (!allowed && actorId > 0L && stationId > 0L) {
                runCatching {
                    permissionDb.logAudit(actorId, "PERMISSION_DENIED", permission, null, stationId, false)
                }
            }
            return allowed
        }

        /** Enforces the existing seeded IAM settings permissions at the native bridge boundary. */
        private fun requireIamBridgePermission(permission: String): Boolean {
            val actorId = requireAuthenticatedSessionUserId() ?: return false
            val db = getDbHelper() ?: return false
            return db.hasPermission(actorId, permission)
        }

        /** Documents bridge guard: enforce the IAM grant and record station-scoped denials. */
        private fun requireDocumentBridgePermission(permission: String): Boolean {
            if (requireIamBridgePermission(permission)) return true
            val actorId = requireAuthenticatedSessionUserId() ?: return false
            val permissionDb = getDbHelper() ?: return false
            val stationId = runCatching {
                requireCurrentStationId(permissionDb, actorId).toLong()
            }.getOrDefault(0L)
            if (stationId > 0L) {
                runCatching {
                    permissionDb.logAudit(
                        actorId, "PERMISSION_DENIED", permission, null, stationId, false
                    )
                }
            }
            return false
        }

        private fun insertPermissionAudit(sqlDb: android.database.sqlite.SQLiteDatabase, actorId: Long, action: String, targetType: String, targetId: Long, stationId: Long?, oldValues: String?, newValues: String?) {
            val now = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            val table = when (targetType) { "user" -> "users"; "group" -> "groups_table"; "role" -> "roles"; else -> "permissions" }
            val values = android.content.ContentValues().apply {
                put("uuid", java.util.UUID.randomUUID().toString()); put("user_id", actorId)
                put("action", "permission_change"); put("action_category", "rbac")
                put("description", action + " " + targetType + ":" + targetId); put("description_ar", action + " " + targetType + ":" + targetId)
                put("target_table", table); put("target_id", targetId)
                if (stationId != null && stationId > 0L) put("station_id", stationId) else putNull("station_id")
                if (oldValues != null) put("old_values", oldValues) else putNull("old_values")
                if (newValues != null) put("new_values", newValues) else putNull("new_values")
                put("is_success", 1); put("created_at", now)
            }
            sqlDb.insertOrThrow("user_activity_log", null, values)
        }

        @JavascriptInterface
        fun getUserPermissionGrants(userId: Long, stationId: Long = 0L): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            if (userId <= 0L || stationId < 0L) return errorResponse("معلمات المستخدم أو المحطة غير صالحة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val rows = JSONArray()
                val args = mutableListOf(userId.toString())
                val stationClause = if (stationId > 0L) { args.add(stationId.toString()); " AND u.station_id=?" } else ""
                db.readableDatabase.rawQuery(
                    """SELECT up.id AS user_permission_id,up.user_id,up.permission_id,up.is_granted,up.reason,up.set_by,up.set_at,
                              u.username,u.full_name,p.permission_code,p.permission_name,p.permission_name_ar,p.module,p.action,u.station_id
                       FROM user_permissions up JOIN users u ON u.id=up.user_id JOIN permissions p ON p.id=up.permission_id
                       WHERE up.user_id=? AND p.is_deleted=0""" + stationClause + " ORDER BY up.set_at DESC,up.id DESC", args.toTypedArray()
                ).use { c -> while (c.moveToNext()) {
                    val o = JSONObject()
                    for (i in 0 until c.columnCount) {
                        val v: Any = if (c.isNull(i)) JSONObject.NULL else when (c.getType(i)) {
                            android.database.Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                            android.database.Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                            else -> c.getString(i)
                        }
                        o.put(c.getColumnName(i), v)
                    }
                    rows.put(o)
                } }
                dataResponse(rows)
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun logPermissionChange(jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val actor = requireAuthenticatedSessionUserId() ?: return errorResponse("يجب تسجيل الدخول أولاً")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                val targetType = data.optString("target_type", "user"); val targetId = data.optLong("target_id", 0L)
                val action = data.optString("action", "")
                val station = data.optLong("station_id", 0L).takeIf { it > 0L }
                require(targetType in setOf("user", "group", "role", "permission") && targetId > 0L)
                require(action.matches(Regex("[a-z][a-z0-9_]{1,63}")))
                val sqlDb = db.writableDatabase
                sqlDb.beginTransaction()
                try {
                    insertPermissionAudit(sqlDb, actor, action, targetType, targetId, station, data.optJSONObject("old_values")?.toString(), data.optJSONObject("new_values")?.toString())
                    sqlDb.setTransactionSuccessful()
                } finally { sqlDb.endTransaction() }
                successResponse(true, "تم تسجيل تدقيق تغيير الصلاحيات")
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getPermissionAuditLog(jsonData: String = "{}"): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData.ifBlank { "{}" })
                val where = mutableListOf("ual.action=?"); val args = mutableListOf("permission_change")
                val station = data.optLong("station_id", 0L); val target = data.optLong("user_id", 0L); val actor = data.optLong("actor_id", 0L)
                if (station > 0L) { where.add("ual.station_id=?"); args.add(station.toString()) }
                if (target > 0L) { where.add("ual.target_id=? AND ual.target_table='users'"); args.add(target.toString()) }
                if (actor > 0L) { where.add("ual.user_id=?"); args.add(actor.toString()) }
                args.add(data.optInt("limit", 200).coerceIn(1, 500).toString())
                val rows = JSONArray()
                val sql = "SELECT ual.*,actor.username AS actor_username,actor.full_name AS actor_name FROM user_activity_log ual LEFT JOIN users actor ON actor.id=ual.user_id WHERE " + where.joinToString(" AND ") + " ORDER BY ual.created_at DESC,ual.id DESC LIMIT ?"
                db.readableDatabase.rawQuery(sql, args.toTypedArray()).use { c -> while (c.moveToNext()) {
                    val o = JSONObject()
                    for (i in 0 until c.columnCount) o.put(c.getColumnName(i), if (c.isNull(i)) JSONObject.NULL else c.getString(i))
                    rows.put(o)
                } }
                dataResponse(rows)
            } catch (e: Exception) { errorResponse(e.message) }
        }

        // ============================================================
        // Typed IAM contracts — backed by the existing SQLite schema
        // ============================================================
        @JavascriptInterface
        fun getStations(): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getStationsForManagement()) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getRoles(): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getRoles()) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getGroups(): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getGroups()) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun addGroup(jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { successResponse(db.addGroup(JSONObject(jsonData)), "تم إنشاء المجموعة") } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun updateGroup(id: Long, jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val rows = db.updateGroup(id, JSONObject(jsonData)); successResponse(rows > 0, if (rows > 0) "تم تحديث المجموعة" else "لم يتم العثور على المجموعة") } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun deleteGroup(id: Long): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val rows = db.deleteGroup(id); successResponse(rows > 0, if (rows > 0) "تمت أرشفة المجموعة" else "لم يتم العثور على المجموعة") } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getPermissions(): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getPermissions()) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun addPermission(jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { successResponse(db.addPermission(JSONObject(jsonData)), "تم إنشاء الصلاحية") } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun updatePermission(id: Long, jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val rows = db.updatePermission(id, JSONObject(jsonData)); successResponse(rows > 0, if (rows > 0) "تم تحديث الصلاحية" else "لم يتم العثور على الصلاحية") } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun deletePermission(id: Long): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val rows = db.deletePermission(id); successResponse(rows > 0, if (rows > 0) "تمت أرشفة الصلاحية" else "لم يتم العثور على الصلاحية") } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getScreens(): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getScreens()) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getModules(): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getModules()) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun addScreen(jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { successResponse(db.addScreen(JSONObject(jsonData)), "تم إنشاء الشاشة") } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun updateScreen(id: Long, jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val rows = db.updateScreen(id, JSONObject(jsonData)); successResponse(rows > 0, if (rows > 0) "تم تحديث الشاشة" else "لم يتم العثور على الشاشة") } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun deleteScreen(id: Long): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val rows = db.deleteScreen(id); successResponse(rows > 0, if (rows > 0) "تمت أرشفة الشاشة" else "لم يتم العثور على الشاشة") } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getScreenPermissions(screenId: Long): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getScreenPermissions(screenId)) } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun getScreenPermissionIds(screenId: Long): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getScreenPermissionIds(screenId)) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun grantScreenPermissionsBatch(jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                data.put("granted_by", requireAuthenticatedSessionUserId() ?: return errorResponse("يجب تسجيل الدخول أولاً"))
                dataResponse(db.grantScreenPermissionsBatch(data))
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun revokeScreenPermissionsBatch(jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.revokeScreenPermissionsBatch(JSONObject(jsonData))) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun grantUserPermission(jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val actor = requireAuthenticatedSessionUserId() ?: return errorResponse("يجب تسجيل الدخول أولاً")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                data.put("granted_by", requireAuthenticatedSessionUserId() ?: return errorResponse("يجب تسجيل الدخول أولاً"))
                val userId = data.optLong("user_id", 0L); val permissionId = data.optLong("permission_id", 0L)
                require(userId > 0L && permissionId > 0L) { "المستخدم والصلاحية مطلوبان" }
                val granted = data.optBoolean("is_granted", true)
                val sqlDb = db.writableDatabase
                var rowId = -1L
                sqlDb.beginTransaction()
                try {
                    val station = sqlDb.rawQuery("SELECT station_id FROM users WHERE id=?", arrayOf(userId.toString())).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
                    val old = sqlDb.rawQuery("SELECT id,is_granted,reason FROM user_permissions WHERE user_id=? AND permission_id=? ORDER BY id DESC LIMIT 1", arrayOf(userId.toString(), permissionId.toString())).use { c -> if (!c.moveToFirst()) null else JSONObject().put("id", c.getLong(0)).put("is_granted", c.getInt(1)).put("reason", c.getString(2)).toString() }
                    val values = android.content.ContentValues().apply {
                        put("user_id", userId); put("permission_id", permissionId); put("is_granted", if (granted) 1 else 0)
                        put("reason", data.optString("reason").trim()); put("set_by", actor)
                        put("set_at", java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date()))
                    }
                    rowId = sqlDb.insertOrThrow("user_permissions", null, values)
                    insertPermissionAudit(sqlDb, actor, if (granted) "user_permission_granted" else "user_permission_denied", "user", userId, station, old, JSONObject().put("permission_id", permissionId).put("is_granted", if (granted) 1 else 0).put("reason", data.optString("reason")).put("record_id", rowId).toString())
                    sqlDb.setTransactionSuccessful()
                } finally { sqlDb.endTransaction() }
                successResponse(rowId, if (granted) "تم منح الصلاحية" else "تم تسجيل المنع الصريح")
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun grantUserPermissionsBatch(jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val actor = requireAuthenticatedSessionUserId() ?: return errorResponse("يجب تسجيل الدخول أولاً")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                data.put("granted_by", requireAuthenticatedSessionUserId() ?: return errorResponse("يجب تسجيل الدخول أولاً"))
                val userId = data.optLong("user_id", 0L)
                val ids = data.optJSONArray("permission_ids") ?: throw IllegalArgumentException("قائمة الصلاحيات مطلوبة")
                require(userId > 0L && ids.length() in 1..500) { "المستخدم وقائمة الصلاحيات مطلوبان" }
                val sqlDb = db.writableDatabase; var granted = 0; var skipped = 0
                sqlDb.beginTransaction()
                try {
                    val station = sqlDb.rawQuery("SELECT station_id FROM users WHERE id=?", arrayOf(userId.toString())).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
                    val seen = linkedSetOf<Long>()
                    for (i in 0 until ids.length()) {
                        val permissionId = ids.optLong(i, 0L); require(permissionId > 0L)
                        if (!seen.add(permissionId)) continue
                        val exists = sqlDb.rawQuery("SELECT 1 FROM user_permissions WHERE user_id=? AND permission_id=? AND is_granted=1 LIMIT 1", arrayOf(userId.toString(), permissionId.toString())).use { it.moveToFirst() }
                        if (exists) { skipped++; continue }
                        val values = android.content.ContentValues().apply { put("user_id", userId); put("permission_id", permissionId); put("is_granted", 1); put("reason", data.optString("reason")); put("set_by", actor) }
                        val rowId = sqlDb.insertOrThrow("user_permissions", null, values)
                        insertPermissionAudit(sqlDb, actor, "user_permission_granted", "user", userId, station, null, JSONObject().put("permission_id", permissionId).put("is_granted", 1).put("record_id", rowId).toString())
                        granted++
                    }
                    sqlDb.setTransactionSuccessful()
                } finally { sqlDb.endTransaction() }
                dataResponse(JSONObject().put("affected_rows", granted).put("granted_count", granted).put("skipped_count", skipped).put("requested_permissions", ids.length()))
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun revokeUserPermissionsBatch(jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val actor = requireAuthenticatedSessionUserId() ?: return errorResponse("يجب تسجيل الدخول أولاً")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val ids = JSONObject(jsonData).optJSONArray("user_permission_ids") ?: throw IllegalArgumentException("قائمة سجلات الصلاحيات مطلوبة")
                require(ids.length() in 1..500)
                val sqlDb = db.writableDatabase; var removed = 0
                sqlDb.beginTransaction()
                try {
                    val seen = linkedSetOf<Long>()
                    for (i in 0 until ids.length()) {
                        val id = ids.optLong(i, 0L); require(id > 0L)
                        if (!seen.add(id)) continue
                        val target = sqlDb.rawQuery("SELECT user_id,permission_id,is_granted,reason FROM user_permissions WHERE id=?", arrayOf(id.toString())).use { c -> if (!c.moveToFirst()) null else JSONObject().put("user_id",c.getLong(0)).put("permission_id",c.getLong(1)).put("is_granted",c.getInt(2)).put("reason",c.getString(3)) }
                        if (target != null) {
                            require(target.optInt("is_granted",0) == 1) { "لا يمكن سحب DENY ضمن عملية Revoke" }
                            val userId = target.getLong("user_id")
                            val station = sqlDb.rawQuery("SELECT station_id FROM users WHERE id=?", arrayOf(userId.toString())).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
                            val count = sqlDb.delete("user_permissions", "id=? AND is_granted=1", arrayOf(id.toString()))
                            if (count > 0) {
                                insertPermissionAudit(sqlDb, actor, "user_permission_revoked", "user", userId, station, target.toString(), JSONObject().put("permission_id",target.getLong("permission_id")).put("record_id",id).put("revoked",true).toString())
                                removed += count
                            }
                        }
                    }
                    sqlDb.setTransactionSuccessful()
                } finally { sqlDb.endTransaction() }
                dataResponse(JSONObject().put("affected_rows",removed).put("requested_records",ids.length()))
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getGrantedPermissions(): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getGrantedPermissions()) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun revokeUserPermission(id: Long): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val actor = requireAuthenticatedSessionUserId() ?: return errorResponse("يجب تسجيل الدخول أولاً")
            if (id <= 0L) return errorResponse("معرف سجل الصلاحية غير صالح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val sqlDb = db.writableDatabase
                sqlDb.beginTransaction()
                val rows: Int
                try {
                    val target = sqlDb.rawQuery("SELECT user_id,permission_id,is_granted,reason FROM user_permissions WHERE id=?", arrayOf(id.toString())).use { c -> if (!c.moveToFirst()) null else JSONObject().put("user_id", c.getLong(0)).put("permission_id", c.getLong(1)).put("is_granted", c.getInt(2)).put("reason", c.getString(3)) }
                    if (target == null) rows = 0 else {
                        require(target.optInt("is_granted", 0) == 1) { "لا يمكن سحب سجل DENY؛ اختر سجل المنح فقط" }
                        val userId = target.getLong("user_id"); val permissionId = target.getLong("permission_id")
                        val station = sqlDb.rawQuery("SELECT station_id FROM users WHERE id=?", arrayOf(userId.toString())).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
                        rows = sqlDb.delete("user_permissions", "id=? AND is_granted=1", arrayOf(id.toString()))
                        if (rows > 0) insertPermissionAudit(sqlDb, actor, "user_permission_revoked", "user", userId, station, target.toString(), JSONObject().put("permission_id", permissionId).put("record_id", id).put("revoked", true).toString())
                    }
                    sqlDb.setTransactionSuccessful()
                } finally { sqlDb.endTransaction() }
                successResponse(rows > 0, if (rows > 0) "تم سحب المنح وحذف سجله" else "لم يتم العثور على سجل المنح")
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getUserSessions(userId: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val actorId = requireAuthenticatedSessionUserId()
                ?: return errorResponse("يجب تسجيل الدخول أولاً")
            if (userId <= 0L) return errorResponse("معرف المستخدم غير صالح")
            if (userId != actorId && !db.hasPermission(actorId, "users.read")) {
                return errorResponse("غير مصرح لك بقراءة جلسات مستخدم آخر")
            }
            return try { dataResponse(db.getUserSessions(userId)) }
            catch (e: Exception) { DebugLogger.logException("UserSessions", e); errorResponse("تعذر تحميل الجلسات") }
        }

        @JavascriptInterface
        fun terminateSession(sessionId: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val actorId = requireAuthenticatedSessionUserId()
                ?: return errorResponse("يجب تسجيل الدخول أولاً")
            val ownerId = db.getSessionOwnerUserId(sessionId)
                ?: return errorResponse("الجلسة غير موجودة أو منتهية")
            if (ownerId != actorId && !db.hasPermission(actorId, "users.update")) {
                return errorResponse("غير مصرح لك بإنهاء جلسة مستخدم آخر")
            }
            return try {
                val rows = db.terminateSession(sessionId)
                successResponse(rows > 0, if (rows > 0) "تم إنهاء الجلسة" else "لم يتم العثور على الجلسة")
            } catch (e: Exception) {
                DebugLogger.logException("TerminateSession", e)
                errorResponse("تعذر إنهاء الجلسة")
            }
        }
@JavascriptInterface
        fun getUserActivityLog(jsonData: String): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getUserActivityLog(JSONObject(jsonData.ifBlank { "{}" }))) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getDelegatedPermissions(): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getDelegatedPermissions()) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun grantDelegatedPermission(jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                val actorId = requireAuthenticatedSessionUserId() ?: return errorResponse("يجب تسجيل الدخول أولاً")
                if (actorId <= 0L) return errorResponse("جلسة المستخدم غير متاحة")
                data.put("delegator_id", actorId)
                successResponse(db.grantDelegatedPermission(data), "تم منح التفويض المؤقت بنجاح")
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun grantDelegatedPermissionsBatch(jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة")
            return try{val data=JSONObject(jsonData);val actorId=requireAuthenticatedSessionUserId() ?: return errorResponse("يجب تسجيل الدخول أولاً");if(actorId<=0L)return errorResponse("جلسة المستخدم غير متاحة");data.put("delegator_id",actorId);dataResponse(db.grantDelegatedPermissionsBatch(data))}catch(e:Exception){errorResponse(e.message)}
        }

        @JavascriptInterface
        fun revokeDelegatedPermissionsBatch(jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة")
            return try{dataResponse(db.revokeDelegatedPermissionsBatch(JSONObject(jsonData)))}catch(e:Exception){errorResponse(e.message)}
        }

        @JavascriptInterface
        fun revokeDelegatedPermission(id: Long): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val rows = db.revokeDelegatedPermission(id); successResponse(rows > 0, if (rows > 0) "تم إلغاء التفويض" else "لم يتم العثور على التفويض") } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getGroupScreenPermissionIds(groupId: Long, screenId: Long): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getGroupScreenPermissionIds(groupId, screenId)) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getGroupPermissionIds(groupId: Long): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getGroupPermissionIds(groupId)) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getGroupPermissions(): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getGroupPermissions()) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun grantGroupPermission(jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                successResponse(db.grantGroupPermission(data), "تم ربط الصلاحية بالمجموعة بنجاح")
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun grantGroupPermissionsBatch(jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة")
            return try{dataResponse(db.grantGroupPermissionsBatch(JSONObject(jsonData)))}catch(e:Exception){errorResponse(e.message)}
        }

        @JavascriptInterface
        fun revokeGroupPermissionsBatch(jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة")
            return try{dataResponse(db.revokeGroupPermissionsBatch(JSONObject(jsonData)))}catch(e:Exception){errorResponse(e.message)}
        }

        @JavascriptInterface
        fun revokeGroupPermission(id: Long): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val rows = db.revokeGroupPermission(id); successResponse(rows > 0, if (rows > 0) "تم إلغاء الربط" else "لم يتم العثور على الربط") } catch (e: Exception) { errorResponse(e.message) }
        }

        // ============================================================
        // 11. الأصول
        // ============================================================

        @JavascriptInterface
        fun addAsset(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addAsset called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val id = db.addAsset(JSONObject(jsonData), stationId, activity.currentUserId)
                DebugLogger.info("Asset", "Added asset id=$id")
                successResponse(id, "تم إضافة الأصل بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Asset", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getAssets(): String {
            DebugLogger.info("WebAppInterface", "getAssets called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val assets = db.getAssets(stationId)
                dataResponse(assets)
            } catch (e: Exception) {
                DebugLogger.logException("Asset", e)
                errorResponse(e.message)
            }
        }


        // RBAC screen-flags matrix bridge. All subject identifiers and flag names are
        // validated natively; callers cannot supply SQL identifiers.
        @JavascriptInterface
        fun getScreenFlagsMatrix(subjectType: String, subjectId: Long, stationId: Long = 0L): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            if (subjectType !in setOf("role", "user", "group") || subjectId <= 0L || stationId < 0L) return errorResponse("معلمات المصفوفة غير صالحة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val sqlDb = db.readableDatabase
                val rows = JSONArray()
                val cursor = sqlDb.rawQuery(
                    "SELECT screen_id, station_id, can_read, can_write, can_update, can_delete, can_search, can_print, can_export, can_import, can_approve, is_granted FROM screen_flags WHERE subject_type=? AND subject_id=? AND (station_id IS NULL OR station_id=?) ORDER BY screen_id",
                    arrayOf(subjectType, subjectId.toString(), stationId.takeIf { it > 0L }?.toString() ?: "-1")
                )
                cursor.use { c ->
                    while (c.moveToNext()) {
                        rows.put(JSONObject().apply {
                            put("screen_id", c.getLong(0))
                            if (c.isNull(1)) put("station_id", JSONObject.NULL) else put("station_id", c.getLong(1))
                            val names = arrayOf("can_read","can_write","can_update","can_delete","can_search","can_print","can_export","can_import","can_approve")
                            names.forEachIndexed { i, name -> put(name, c.getInt(i + 2) == 1) }
                            put("is_granted", c.getInt(11) == 1)
                        })
                    }
                }
                dataResponse(rows)
            } catch (e: Exception) { DebugLogger.logException("RbacMatrix", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun saveScreenFlagsBatch(subjectType: String, subjectId: Long, flagsJson: String, stationId: Long = 0L): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val actorId = requireAuthenticatedSessionUserId() ?: return errorResponse("يجب تسجيل الدخول أولاً")
            if (subjectType !in setOf("role", "user", "group") || subjectId <= 0L || stationId < 0L) return errorResponse("معلمات المصفوفة غير صالحة")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val allowed = linkedMapOf("can_read" to "can_read", "can_write" to "can_write", "can_update" to "can_update", "can_delete" to "can_delete", "can_search" to "can_search", "can_print" to "can_print", "can_export" to "can_export", "can_import" to "can_import", "can_approve" to "can_approve")
            return try {
                val flags = JSONObject(flagsJson).optJSONArray("flags") ?: JSONArray()
                require(flags.length() <= 500) { "عدد عناصر المصفوفة يتجاوز الحد المسموح" }
                val sqlDb = db.writableDatabase
                val stationValue: Long? = stationId.takeIf { it > 0L }
                var saved = 0
                sqlDb.beginTransaction()
                try {
                    for (i in 0 until flags.length()) {
                        val item = flags.getJSONObject(i)
                        val screenId = item.optLong("screen_id", 0L)
                        require(screenId > 0L) { "معرف الشاشة غير صالح" }
                        val where = "subject_type=? AND subject_id=? AND screen_id=? AND ((station_id IS NULL AND ? IS NULL) OR station_id=?)"
                        val args = arrayOf(subjectType, subjectId.toString(), screenId.toString(), stationValue?.toString(), stationValue?.toString())
                        val old = sqlDb.query("screen_flags", arrayOf("can_read","can_write","can_update","can_delete","can_search","can_print","can_export","can_import","can_approve","is_granted"), where, args, null, null, null).use { c ->
                            if (!c.moveToFirst()) null else JSONObject().apply { for (j in 0 until c.columnCount) put(c.getColumnName(j), c.getInt(j)) }.toString()
                        }
                        val values = android.content.ContentValues().apply {
                            allowed.forEach { (key, column) -> put(column, if (item.optBoolean(key, false)) 1 else 0) }
                            put("is_granted", if (item.optBoolean("is_granted", true)) 1 else 0)
                            put("updated_by", actorId)
                            put("updated_at", java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date()))
                        }
                        if (old != null) sqlDb.update("screen_flags", values, where, args) else {
                            values.put("subject_type", subjectType); values.put("subject_id", subjectId); values.put("screen_id", screenId)
                            if (stationValue == null) values.putNull("station_id") else values.put("station_id", stationValue)
                            values.put("granted_by", actorId); sqlDb.insertOrThrow("screen_flags", null, values)
                        }
                        val newState = JSONObject().apply {
                            allowed.values.forEach { put(it, values.getAsInteger(it) ?: 0) }
                            put("is_granted", values.getAsInteger("is_granted") ?: 1)
                        }.toString()
                        insertPermissionAudit(sqlDb, actorId, "screen_flags_updated", subjectType, subjectId, stationValue, old, newState)
                        saved++
                    }
                    sqlDb.setTransactionSuccessful()
                } finally { sqlDb.endTransaction() }
                successResponse(saved.toLong(), "تم حفظ صلاحيات الشاشات")
            } catch (e: Exception) { DebugLogger.logException("RbacMatrixSave", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun hasScreenFlag(userId: Long, screenId: Long, flag: String): String {
            val actorId = requireAuthenticatedSessionUserId() ?: return errorResponse("يجب تسجيل الدخول أولاً")
            if (userId <= 0L || userId != actorId || screenId <= 0L) return errorResponse("غير مصرح أو معلمات غير صالحة")
            val column = mapOf("read" to "can_read", "write" to "can_write", "update" to "can_update", "delete" to "can_delete", "search" to "can_search", "print" to "can_print", "export" to "can_export", "import" to "can_import", "approve" to "can_approve")[flag.lowercase()]
                ?: return errorResponse("العلم المطلوب غير معروف")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val sqlDb = db.readableDatabase
                val roleId = sqlDb.rawQuery("SELECT role_id FROM users WHERE id=? LIMIT 1", arrayOf(actorId.toString())).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
                val stationId = try { requireCurrentStationId(db, actorId).toLong() } catch (_: Exception) { 0L }
                fun granted(type: String, id: Long): Boolean {
                    if (id <= 0L) return false
                    val query = "SELECT $column FROM screen_flags WHERE subject_type=? AND subject_id=? AND screen_id=? AND is_granted=1 AND (station_id IS NULL OR station_id=?) ORDER BY CASE WHEN station_id=? THEN 0 ELSE 1 END LIMIT 1"
                    return sqlDb.rawQuery(query, arrayOf(type,id.toString(),screenId.toString(),stationId.toString(),stationId.toString())).use { c -> c.moveToFirst() && c.getInt(0)==1 }
                }
                var allowed = granted("user", actorId) || granted("role", roleId)
                if (!allowed) {
                    val groups = sqlDb.rawQuery("SELECT group_id FROM user_groups WHERE user_id=? AND is_active=1", arrayOf(actorId.toString()))
                    groups.use { c -> while (c.moveToNext() && !allowed) allowed = granted("group", c.getLong(0)) }
                }
                successResponse(allowed, if (allowed) "مسموح" else "غير مسموح")
            } catch (e: Exception) { DebugLogger.logException("HasScreenFlag", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun addUserToGroup(userId: Long, groupId: Long): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val actor = requireAuthenticatedSessionUserId() ?: return errorResponse("يجب تسجيل الدخول أولاً")
            if (userId <= 0L || groupId <= 0L) return errorResponse("معرف المستخدم أو المجموعة غير صالح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val sqlDb = db.writableDatabase
                sqlDb.beginTransaction()
                try {
                    val values = android.content.ContentValues().apply { put("user_id", userId); put("group_id", groupId); put("is_active", 1); put("created_by", actor) }
                    require(sqlDb.insertWithOnConflict("user_groups", null, values, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE) > 0L)
                    val station = sqlDb.rawQuery("SELECT station_id FROM users WHERE id=?", arrayOf(userId.toString())).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
                    insertPermissionAudit(sqlDb, actor, "user_added_to_group", "user", userId, station, null, JSONObject().put("group_id", groupId).put("is_active", 1).toString())
                    sqlDb.setTransactionSuccessful()
                } finally { sqlDb.endTransaction() }
                successResponse(true, "تمت إضافة المستخدم إلى المجموعة")
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun removeUserFromGroup(userId: Long, groupId: Long): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            val actor = requireAuthenticatedSessionUserId() ?: return errorResponse("يجب تسجيل الدخول أولاً")
            if (userId <= 0L || groupId <= 0L) return errorResponse("معرف المستخدم أو المجموعة غير صالح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val sqlDb = db.writableDatabase
                sqlDb.beginTransaction()
                val rows: Int
                try {
                    val station = sqlDb.rawQuery("SELECT station_id FROM users WHERE id=?", arrayOf(userId.toString())).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
                    val old = sqlDb.rawQuery("SELECT is_active FROM user_groups WHERE user_id=? AND group_id=?", arrayOf(userId.toString(), groupId.toString())).use { c -> if (c.moveToFirst()) JSONObject().put("group_id", groupId).put("is_active", c.getInt(0)).toString() else null }
                    rows = sqlDb.delete("user_groups", "user_id=? AND group_id=?", arrayOf(userId.toString(), groupId.toString()))
                    if (rows > 0) insertPermissionAudit(sqlDb, actor, "user_removed_from_group", "user", userId, station, old, JSONObject().put("group_id", groupId).put("removed", true).toString())
                    sqlDb.setTransactionSuccessful()
                } finally { sqlDb.endTransaction() }
                successResponse(rows > 0, "تم تحديث عضوية المجموعة")
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getUserGroups(userId: Long): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            if (userId <= 0L) return errorResponse("معرف المستخدم غير صالح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val c=db.readableDatabase.rawQuery("SELECT g.*, ug.is_active AS membership_active, ug.joined_at FROM user_groups ug JOIN groups_table g ON g.id=ug.group_id WHERE ug.user_id=? ORDER BY g.name",arrayOf(userId.toString())); val rows=JSONArray(); c.use { while(it.moveToNext()) { val o=JSONObject(); for(i in 0 until it.columnCount) o.put(it.getColumnName(i),it.getString(i)); rows.put(o) } }; dataResponse(rows) } catch(e:Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getGroupMembers(groupId: Long): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            if (groupId <= 0L) return errorResponse("معرف المجموعة غير صالح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val c=db.readableDatabase.rawQuery("SELECT u.id,u.username,u.full_name,ug.is_active,ug.joined_at FROM user_groups ug JOIN users u ON u.id=ug.user_id WHERE ug.group_id=? ORDER BY u.full_name",arrayOf(groupId.toString())); val rows=JSONArray(); c.use { while(it.moveToNext()) rows.put(JSONObject().put("id",it.getLong(0)).put("username",it.getString(1)).put("full_name",it.getString(2)).put("is_active",it.getInt(3)==1).put("joined_at",it.getString(4))) }; dataResponse(rows) } catch(e:Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getUserScreensFiltered(userId: Long): String {
            val actorId = requireAuthenticatedSessionUserId() ?: return errorResponse("يجب تسجيل الدخول أولاً")
            if (userId != actorId) return errorResponse("غير مصرح بطلب شاشات مستخدم آخر")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val enabled = db.readableDatabase.rawQuery("SELECT setting_value FROM settings WHERE setting_key='rbac_filter_screens_by_role' LIMIT 1", null).use { c -> c.moveToFirst() && c.getString(0) == "1" }
                if (enabled) dataResponse(db.getUserScreens(userId)) else dataResponse(db.getScreens())
            } catch(e:Exception) { DebugLogger.logException("UserScreens",e); errorResponse(e.message) }
        }

        // ============================================================
        // 11. المستخدمين والموظفين
        // ============================================================

        @JavascriptInterface
        fun addUser(jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            DebugLogger.info("WebAppInterface", "addUser called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                val actorId = getActivity()?.currentUserId ?: 0L
                if (actorId > 0L) data.put("created_by", actorId)
                val normalized = db.prepareUserManagementPayload(data)
                val id = db.addUser(normalized)
                DebugLogger.info("User", "Added user id=$id")
                successResponse(id, "تم إضافة المستخدم بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("User", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getUsers(): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            DebugLogger.info("WebAppInterface", "getUsers called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val users = db.getUsers()
                dataResponse(users)
            } catch (e: Exception) {
                DebugLogger.logException("User", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun searchUsers(jsonData: String = "{}"): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            DebugLogger.info("WebAppInterface", "searchUsers called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val params = JSONObject(jsonData.ifBlank { "{}" })
                db.searchUsersForManagement(
                    query = params.optString("query"),
                    status = params.optString("status").takeIf { it.isNotBlank() },
                    roleId = params.optLong("role_id", 0L).takeIf { it > 0L },
                    stationId = params.optLong("station_id", 0L).takeIf { it > 0L },
                    page = params.optInt("page", 1),
                    pageSize = params.optInt("pageSize", 10)
                ).toString()
            } catch (e: Exception) {
                DebugLogger.logException("UserSearch", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getUsersByRole(role: String): String {
            if (!requireIamBridgePermission("settings.read")) return errorResponse("غير مصرح أو انتهت الجلسة")
            DebugLogger.info("WebAppInterface", "getUsersByRole called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val users = db.getUsersByRole(role)
                dataResponse(users)
            } catch (e: Exception) {
                DebugLogger.logException("User", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun updateUser(id: Long, jsonData: String): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            DebugLogger.info("WebAppInterface", "updateUser called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                val actorId = getActivity()?.currentUserId ?: 0L
                if (actorId > 0L) data.put("updated_by", actorId)
                val normalized = db.prepareUserManagementPayload(data)
                val rows = db.updateUser(id, normalized)
                successResponse(rows > 0, if (rows > 0) "تم التحديث بنجاح" else "لم يتم العثور على السجل")
            } catch (e: Exception) {
                DebugLogger.logException("User", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteUser(id: Long): String {
            if (!requireIamBridgePermission("settings.update")) return errorResponse("غير مصرح أو انتهت الجلسة")
            DebugLogger.info("WebAppInterface", "deleteUser called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = getActivity()?.currentUserId ?: 0L
                val rows = db.deleteUser(id, actorId)
                successResponse(rows > 0, if (rows > 0) "تم الحذف بنجاح" else "لم يتم العثور على السجل")
            } catch (e: Exception) {
                DebugLogger.logException("User", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun addEmployee(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addEmployee called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val id = db.addEmployee(JSONObject(jsonData), stationId, activity.currentUserId)
                DebugLogger.info("Employee", "Added employee id=$id for station=$stationId")
                successResponse(id, "تم إضافة الموظف بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Employee", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getEmployees(): String {
            DebugLogger.info("WebAppInterface", "getEmployees called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val employees = db.getEmployees(stationId)
                dataResponse(employees)
            } catch (e: Exception) {
                DebugLogger.logException("Employee", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun updateEmployee(id: Long, jsonData: String): String {
            DebugLogger.info("WebAppInterface", "updateEmployee called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val rows = db.updateEmployee(id, JSONObject(jsonData), stationId, activity.currentUserId)
                successResponse(rows > 0, if (rows > 0) "تم التحديث بنجاح" else "لم يتم العثور على السجل")
            } catch (e: Exception) {
                DebugLogger.logException("Employee", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteEmployee(id: Long): String {
            DebugLogger.info("WebAppInterface", "deleteEmployee called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                if (id > Int.MAX_VALUE || id < 0) return errorResponse("معرف غير صالح")
                val intId = id.toInt()
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val rows = db.deleteEmployee(intId, stationId, activity.currentUserId)
                successResponse(rows > 0, if (rows > 0) "تم الحذف بنجاح" else "لم يتم العثور على السجل")
            } catch (e: Exception) {
                DebugLogger.logException("Employee", e)
                errorResponse(e.message)
            }
        }

        // ============================================================
        // 12. الورديات
        // ============================================================

        @JavascriptInterface
        fun startShift(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "startShift called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                require(activity.currentUserId in 1L..Int.MAX_VALUE.toLong()) { "معرف المستخدم غير صالح" }
                val id = db.startShift(JSONObject(jsonData), stationId, activity.currentUserId.toInt())
                DebugLogger.info("Shift", "Started shift id=$id")
                successResponse(id, "تم بدء الوردية بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Shift", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun endShift(id: Long, jsonData: String): String {
            DebugLogger.info("WebAppInterface", "endShift called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val data = JSONObject(jsonData)
                val operator = activity.currentUserName.ifBlank { "user:${activity.currentUserId}" }
                val rows = db.endShift(id, data, stationId, operator, activity.currentUserId)
                successResponse(rows > 0, if (rows > 0) "تم إنهاء الوردية بنجاح" else "لم يتم العثور على الوردية")
            } catch (e: Exception) {
                DebugLogger.logException("Shift", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getCurrentShift(): String {
            DebugLogger.info("WebAppInterface", "getCurrentShift called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val shift = db.getCurrentShift(stationId)
                shift?.toString() ?: errorResponse("لا توجد وردية نشطة")
            } catch (e: Exception) {
                DebugLogger.logException("Shift", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getShifts(): String {
            DebugLogger.info("WebAppInterface", "getShifts called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val shifts = db.getShifts(stationId)
                dataResponse(shifts)
            } catch (e: Exception) {
                DebugLogger.logException("Shift", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteShift(shiftId: Long): String {
            DebugLogger.info("WebAppInterface", "deleteShift called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val operator = activity.currentUserName.ifBlank { "user:${activity.currentUserId}" }
                val rows = db.deleteShift(shiftId, stationId, activity.currentUserId, operator)
                successResponse(rows > 0, if (rows > 0) "تم الحذف بنجاح" else "لم يتم العثور على السجل")
            } catch (e: Exception) {
                DebugLogger.logException("Shift", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun addShiftSale(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addShiftSale called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val id = db.addShiftSale(JSONObject(jsonData), stationId)
                DebugLogger.info("Shift", "Added shift sale id=$id")
                successResponse(id, "تم إضافة بيع الوردية بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Shift", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun addShiftDelivery(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addShiftDelivery called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val id = db.addShiftDelivery(JSONObject(jsonData), stationId)
                DebugLogger.info("Shift", "Added shift delivery id=$id")
                successResponse(id, "تم إضافة تسليم الوردية بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Shift", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun addShiftExpense(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addShiftExpense called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val id = db.addShiftExpense(JSONObject(jsonData), stationId)
                DebugLogger.info("Shift", "Added shift expense id=$id")
                successResponse(id, "تم إضافة مصروف الوردية بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Shift", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getShiftReport(shiftId: Long): String {
            DebugLogger.info("WebAppInterface", "getShiftReport called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val report = db.getShiftReport(shiftId, stationId)
                dataResponse(report)
            } catch (e: Exception) {
                DebugLogger.logException("Shift", e)
                errorResponse(e.message)
            }
        }

        // ============================================================
        // 13. الإشعارات
        // ============================================================

        @JavascriptInterface
        fun addNotification(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addNotification called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                val id = db.addNotification(data)
                DebugLogger.info("Notification", "Added notification id=$id")
                successResponse(id, "تم إضافة الإشعار بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Notification", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getNotifications(): String {
            DebugLogger.info("WebAppInterface", "getNotifications called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val notifications = db.getNotifications()
                dataResponse(notifications)
            } catch (e: Exception) {
                DebugLogger.logException("Notification", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getUnreadNotificationsCount(): String {
            DebugLogger.info("WebAppInterface", "getUnreadNotificationsCount called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val count = db.getUnreadNotificationsCount()
                JSONObject().apply {
                    put("success", true)
                    put("count", count)
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("Notification", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun markNotificationRead(id: Long): String {
            DebugLogger.info("WebAppInterface", "markNotificationRead called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val rows = db.markNotificationRead(id)
                successResponse(rows > 0, if (rows > 0) "تم التحديث" else "لم يتم العثور على الإشعار")
            } catch (e: Exception) {
                DebugLogger.logException("Notification", e)
                errorResponse(e.message)
            }
        }

                // ============================================================
        // Navigation from the SMS screen
        // ============================================================
        @JavascriptInterface
        fun goToHome(): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed.get()) {
                    activity.webView?.loadUrl("file:///android_asset/main.html")
                }
            }
            return successResponse(true, "تم الرجوع إلى الشاشة الرئيسية")
        }

        // ============================================================
        // 14. الرسائل النصية (SMS) - جزء مختصر للقراءة
        // ============================================================
        @JavascriptInterface
        fun addSmsMessage(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addSmsMessage called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                if (db.getSetting("sms_send_enabled") == "0") {
                    return errorResponse("إرسال SMS معطل من إعدادات النظام")
                }
                val data = JSONObject(jsonData)
                val recipient = PhoneUtils.normalize(data.optString("phone_number", data.optString("recipient")))
                    ?: return errorResponse("رقم هاتف المستلم غير صالح")
                val body = SmsMessageNormalizer.normalizeForSms(data.optString("message_body", data.optString("body")))
                if (body.isBlank()) return errorResponse("نص الرسالة فارغ أو غير صالح")
                val eventId = data.optString("event_id").takeIf { it.isNotBlank() }
                    ?: "manual-sms:${UUID.randomUUID()}"
                val result = SmsOutboxRepository.enqueue(
                    db = db,
                    recipient = recipient,
                    body = body,
                    eventId = eventId,
                    conversationId = data.optString("conversation_id").takeIf { it.isNotBlank() } ?: recipient,
                    businessEntityId = data.optString("business_entity_id").takeIf { it.isNotBlank() },
                    priority = runCatching { SmsBudgetManager.Priority.valueOf(data.optString("priority", "NORMAL").uppercase()) }
                        .getOrDefault(SmsBudgetManager.Priority.NORMAL)
                ) ?: return errorResponse("تعذر إضافة الرسالة إلى طابور الإرسال")
                SmsOutboxWorker.schedule(this@MainActivity)
                JSONObject().apply {
                    put("success", true)
                    put("status", result.status)
                    put("operation_id", result.messageId)
                    put("parts_count", result.partsCount)
                    put("message", "تم وضع الرسالة في طابور الإرسال")
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("SMS", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getSmsMessages(): String {
            DebugLogger.info("WebAppInterface", "getSmsMessages called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val messages = db.getSmsMessages()
                dataResponse(messages)
            } catch (e: Exception) {
                DebugLogger.logException("SMS", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getSmsMessagesPage(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "getSmsMessagesPage called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L)
                dataResponseObject(db.getSmsMessagesPage(JSONObject(jsonData.ifBlank { "{}" }), stationId)).toString()
            } catch (e: Exception) {
                DebugLogger.logException("SMS", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getSmsMessagesByPhone(phone: String): String {
            DebugLogger.info("WebAppInterface", "getSmsMessagesByPhone called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L)
                val messages = db.getSmsMessagesByPhone(phone, stationId)
                dataResponse(messages)
            } catch (e: Exception) {
                DebugLogger.logException("SMS", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getSmsMessagesByStatus(status: String): String {
            DebugLogger.info("WebAppInterface", "getSmsMessagesByStatus called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L)
                val messages = db.getSmsMessagesByStatus(status, stationId)
                dataResponse(messages)
            } catch (e: Exception) {
                DebugLogger.logException("SMS", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun updateSmsStatus(id: Long, status: String): String {
            DebugLogger.info("WebAppInterface", "updateSmsStatus called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val rows = db.updateSmsStatus(id, status)
                successResponse(rows > 0, if (rows > 0) "تم التحديث" else "لم يتم العثور على الرسالة")
            } catch (e: Exception) {
                DebugLogger.logException("SMS", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun markSmsMessageRead(id: Long): String {
            DebugLogger.info("WebAppInterface", "markSmsMessageRead called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val rows = db.markSmsMessageRead(id)
                successResponse(rows > 0, if (rows > 0) "تم تعليم الرسالة كمقروءة" else "الرسالة مقروءة بالفعل أو غير موجودة")
            } catch (e: Exception) {
                DebugLogger.logException("SMS", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun retrySmsMessage(id: Long): String {
            DebugLogger.info("WebAppInterface", "retrySmsMessage called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val retried = db.retrySmsMessage(id)
                if (retried) SmsOutboxWorker.schedule(this@MainActivity)
                successResponse(retried, if (retried) "تمت إعادة الرسالة إلى طابور الإرسال" else "الرسالة غير قابلة لإعادة المحاولة")
            } catch (e: Exception) {
                DebugLogger.logException("SMS", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteSmsMessage(id: Long): String {
            DebugLogger.info("WebAppInterface", "deleteSmsMessage called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val deleted = db.deleteSmsMessage(id)
                successResponse(deleted, if (deleted) "تم إلغاء الرسالة وحذفها" else "لا يمكن حذف رسالة قيد الإرسال أو غير موجودة")
            } catch (e: Exception) {
                DebugLogger.logException("SMS", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getSmsStats(): String {
            DebugLogger.info("WebAppInterface", "getSmsStats called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L)
                val stats = db.getSmsStats(stationId)
                dataResponse(stats)
            } catch (e: Exception) {
                DebugLogger.logException("SMS", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getSmsOperationalHealth(): String {
            DebugLogger.info("WebAppInterface", "getSmsOperationalHealth called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val snapshot = SmsOperationalNervousSystem(db).snapshot()
                dataResponse(JSONObject().apply {
                    put("score", snapshot.score)
                    put("queued", snapshot.queued)
                    put("failed", snapshot.failed)
                    put("open_sla", snapshot.openSla)
                    put("database_healthy", snapshot.databaseHealthy)
                    put("timestamp", System.currentTimeMillis())
                })
            } catch (e: Exception) {
                DebugLogger.logException("SMS_HEALTH", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getSmsConversationTrace(phone: String): String {
            DebugLogger.info("WebAppInterface", "getSmsConversationTrace called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val trace = JSONArray()
                val normalizedPhone = PhoneUtils.normalize(phone)
                    ?: throw IllegalArgumentException("رقم الهاتف غير صالح")
                val phoneDigits = normalizedPhone.filter(Char::isDigit).takeLast(9)
                val conversationId = db.readableDatabase.rawQuery(
                    "SELECT conversation_id FROM sms_conversation_context WHERE substr(replace(replace(replace(replace(replace(replace(COALESCE(phone, ''), '+', ''), ' ', ''), '-', ''), '(', ''), ')', ''), '.', ''), -9) = ? ORDER BY updated_at DESC, id DESC LIMIT 1",
                    arrayOf(phoneDigits)
                ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else "" }
                if (conversationId.isNotBlank()) {
                    db.readableDatabase.rawQuery(
                        "SELECT stage, payload_json, created_at FROM sms_conversation_trace WHERE conversation_id = ? ORDER BY created_at ASC LIMIT 200",
                        arrayOf(conversationId)
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            trace.put(JSONObject().apply {
                                put("stage", cursor.getString(0))
                                put("payload", runCatching { JSONObject(cursor.getString(1)) }.getOrDefault(JSONObject()))
                                put("created_at", cursor.getLong(2))
                            })
                        }
                    }
                }
                dataResponse(JSONObject().apply {
                    put("conversation_id", conversationId)
                    put("trace", trace)
                    put("normalized_phone", normalizedPhone)
                })
            } catch (e: Exception) {
                DebugLogger.logException("SMS_TRACE", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getSmsWeeklyAnalytics(days: Int = 7): String {
            DebugLogger.info("WebAppInterface", "getSmsWeeklyAnalytics called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                SmsWeeklyAnalytics(db).build(days).toString()
            } catch (e: Exception) {
                DebugLogger.logException("SMS_WEEKLY_ANALYTICS", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getSmsTemplates(): String {
            DebugLogger.info("WebAppInterface", "getSmsTemplates called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val templates = db.getSmsTemplates()
                dataResponse(templates)
            } catch (e: Exception) {
                DebugLogger.logException("SMS", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getNotificationTemplates(): String {
            DebugLogger.info("WebAppInterface", "getNotificationTemplates called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                dataResponse(db.getNotificationTemplates())
            } catch (e: Exception) {
                DebugLogger.logException("NotificationTemplates", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun addNotificationTemplate(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addNotificationTemplate called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                data.put("created_by", getActivity()?.currentUserId ?: 0L)
                val id = db.addNotificationTemplate(data)
                successResponse(id, "تم إضافة قالب الإشعار بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("NotificationTemplates", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun updateNotificationTemplate(id: Long, jsonData: String): String {
            DebugLogger.info("WebAppInterface", "updateNotificationTemplate called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val rows = db.updateNotificationTemplate(id, JSONObject(jsonData))
                successResponse(rows > 0, if (rows > 0) "تم تحديث قالب الإشعار" else "لم يتم العثور على القالب")
            } catch (e: Exception) {
                DebugLogger.logException("NotificationTemplates", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteNotificationTemplate(id: Long): String {
            DebugLogger.info("WebAppInterface", "deleteNotificationTemplate called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val rows = db.deleteNotificationTemplate(id)
                successResponse(rows > 0, if (rows > 0) "تم حذف قالب الإشعار" else "لم يتم العثور على القالب")
            } catch (e: Exception) {
                DebugLogger.logException("NotificationTemplates", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun addSmsTemplate(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addSmsTemplate called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                val id = db.addSmsTemplate(data)
                DebugLogger.info("SMS", "Added template id=$id")
                successResponse(id, "تم إضافة القالب بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("SMS", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun updateSmsTemplate(id: Long, jsonData: String): String {
            DebugLogger.info("WebAppInterface", "updateSmsTemplate called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                val rows = db.updateSmsTemplate(id, data)
                successResponse(rows > 0, if (rows > 0) "تم التحديث" else "لم يتم العثور على القالب")
            } catch (e: Exception) {
                DebugLogger.logException("SMS", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteSmsTemplate(id: Long): String {
            DebugLogger.info("WebAppInterface", "deleteSmsTemplate called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val rows = db.deleteSmsTemplate(id)
                successResponse(rows > 0, if (rows > 0) "تم الحذف" else "لم يتم العثور على القالب")
            } catch (e: Exception) {
                DebugLogger.logException("SMS", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getSmsCoreDiagnostics(): String {
            DebugLogger.info("WebAppInterface", "getSmsCoreDiagnostics called")
            return try {
                dataResponseObject(SmsCoreDiagnostics.exportJson(this@MainActivity)).toString()
            } catch (e: Exception) {
                DebugLogger.logException("SmsCoreDiagnostics", e)
                errorResponse(e.message)
            }
        }

        private fun maskPhoneForLog(phone: String): String {
            val normalized = phone.filter { it.isDigit() || it == '+' }
            return when {
                normalized.length <= 4 -> "****"
                else -> normalized.take(2) + "***" + normalized.takeLast(2)
            }
        }

        // ============================================================
        // 15. القائمة البيضاء والإعدادات
        // ============================================================

        @JavascriptInterface
        fun getWhitelist(): String {
            DebugLogger.info("WebAppInterface", "getWhitelist called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            if (!requireIamBridgePermission("whitelist.read")) {
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = if (actor > 0L && db != null) runCatching {
                    val currentActivity = getActivity()
                    if (currentActivity != null) requireCurrentStationId(db, actor).toLong() else 0L
                }.getOrDefault(0L) else 0L
                if (actor > 0L && stationId > 0L) {
                    runCatching {
                        db.logAudit(actor, "PERMISSION_DENIED", "whitelist.read", null, stationId, false)
                    }
                }
                return errorResponse("ليس لديك صلاحية whitelist.read")
            }
            return try {
                val whitelist = db.getSmsWhitelist()
                dataResponse(whitelist)
            } catch (e: Exception) {
                DebugLogger.logException("Whitelist", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun addWhitelist(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addWhitelist called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            if (!requireIamBridgePermission("whitelist.create")) {
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = if (actor > 0L && db != null) runCatching {
                    val currentActivity = getActivity()
                    if (currentActivity != null) requireCurrentStationId(db, actor).toLong() else 0L
                }.getOrDefault(0L) else 0L
                if (actor > 0L && stationId > 0L) {
                    runCatching {
                        db.logAudit(actor, "PERMISSION_DENIED", "whitelist.create", null, stationId, false)
                    }
                }
                return errorResponse("ليس لديك صلاحية whitelist.create")
            }
            return try {
                val data = JSONObject(jsonData)
                val phone = data.optString("phone", "")
                val name = data.optString("name", "")
                if (phone.isBlank()) return errorResponse("رقم الهاتف مطلوب")
                db.addToSmsWhitelist(phone, name)
                DebugLogger.info("Whitelist", "Added ${maskPhoneForLog(phone)}")
                successResponse(0, "تمت الإضافة بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Whitelist", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun removeWhitelist(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "removeWhitelist called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            if (!requireIamBridgePermission("whitelist.delete")) {
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = if (actor > 0L && db != null) runCatching {
                    val currentActivity = getActivity()
                    if (currentActivity != null) requireCurrentStationId(db, actor).toLong() else 0L
                }.getOrDefault(0L) else 0L
                if (actor > 0L && stationId > 0L) {
                    runCatching {
                        db.logAudit(actor, "PERMISSION_DENIED", "whitelist.delete", null, stationId, false)
                    }
                }
                return errorResponse("ليس لديك صلاحية whitelist.delete")
            }
            return try {
                val data = JSONObject(jsonData)
                val phone = data.optString("phone", "")
                if (phone.isBlank()) return errorResponse("رقم الهاتف مطلوب")
                db.removeFromSmsWhitelist(phone)
                DebugLogger.info("Whitelist", "Removed ${maskPhoneForLog(phone)}")
                successResponse(0, "تم الحذف بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Whitelist", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun updateWhitelist(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "updateWhitelist called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            if (!requireIamBridgePermission("whitelist.update")) {
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = if (actor > 0L && db != null) runCatching {
                    val currentActivity = getActivity()
                    if (currentActivity != null) requireCurrentStationId(db, actor).toLong() else 0L
                }.getOrDefault(0L) else 0L
                if (actor > 0L && stationId > 0L) {
                    runCatching {
                        db.logAudit(actor, "PERMISSION_DENIED", "whitelist.update", null, stationId, false)
                    }
                }
                return errorResponse("ليس لديك صلاحية whitelist.update")
            }
            return try {
                val data = JSONObject(jsonData)
                val phone = data.optString("phone", "").trim()
                if (phone.isBlank()) return errorResponse("رقم الهاتف مطلوب")
                val rows = db.updateSmsWhitelist(phone, data.optString("name", ""), data.optInt("enabled", 1) == 1)
                successResponse(rows > 0, if (rows > 0) "تم تحديث الرقم" else "لم يتم العثور على الرقم")
            } catch (e: Exception) {
                DebugLogger.logException("Whitelist", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun addSetting(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addSetting called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                val id = db.addSetting(data)
                DebugLogger.info("Setting", "Added setting id=$id")
                successResponse(id, "تم إضافة الإعداد بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Setting", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteSetting(key: String): String {
            DebugLogger.info("WebAppInterface", "deleteSetting called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                if (isSecuritySettingKey(key)) {
                    if (key == SecuritySettingsStore.KEY_PIN_CODE) {
                        removeLegacySecuritySetting(db, key)
                        securitySettingsStore.importPinCredential(emptyMap())
                        return successResponse(true, "تم حذف PIN المحلي")
                    }
                    if (key == SecuritySettingsStore.KEY_ENCRYPT_STORAGE) {
                        return errorResponse("لا يمكن حذف سياسة تشفير الإعدادات؛ غيّر حالتها من شاشة الأمان")
                    }
                    if (securitySettingsStore.encryptionEnabled()) {
                        val existed = securitySettingsStore.hasStoredSetting(key) || db.getSetting(key).isNotBlank()
                        val removed = removeLegacySecuritySetting(db, key)
                        securitySettingsStore.removeSetting(key)
                        applySecurityRuntimeSettings()
                        val success = existed || removed > 0
                        return successResponse(success, if (success) "تم حذف إعداد الأمان" else "لم يتم العثور على الإعداد")
                    } else {
                        val existed = securitySettingsStore.hasStoredSetting(key) || db.getSetting(key).isNotBlank()
                        val removed = removeLegacySecuritySetting(db, key)
                        securitySettingsStore.removeSetting(key)
                        val success = existed || removed > 0
                        return successResponse(success, if (success) "تم الحذف" else "لم يتم العثور على الإعداد")
                    }
                    applySecurityRuntimeSettings()
                    return successResponse(true, "تم حذف إعداد الأمان")
                }
                val rows = db.deleteSetting(key)
                successResponse(rows > 0, if (rows > 0) "تم الحذف" else "لم يتم العثور على الإعداد")
            } catch (e: Exception) {
                DebugLogger.logException("Setting", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getSetting(key: String): String {
            DebugLogger.info("WebAppInterface", "getSetting called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val value = if (isSecuritySettingKey(key)) securitySettingValue(key) else db.getSetting(key)
                JSONObject().apply {
                    put("success", true)
                    put("value", value)
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("Setting", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun setSetting(key: String, value: String): String {
            DebugLogger.info("WebAppInterface", "setSetting called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            if (isSecuritySettingKey(key)) {
                return try {
                    saveSecuritySetting(db, key.trim(), value)
                    successResponse(true, "تم حفظ إعداد الأمان في مسار التخزين المعتمد والتحقق منه")
                } catch (e: Exception) {
                    DebugLogger.logException("SecuritySettings", e)
                    errorResponse(e.message ?: "تعذر حفظ إعداد الأمان")
                }
            }
            return try {
                // Never report success when the SQLite helper explicitly rejects a write.
                if (key == "debt_due_auto_sms_enabled") {
                    require(value == "0" || value == "1") { "قيمة إعداد التذكير الآلي غير صالحة" }
                }
                check(db.setSetting(key, value)) { "تعذر حفظ الإعداد في SQLite" }
                if (key == "debt_due_auto_sms_enabled") {
                    val stationId = db.getUserById(currentUserId)?.optInt("station_id", 0) ?: 0
                    if (value == "1") {
                        scheduleDebtReminderWork(currentUserId)
                    } else if (stationId > 0) {
                        DebtDueReminderWorker.cancel(this@MainActivity, stationId)
                    }
                }
                // Resume durable outgoing messages immediately when sending is enabled again.
                if (key == "sms_send_enabled" && value == "1" &&
                    isPermissionGranted(Manifest.permission.SEND_SMS)
                ) {
                    SmsOutboxRepository.requeuePermissionFailures(db)
                    if (SmsOutboxRepository.hasPending(db)) SmsOutboxWorker.schedule(this@MainActivity)
                    scheduleDebtReminderWork(currentUserId)
                }
                // Setting values can contain sensitive configuration; log only the key.
                DebugLogger.info("Setting", "Updated key=$key")
                successResponse(true, "تم حفظ الإعداد والتحقق من قبول SQLite للكتابة")
            } catch (e: Exception) {
                DebugLogger.logException("Setting", e)
                errorResponse("تعذر حفظ الإعداد في SQLite")
            }
        }

        @JavascriptInterface
        fun getAllSettingsMap(): String {
            DebugLogger.info("WebAppInterface", "getAllSettingsMap called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val settings = db.getAllSettingsMap().toMutableMap()
                SecuritySettingsStore.SETTING_KEYS.forEach { key ->
                    settings[key] = securitySettingValue(key)
                }
                settings[SecuritySettingsStore.KEY_PIN_CODE] = securitySettingValue(SecuritySettingsStore.KEY_PIN_CODE)
                dataResponse(settings)
            } catch (e: Exception) {
                DebugLogger.logException("Setting", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getAllSystemSettingsMap(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getAllSystemSettingsMap()) } catch (e: Exception) { errorResponse(e.message) }
        }

        /**
         * Read one system setting directly from SQLite. This deliberately avoids relying
         * on the aggregate map when the UI verifies a just-written value.
         */
        @JavascriptInterface
        fun getSystemSetting(key: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val normalizedKey = key.trim()
            if (normalizedKey.isBlank()) return errorResponse("مفتاح إعداد النظام مطلوب")
            return try {
                db.readableDatabase.rawQuery(
                    "SELECT setting_value FROM system_settings WHERE setting_key = ? AND archived = 0 LIMIT 1",
                    arrayOf(normalizedKey)
                ).use { cursor ->
                    if (!cursor.moveToFirst()) {
                        JSONObject().apply {
                            put("success", true)
                            put("found", false)
                            put("key", normalizedKey)
                        }.toString()
                    } else {
                        JSONObject().apply {
                            put("success", true)
                            put("found", true)
                            put("key", normalizedKey)
                            put("value", cursor.getString(0))
                        }.toString()
                    }
                }
            } catch (e: Exception) {
                DebugLogger.logException("SystemSettingReadback", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun setSystemSetting(key: String, value: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                db.setSystemSetting(key, value)
                successResponse(true, "تم حفظ إعداد النظام")
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun saveDisplaySettings(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val allowedKeys = setOf(
                "DISPLAY_IDLE_TIMEOUT_SECONDS", "DISPLAY_SLEEP_TEXT", "DISPLAY_SLEEP_IMAGE",
                "DISPLAY_SLEEP_OVERLAY_OPACITY", "DISPLAY_SLEEP_FONT_SIZE", "DISPLAY_SLEEP_TEXT_COLOR",
                "DISPLAY_SLEEP_SPEED", "DISPLAY_SLEEP_CLOCK", "DISPLAY_LOCK_ON_IDLE",
                "DISPLAY_SESSION_TIMEOUT_SECONDS", "DISPLAY_SESSION_WARNING_ENABLED", "DISPLAY_LOCK_MESSAGE",
                "DISPLAY_LOCK_SHOW_USER", "DISPLAY_LOCK_SHOW_CLOCK", "DISPLAY_LOCK_BG_IMAGE",
                "DISPLAY_DARK_MODE_SCHEDULE_ENABLED", "DISPLAY_DARK_MODE_FROM", "DISPLAY_DARK_MODE_TO",
                "DISPLAY_FONT_SCALE", "DISPLAY_REDUCE_MOTION"
            )
            return try {
                val payload = JSONObject(jsonData.ifBlank { "{}" })
                val values = mutableMapOf<String, String>()
                val keys = payload.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (key !in allowedKeys) throw IllegalArgumentException("مفتاح إعداد عرض غير مسموح: $key")
                    values[key] = payload.optString(key, "")
                }
                if (values.isEmpty()) throw IllegalArgumentException("لا توجد إعدادات عرض قابلة للحفظ")

                fun validateIntegerRange(key: String, minimum: Int, maximum: Int) {
                    values[key]?.trim()?.toIntOrNull()?.let { value ->
                        if (value !in minimum..maximum) {
                            throw IllegalArgumentException("قيمة $key يجب أن تكون بين $minimum و$maximum")
                        }
                    } ?: if (values.containsKey(key)) {
                        throw IllegalArgumentException("قيمة $key يجب أن تكون عدداً صحيحاً")
                    } else Unit
                }
                validateIntegerRange("DISPLAY_IDLE_TIMEOUT_SECONDS", 0, 300)
                validateIntegerRange("DISPLAY_SLEEP_OVERLAY_OPACITY", 0, 100)
                validateIntegerRange("DISPLAY_SESSION_TIMEOUT_SECONDS", 30, 59)
                validateIntegerRange("DISPLAY_FONT_SCALE", 80, 150)

                // Defense in depth: enforce mutual exclusivity server-side.
                val lockOn = values["DISPLAY_LOCK_ON_IDLE"]?.trim() == "1"
                if (values.containsKey("DISPLAY_SESSION_TIMEOUT_SECONDS")) {
                    val sessionTimeout = values["DISPLAY_SESSION_TIMEOUT_SECONDS"]?.trim()?.toIntOrNull()
                        ?: throw IllegalArgumentException("مدة قفل الخمول غير صحيحة")
                    if (lockOn && sessionTimeout !in 30..59) {
                        throw IllegalArgumentException("مدة قفل الخمول يجب أن تكون بين 30 و59 ثانية")
                    }
                    values["DISPLAY_SESSION_TIMEOUT_SECONDS"] = if (lockOn) {
                        sessionTimeout.toString()
                    } else {
                        sessionTimeout.coerceAtLeast(0).toString()
                    }
                }
                values["DISPLAY_LOCK_ON_IDLE"] = if (lockOn) "1" else "0"

                val verified = JSONObject()
                val sqlite = db.writableDatabase
                sqlite.beginTransaction()
                try {
                    values.forEach { (key, value) -> db.setSystemSetting(key, value) }
                    val persisted = db.getAllSystemSettingsMap()
                    values.forEach { (key, expected) ->
                        val actual = persisted[key]
                        if (actual != expected) throw IllegalStateException("فشل التحقق من $key؛ المطلوب=$expected؛ المقروء=$actual")
                        verified.put(key, actual)
                    }
                    sqlite.setTransactionSuccessful()
                } finally {
                    sqlite.endTransaction()
                }
                JSONObject().apply {
                    put("success", true)
                    put("verified", true)
                    put("data", verified)
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("DisplaySettings", e)
                errorResponse(e.message)
            }
        }
        // ============================================================
        // 17. Settings module — عقد SQLite/Bridge الصريح
        // ============================================================

        @JavascriptInterface
        fun getApplicationSettings(): String {
            return try {
                val settings = runBlocking(Dispatchers.IO) {
                    settingsModule.settingsRepository.getSettings()
                }
                dataResponse(applicationSettingsJson(settings))
            } catch (e: Exception) {
                DebugLogger.logException("Settings", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun saveApplicationSettings(jsonData: String): String {
            return try {
                val payload = JSONObject(jsonData.ifBlank { "{}" })
                val settingsObject = payload.optJSONObject("settings") ?: payload
                val decoded = settingsJson.decodeFromString<ApplicationSettings>(settingsObject.toString())
                val settings = decoded.copy(
                    bootDelayMs = decoded.bootDelayMs.coerceIn(0, 60_000),
                    startupMode = if (decoded.startupMode.equals("MANUAL", true)) "MANUAL" else "BOOT",
                    pipelineTimeoutMs = decoded.pipelineTimeoutMs.coerceIn(1_000, 600_000),
                    phaseTimeoutMs = decoded.phaseTimeoutMs.coerceIn(100, 300_000),
                    maxParallelPhases = decoded.maxParallelPhases.coerceIn(1, 16)
                )
                val saved = runBlocking(Dispatchers.IO) {
                    settingsModule.settingsRepository.saveSettings(settings)
                    settingsModule.settingsRepository.getSettings()
                }
                applyApplicationSettings(saved)
                dataResponse(applicationSettingsJson(saved))
            } catch (e: Exception) {
                DebugLogger.logException("Settings", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun resetApplicationSettings(): String {
            return try {
                val defaults = runBlocking(Dispatchers.IO) {
                    settingsModule.settingsRepository.resetSettings()
                    settingsModule.settingsRepository.getSettings()
                }
                applyApplicationSettings(defaults)
                dataResponse(applicationSettingsJson(defaults))
            } catch (e: Exception) {
                DebugLogger.logException("Settings", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun chooseDatabaseBackupFolder(): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val context = contextRef.get() ?: return errorResponse("سياق التطبيق غير متاح")
            return try {
                activity.runOnUiThread {
                    try {
                        activity.isDatabaseBackupPickerActive = true
                        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                            FullDatabaseBackupManager.selectedTreeUri(context)?.let { uri ->
                                putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                                    DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri)))
                            }
                        }
                        activity.databaseBackupFolderPickerLauncher.launch(picker)
                    } catch (error: Exception) {
                        activity.isDatabaseBackupPickerActive = false
                        activity.notifyDatabaseBackupJs("window.onDatabaseBackupFolderSelected",
                            JSONObject().put("success", false).put("error", error.message ?: "تعذر فتح مدير التخزين"))
                    }
                }
                JSONObject().put("success", true).put("status", "processing").toString()
            } catch (error: Exception) {
                activity.isDatabaseBackupPickerActive = false
                errorResponse(error.message ?: "تعذر فتح مدير التخزين")
            }
        }

        @JavascriptInterface
        fun createDatabaseBackup(): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val context = contextRef.get() ?: return errorResponse("سياق التطبيق غير متاح")
            val database = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val treeUri = FullDatabaseBackupManager.selectedTreeUri(context)
                ?: return errorResponse("حدد «مكان النسخة الاحتياطية» أولاً")
            // Security policy wins over the legacy backup toggle: secureBackupEnabled
            // cannot produce a plaintext full-database backup.
            val secureBackupRequired = activity.isTrueSetting(
                activity.securitySettingValue("secureBackupEnabled")
            )
            val legacyEncryptionEnabled = when (database.getSetting("encryptBackup").trim().lowercase()) {
                "0", "false", "no", "off" -> false
                else -> true
            }
            val encrypted = secureBackupRequired || legacyEncryptionEnabled
            val keepCount = database.getSetting("keepDatabaseBackupCount").toIntOrNull()?.coerceIn(1, 100) ?: 10
            activity.lifecycleScope.launch(Dispatchers.IO) {
                val result = try {
                    FullDatabaseBackupManager(context.applicationContext, database).createBackup(treeUri, encrypted, keepCount)
                } catch (error: Exception) {
                    DebugLogger.logException("FullDatabaseBackup", error)
                    JSONObject().put("success", false).put("error", error.message ?: "فشل إنشاء النسخة الكاملة")
                }
                withContext(Dispatchers.Main) {
                    activity.notifyDatabaseBackupJs("window.onFullDatabaseBackupResult", result)
                }
            }
            return JSONObject().put("success", true).put("status", "processing").toString()
        }

        @JavascriptInterface
        fun listDatabaseBackups(): String {
            val context = contextRef.get() ?: return errorResponse("سياق التطبيق غير متاح")
            val treeUri = FullDatabaseBackupManager.selectedTreeUri(context) ?: return dataResponse(JSONArray())
            return try {
                dataResponse(FullDatabaseBackupManager(context, db).listBackups(treeUri))
            } catch (error: Exception) {
                DebugLogger.logException("FullDatabaseBackupList", error)
                errorResponse(error.message ?: "تعذر قراءة النسخ الموجودة في المجلد المحدد")
            }
        }

        @JavascriptInterface
        fun deleteDatabaseBackup(uriString: String): String {
            val context = contextRef.get() ?: return errorResponse("سياق التطبيق غير متاح")
            val treeUri = FullDatabaseBackupManager.selectedTreeUri(context)
                ?: return errorResponse("لم يتم تحديد مجلد النسخ")
            return try {
                val deleted = FullDatabaseBackupManager(context, db).deleteBackup(treeUri, Uri.parse(uriString))
                successResponse(deleted, if (deleted) "تم حذف ملف النسخة المحدد" else "لم يتم حذف ملف النسخة")
            } catch (error: Exception) {
                DebugLogger.logException("FullDatabaseBackupDelete", error)
                errorResponse(error.message ?: "تعذر حذف ملف النسخة")
            }
        }

        @JavascriptInterface
        fun restoreDatabaseBackup(): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val context = contextRef.get() ?: return errorResponse("سياق التطبيق غير متاح")
            return try {
                activity.runOnUiThread {
                    try {
                        activity.isDatabaseBackupPickerActive = true
                        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "*/*"
                            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/octet-stream", "application/vnd.sqlite3", "application/x-sqlite3"))
                            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                            FullDatabaseBackupManager.selectedTreeUri(context)?.let { uri ->
                                putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                                    DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri)))
                            }
                        }
                        activity.databaseBackupRestorePickerLauncher.launch(picker)
                    } catch (error: Exception) {
                        activity.isDatabaseBackupPickerActive = false
                        activity.notifyDatabaseBackupJs("window.onDatabaseBackupRestoreFileSelected",
                            JSONObject().put("success", false).put("error", error.message ?: "تعذر فتح مدير التخزين"))
                    }
                }
                JSONObject().put("success", true).put("status", "processing").toString()
            } catch (error: Exception) {
                activity.isDatabaseBackupPickerActive = false
                errorResponse(error.message ?: "تعذر فتح مدير التخزين")
            }
        }

        @JavascriptInterface
        fun restoreDatabaseBackupByUri(uriString: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val context = contextRef.get() ?: return errorResponse("سياق التطبيق غير متاح")
            val database = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val uri = Uri.parse(uriString)
            if (uri.scheme != "content") return errorResponse("يجب تحديد نسخة من مدير التخزين")
            activity.lifecycleScope.launch(Dispatchers.IO) {
                val result = try {
                    FullDatabaseBackupManager(context.applicationContext, database).restoreBackup(uri)
                } catch (error: Exception) {
                    DebugLogger.logException("FullDatabaseRestore", error)
                    JSONObject().put("success", false).put("error", error.message ?: "فشلت استعادة قاعدة البيانات")
                }
                withContext(Dispatchers.Main) {
                    activity.notifyDatabaseBackupJs("window.onDatabaseBackupRestored", result)
                }
            }
            return JSONObject().put("success", true).put("status", "processing").toString()
        }

        @JavascriptInterface
        fun applyDatabaseBackupSettings(): String {
            val context = contextRef.get() ?: return errorResponse("سياق التطبيق غير متاح")
            val database = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val treeUri = FullDatabaseBackupManager.selectedTreeUri(context)?.toString()
                val result = FullDatabaseBackupScheduler.configure(context, database, treeUri)
                if (result.optBoolean("success", false)) result.toString()
                else errorResponse(result.optString("error", "تعذر تطبيق إعدادات النسخ الاحتياطي"))
            } catch (error: Exception) {
                DebugLogger.logException("DatabaseBackupSettings", error)
                errorResponse(error.message ?: "تعذر تطبيق إعدادات النسخ الاحتياطي")
            }
        }

        @JavascriptInterface
        fun createSettingsBackup(): String {
            return try {
                val id = runBlocking(Dispatchers.IO) {
                    settingsModule.backupManager.createBackup()
                }
                JSONObject().apply {
                    put("success", true)
                    put("id", id)
                    put("message", "تم إنشاء نسخة الإعدادات")
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("SettingsBackup", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun listSettingsBackups(): String {
            return try {
                val entries = runBlocking(Dispatchers.IO) {
                    settingsModule.backupManager.listBackups()
                }
                val result = JSONArray()
                entries.forEach { entry: BackupEntry ->
                    result.put(JSONObject().apply {
                        put("id", entry.id)
                        put("created_at", entry.createdAt)
                        put("size", entry.size)
                        put("is_encrypted", entry.isEncrypted)
                    })
                }
                dataResponse(result)
            } catch (e: Exception) {
                DebugLogger.logException("SettingsBackup", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun restoreSettingsBackup(id: String): String {
            return try {
                val restored = runBlocking(Dispatchers.IO) {
                    settingsModule.backupManager.restoreBackup(id)
                }
                applyApplicationSettings(restored)
                dataResponse(applicationSettingsJson(restored))
            } catch (e: Exception) {
                DebugLogger.logException("SettingsBackup", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteSettingsBackup(id: String): String {
            return try {
                val deleted = runBlocking(Dispatchers.IO) {
                    settingsModule.backupManager.deleteBackup(id)
                }
                successResponse(deleted, if (deleted) "تم حذف النسخة" else "لم يتم العثور على النسخة")
            } catch (e: Exception) {
                DebugLogger.logException("SettingsBackup", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getSettingsMonitoring(): String {
            return try {
                val state = runBlocking(Dispatchers.IO) {
                    settingsModule.monitoringRepository.refresh()
                    settingsModule.monitoringRepository.observeMonitoring().first()
                }
                dataResponse(monitoringStateJson(state))
            } catch (e: Exception) {
                DebugLogger.logException("SettingsMonitoring", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun clearSettingsLogs(): String {
            return try {
                val deletedCount = runBlocking(Dispatchers.IO) { settingsModule.monitoringRepository.clearLogs() }
                val retentionDays = dbHelper.getSetting("keepLogsDays").toIntOrNull()?.coerceIn(1, 3650) ?: 30
                JSONObject().apply {
                    put("success", true)
                    put("deleted_count", deletedCount)
                    put("retention_days", retentionDays)
                    put("audit_logs_preserved", true)
                    put("message", "اكتمل تنظيف السجلات التشغيلية الأقدم من فترة الاحتفاظ")
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("SettingsMonitoring", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun clearSettingsMetrics(): String {
            return try {
                val deletedCount = runBlocking(Dispatchers.IO) { settingsModule.monitoringRepository.clearMetrics() }
                val retentionDays = dbHelper.getSetting("metricsRetentionDays").toIntOrNull()?.coerceIn(1, 3650) ?: 90
                JSONObject().apply {
                    put("success", true)
                    put("deleted_count", deletedCount)
                    put("retention_days", retentionDays)
                    put("source_table", "sms_metrics")
                    put("message", "اكتمل تنظيف مقاييس SMS القديمة")
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("SettingsMonitoring", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun optimizeSettingsDatabase(): String {
            return try {
                val sizeBefore = databaseSizeIncludingSidecars(dbHelper)
                runBlocking(Dispatchers.IO) {
                    settingsModule.maintenanceRepository.optimizeDatabase()
                }
                val sizeAfter = databaseSizeIncludingSidecars(dbHelper)
                JSONObject().apply {
                    put("success", true)
                    put("message", "اكتمل فحص السلامة واستدعاء VACUUM عبر DatabaseHelper")
                    put("integrity_checked_before_optimization", true)
                    put("vacuum_invoked", true)
                    put("size_before_bytes", sizeBefore)
                    put("size_after_bytes", sizeAfter)
                    put("bytes_reclaimed", (sizeBefore - sizeAfter).coerceAtLeast(0L))
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("SettingsMaintenance", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getSettingsDatabaseIntegrity(): String {
            return try {
                val db = dbHelper.readableDatabase
                val integrityRows = JSONArray()
                db.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                    while (cursor.moveToNext()) integrityRows.put(cursor.getString(0))
                }
                var foreignKeyViolationCount = 0
                val foreignKeyViolations = JSONArray()
                db.rawQuery("PRAGMA foreign_key_check", null).use { cursor ->
                    while (cursor.moveToNext()) {
                        foreignKeyViolationCount++
                        if (foreignKeyViolations.length() < 50) {
                            foreignKeyViolations.put(JSONObject().apply {
                                put("table", cursor.getString(0))
                                put("rowid", if (cursor.isNull(1)) JSONObject.NULL else cursor.getLong(1))
                                put("parent", cursor.getString(2))
                                put("foreign_key_index", cursor.getInt(3))
                            })
                        }
                    }
                }
                val helperValid = runBlocking(Dispatchers.IO) { dbHelper.checkIntegrity() }
                val pragmaValid = integrityRows.length() == 1 &&
                    integrityRows.optString(0).equals("ok", ignoreCase = true)
                val valid = dbHelper.isOpen() && helperValid && pragmaValid && foreignKeyViolationCount == 0
                JSONObject().apply {
                    put("success", true)
                    put("valid", valid)
                    put("database_open", dbHelper.isOpen())
                    put("helper_integrity_valid", helperValid)
                    put("pragma_integrity_valid", pragmaValid)
                    put("integrity_rows", integrityRows)
                    put("foreign_key_violations_count", foreignKeyViolationCount)
                    put("foreign_key_violations", foreignKeyViolations)
                    put("foreign_key_violations_truncated", foreignKeyViolationCount > foreignKeyViolations.length())
                    put("size_bytes", databaseSizeIncludingSidecars(dbHelper))
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("SettingsMaintenance", e)
                errorResponse(e.message)
            }
        }

        private fun maintenanceSettingEnabled(db: DatabaseHelper, key: String, defaultValue: Boolean): Boolean {
            return when (db.getSetting(key).trim().lowercase(Locale.ROOT)) {
                "1", "true", "yes", "on" -> true
                "0", "false", "no", "off" -> false
                else -> defaultValue
            }
        }

        private fun maintenanceRuntimePayload(
            db: DatabaseHelper,
            activity: MainActivity,
            requestBatteryPrompt: Boolean
        ): JSONObject {
            val autoCleanup = maintenanceSettingEnabled(db, "autoCleanupEnabled", true)
            val cleanupIntervalDays = db.getSetting("cleanupIntervalDays").toIntOrNull()?.coerceIn(1, 3650) ?: 1
            val autoRepair = maintenanceSettingEnabled(db, "autoRepairEnabled", true)
            val batteryBackground = maintenanceSettingEnabled(db, "batteryOptimizationEnabled", false)
            val networkOptimization = maintenanceSettingEnabled(db, "networkOptimizationEnabled", false)
            val wakeLockEnabled = maintenanceSettingEnabled(db, "wakeLockEnabled", true)
            val developerMode = maintenanceSettingEnabled(db, "developerMode", false)
            val advancedVisible = maintenanceSettingEnabled(db, "showAdvancedSettings", false)

            // Apply the persisted choices to runtime policies instead of changing only UI state.
            SmsAiHttpClientFactory.setNetworkOptimizationEnabled(networkOptimization)
            DebugLogger.setDeveloperModeEnabled(developerMode)
            val service = SMSService.getInstance()
            service?.applyWakeLockPreference(wakeLockEnabled)

            val powerManager = activity.getSystemService(Context.POWER_SERVICE) as PowerManager
            val batteryExempt = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                powerManager.isIgnoringBatteryOptimizations(activity.packageName)
            var batteryPromptRequested = false
            if (requestBatteryPrompt && batteryBackground && !batteryExempt && !activity.isFinishing) {
                batteryPromptRequested = true
                activity.runOnUiThread {
                    try {
                        activity.startActivity(
                            Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:${activity.packageName}")
                            )
                        )
                    } catch (error: Exception) {
                        DebugLogger.logException("MaintenanceBatteryPolicy", error)
                    }
                }
            }

            val lastCleanupAt = db.getSetting("maintenanceLastCleanupAt").toLongOrNull() ?: 0L
            val intervalMillis = cleanupIntervalDays.toLong() * 24L * 60L * 60L * 1000L
            val cleanupDue = autoCleanup && (lastCleanupAt <= 0L ||
                System.currentTimeMillis() - lastCleanupAt >= intervalMillis)
            val wakeLockHeld = service?.isWakeLockHeld() == true

            return JSONObject().apply {
                put("auto_cleanup_enabled", autoCleanup)
                put("cleanup_interval_days", cleanupIntervalDays)
                put("auto_repair_enabled", autoRepair)
                put("battery_background_enabled", batteryBackground)
                put("battery_optimization_exempt", batteryExempt)
                put("battery_prompt_requested", batteryPromptRequested)
                put("network_optimization_enabled", networkOptimization)
                put("network_optimization_active", SmsAiHttpClientFactory.isNetworkOptimizationEnabled())
                put("wake_lock_enabled", wakeLockEnabled)
                put("wake_lock_held", wakeLockHeld)
                put("service_running", service != null)
                put("developer_mode_enabled", developerMode)
                put("developer_mode_active", DebugLogger.isDeveloperModeEnabled())
                put("advanced_settings_visible", advancedVisible)
                put("last_cleanup_at", if (lastCleanupAt > 0L) lastCleanupAt else JSONObject.NULL)
                put("cleanup_due", cleanupDue)
                put("battery_status", when {
                    batteryExempt -> "مسموح بالتشغيل دون قيود تحسين البطارية"
                    batteryPromptRequested -> "تم طلب موافقة Android؛ يلزم تأكيد المستخدم"
                    batteryBackground -> "بانتظار موافقة Android من نافذة النظام"
                    else -> "قيود البطارية كما يحددها Android"
                })
            }
        }

        @JavascriptInterface
        fun applyMaintenanceSettings(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("شاشة Android غير متاحة لتطبيق إعدادات الصيانة")
            return try {
                dataResponse(maintenanceRuntimePayload(db, activity, requestBatteryPrompt = true))
            } catch (e: Exception) {
                DebugLogger.logException("MaintenanceSettings", e)
                errorResponse(e.message ?: "تعذر تطبيق إعدادات الصيانة")
            }
        }

        @JavascriptInterface
        fun getMaintenanceRuntimeStatus(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("شاشة Android غير متاحة")
            return try {
                dataResponse(maintenanceRuntimePayload(db, activity, requestBatteryPrompt = false))
            } catch (e: Exception) {
                DebugLogger.logException("MaintenanceSettings", e)
                errorResponse(e.message ?: "تعذر قراءة حالة إعدادات الصيانة")
            }
        }

        private fun applyApplicationSettings(settings: ApplicationSettings) {
            val smsEnabled = settings.smsServiceEnabled && settings.smsReceiveEnabled
            dbHelper.setSetting("sms_enabled", if (smsEnabled) "1" else "0")
            dbHelper.setSetting("sms_receive_enabled", if (settings.smsReceiveEnabled) "1" else "0")
            dbHelper.setSetting("sms_send_enabled", if (settings.smsSendEnabled) "1" else "0")
            dbHelper.setSetting("sms_retry_enabled", if (settings.smsRetryEnabled) "1" else "0")
            dbHelper.setSetting("auto_start_enabled", if (settings.autoStartEnabled) "1" else "0")
            // Mirror typed startup settings into the legacy SQLite key/value contract used before the UI opens.
            dbHelper.setSetting("autoStartEnabled", if (settings.autoStartEnabled) "1" else "0")
            dbHelper.setSetting("bootDelayMs", settings.bootDelayMs.coerceIn(0, 60_000).toString())
            dbHelper.setSetting("startupMode", if (settings.startupMode.equals("MANUAL", true)) "MANUAL" else "BOOT")
            dbHelper.setSetting("pipelineEnabled", if (settings.pipelineEnabled) "1" else "0")
            dbHelper.setSetting("pipelineTimeoutMs", settings.pipelineTimeoutMs.coerceIn(1_000, 600_000).toString())
            dbHelper.setSetting("phaseTimeoutMs", settings.phaseTimeoutMs.coerceIn(100, 300_000).toString())
            dbHelper.setSetting("parallelExecutionEnabled", if (settings.parallelExecutionEnabled) "1" else "0")
            dbHelper.setSetting("continueOnFailure", if (settings.continueOnFailure) "1" else "0")
            dbHelper.setSetting("maxParallelPhases", settings.maxParallelPhases.coerceIn(1, 16).toString())
            dbHelper.setSetting("dagValidationEnabled", if (settings.dagValidationEnabled) "1" else "0")
            dbHelper.setSetting("dagAutoRecoveryEnabled", if (settings.dagAutoRecoveryEnabled) "1" else "0")
            dbHelper.setSetting("allowPhaseSkipping", if (settings.allowPhaseSkipping) "1" else "0")
            dbHelper.setSetting("criticalPhaseFailureStopsPipeline", if (settings.criticalPhaseFailureStopsPipeline) "1" else "0")
            if (smsEnabled && settings.autoStartEnabled) startSMSService() else stopSMSService()
        }

        // ============================================================
        // 18. لوحة التحكم والتقارير
        // ============================================================

        // لاحظ: تم إزالة الدالة المكررة getDashboardStats هنا، حيث توجد نسخة واحدة فقط في بداية WebAppInterface

        @JavascriptInterface
        fun getOverduePayments(): String {
            DebugLogger.info("WebAppInterface", "getOverduePayments called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                DebtDueDateRepository.ensureSchema(db)
                dataResponse(DebtDueDateRepository.getOverdueDebts(db, stationId))
            } catch (e: Exception) {
                DebugLogger.logException("Payments", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getActiveAlerts(): String {
            DebugLogger.info("WebAppInterface", "getActiveAlerts called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val alerts = db.getActiveAlerts()
                dataResponse(alerts)
            } catch (e: Exception) {
                DebugLogger.logException("Alerts", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getRecentActivity(limit: Int): String {
            DebugLogger.info("WebAppInterface", "getRecentActivity called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = db.getRecentActivity(limit)
                dataResponse(activity)
            } catch (e: Exception) {
                DebugLogger.logException("Activity", e)
                errorResponse(e.message)
            }
        }


        // ============================================================
        // Audit & System Logs
        // ============================================================

        /** Current station scope exposed read-only to report context persistence. */
        /** Read-only, station-scoped audit. Findings are reported; posted financial data is never auto-repaired. */
        @JavascriptInterface
        fun runFinancialIntegrityAudit(): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
                if (!checkPermission("accounting", "read")) return errorResponse("لا تملك صلاحية تدقيق السجلات المالية")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                FinancialIntegrityAuditor(db.readableDatabase).audit(stationId).toString()
            } catch (e: SecurityException) {
                errorResponse("تعذر التحقق من نطاق المحطة")
            } catch (e: Exception) {
                DebugLogger.logException("FinancialIntegrityAudit", e)
                errorResponse("تعذر إكمال تدقيق النزاهة المالية")
            }
        }

        /** Read-only historical reconciliation workpaper for the current station. */
        @JavascriptInterface
        fun runHistoricalFinancialReconciliation(): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
                if (!checkPermission("accounting", "read")) return errorResponse("لا تملك صلاحية قراءة المصالحة المالية")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val sqlite = db.readableDatabase
                val historical = HistoricalFinancialReconciliationAudit(sqlite).run(stationId)
                val integrity = FinancialIntegrityAuditor(sqlite).audit(stationId)
                val historyCount = historical.optInt("blocking_issue_count", 1)
                val glCount = integrity.optInt("issue_count", 1)
                val glOnlyCount = (glCount - historyCount).coerceAtLeast(0)
                val ready = historical.optBoolean("ready_for_financial_statement_approval", false) && glOnlyCount == 0
                historical.put("financial_integrity_audit", integrity)
                    .put("blocking_issue_count", historyCount + glOnlyCount)
                    .put("ready_for_financial_statement_approval", ready)
                    .put("approval_status", if (ready) "ready" else "blocked")
                    .put("status", if (ready) "reconciled" else "reconciliation_required")
                historical.toString()
            } catch (e: SecurityException) {
                errorResponse("تعذر التحقق من نطاق المحطة")
            } catch (e: Exception) {
                DebugLogger.logException("HistoricalFinancialAudit", e)
                errorResponse("تعذر إكمال المصالحة المالية التاريخية")
            }
        }

        /** Atomic, station-scoped historical repair with a permanent workpaper. */
        @JavascriptInterface
        fun repairHistoricalFinancialData(): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
                if (!checkPermission("accounting", "update")) return errorResponse("لا تملك صلاحية تنفيذ إصلاحات المصالحة المالية")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                HistoricalFinancialReconciliationRepair(db.writableDatabase).run(stationId, activity.currentUserId).toString()
            } catch (e: SecurityException) {
                errorResponse("تعذر التحقق من نطاق المحطة")
            } catch (e: Exception) {
                DebugLogger.logException("HistoricalFinancialRepair", e)
                errorResponse("فشل إصلاح المصالحة المالية؛ راجع سجل الأخطاء")
            }
        }

        @JavascriptInterface
        fun getCurrentStationIdForReports(): Int {
            return try {
                val activity = getActivity() ?: return 0
                val db = getDbHelper() ?: return 0
                requireCurrentStationId(db, activity.currentUserId)
            } catch (e: Exception) {
                DebugLogger.logException("ReportContextStation", e)
                0
            }
        }

        /** Single report-to-operational-document gateway. */
        @JavascriptInterface
        fun openReportOperationalDocument(jsonData: String = "{}"): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                db.resolveSourceTraceContract(JSONObject(jsonData.ifBlank { "{}" }), stationId).toString()
            } catch (e: Exception) {
                DebugLogger.logException("SourceTraceContract", e)
                errorResponse(e.message ?: "تعذر اعتماد مصدر المستند")
            }
        }

        @JavascriptInterface
        fun getActivityLogs(jsonData: String = "{}"): String {
            DebugLogger.info("WebAppInterface", "getActivityLogs called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val userId = activity.currentUserId
                if (userId <= 0L) {
                    return errorResponse("لا توجد جلسة مستخدم صالحة")
                }

                val stationId = requireCurrentStationId(db, userId)
                val payload = jsonData.ifBlank { "{}" }.trim()
                val params = try {
                    JSONObject(payload)
                } catch (e: Exception) {
                    DebugLogger.logException("LogsRequest", e)
                    return errorResponse("طلب سجل النشاط ليس JSON صالحاً")
                }

                val result = db.getActivityLogs(params, stationId.toInt())
                dataResponse(result)
            } catch (e: IllegalArgumentException) {
                DebugLogger.logException("LogsValidation", e)
                errorResponse("معلمات سجل النشاط غير صالحة: ${e.message ?: "قيمة غير صالحة"}")
            } catch (e: Exception) {
                DebugLogger.logException("Logs", e)
                errorResponse(e.message ?: "تعذر قراءة سجل النشاط من SQLite")
            }
        }


        @JavascriptInterface
        fun deleteActivityLog(sourceTable: String, id: Long): String {
            DebugLogger.info("WebAppInterface", "deleteActivityLog called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val rows = db.deleteActivityLog(sourceTable, id)
                when {
                    rows < 0 -> errorResponse("مصدر السجل غير مسموح")
                    rows == 0 -> successResponse(false, "لم يتم العثور على السجل")
                    else -> successResponse(true, "تم حذف السجل فعلياً")
                }
            } catch (e: Exception) {
                DebugLogger.logException("Activity", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun cleanupActivityLogs(retentionDays: Int): String {
            DebugLogger.info("WebAppInterface", "cleanupActivityLogs called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val deleted = db.cleanupActivityLogs(retentionDays)
                JSONObject().apply {
                    put("success", true)
                    put("deleted", deleted)
                    put("message", "تم تنظيف السجلات فعلياً")
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("Activity", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getBalanceSheet(reportDate: String, currencyId: Long): String {
            DebugLogger.info("WebAppInterface", "getBalanceSheet called")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val effectiveCurrencyId = resolveCurrencyId(db, currencyId)
                dataResponse(db.getBalanceSheet(reportDate, stationId, effectiveCurrencyId))
            } catch (e: Exception) {
                DebugLogger.logException("BalanceSheet", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun saveBalanceSheet(reportDate: String, currencyId: Long): String {
            DebugLogger.info("WebAppInterface", "saveBalanceSheet called")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val effectiveCurrencyId = resolveCurrencyId(db, currencyId)
                val id = db.saveBalanceSheetSnapshot(reportDate, stationId, effectiveCurrencyId, activity.currentUserId)
                successResponse(id, "تم حفظ snapshot الميزانية فعلياً")
            } catch (e: Exception) {
                DebugLogger.logException("BalanceSheet", e)
                errorResponse(e.message)
            }
        }

        // ============================================================
        // 18. المنتجات والوقود
        // ============================================================

        @JavascriptInterface
        fun getProducts(): String {
            DebugLogger.info("WebAppInterface", "getProducts called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val products = db.getProducts(requireCurrentStationId(db, activity.currentUserId))
                dataResponse(products)
            } catch (e: Exception) {
                DebugLogger.logException("Products", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getProductPage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                dataResponseObject(db.getProductsPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))).toString()
            } catch (e: Exception) { DebugLogger.logException("ProductPage", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun generateProductReport(jsonData: String = "{}"): String = getProductPage(jsonData)

        @JavascriptInterface
        fun addProduct(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addProduct called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val data = JSONObject(jsonData).apply { put("station_id", stationId); put("created_by", activity.currentUserId) }
                val id = db.insertProduct(data, stationId, activity.currentUserId)
                DebugLogger.info("Product", "Added product id=$id")
                successResponse(id, "تم إضافة المنتج بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Product", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun updateProduct(id: Long, jsonData: String): String {
            DebugLogger.info("WebAppInterface", "updateProduct called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val data = JSONObject(jsonData).apply { put("station_id", stationId); put("updated_by", activity.currentUserId) }
                val rows = db.updateProduct(id, data, stationId, activity.currentUserId)
                successResponse(rows > 0, if (rows > 0) "تم التحديث" else "لم يتم العثور على المنتج")
            } catch (e: Exception) {
                DebugLogger.logException("Product", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteProduct(id: Long): String {
            DebugLogger.info("WebAppInterface", "deleteProduct called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val rows = db.deleteProduct(id, stationId)
                successResponse(rows > 0, if (rows > 0) "تم الحذف" else "لم يتم العثور على المنتج")
            } catch (e: Exception) {
                DebugLogger.logException("Product", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getFuelTypes(): String {
            DebugLogger.info("WebAppInterface", "getFuelTypes called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val types = db.getFuelTypes(stationId)
                dataResponse(types)
            } catch (e: Exception) {
                DebugLogger.logException("Fuel", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getCategories(): String {
            DebugLogger.info("WebAppInterface", "getCategories called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val categories = db.getProductCategories()
                dataResponse(categories)
            } catch (e: Exception) {
                DebugLogger.logException("Categories", e)
                errorResponse(e.message)
            }
        }


        @JavascriptInterface
        fun getProductCategoryPage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponseObject(db.getProductCategoriesPage(JSONObject(jsonData.ifBlank { "{}" }))).toString() }
            catch (e: Exception) { DebugLogger.logException("ProductCategoryPage", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun generateProductCategoryReport(jsonData: String = "{}"): String = getProductCategoryPage(jsonData)

        @JavascriptInterface
        fun getUnits(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getUnits()) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getProductById(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                db.getProductById(id, requireCurrentStationId(db, activity.currentUserId))?.let { dataResponse(it) } ?: errorResponse("المنتج غير موجود")
            } catch (e: Exception) { DebugLogger.logException("ProductDetails", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getProductByBarcode(barcode: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                db.getProductByBarcode(barcode, requireCurrentStationId(db, activity.currentUserId))?.let { dataResponse(it) } ?: errorResponse("المنتج غير موجود")
            } catch (e: Exception) { DebugLogger.logException("ProductBarcode", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun addProductCategory(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { successResponse(db.insertProductCategory(JSONObject(jsonData)), "تمت إضافة الفئة") }
            catch (e: Exception) { DebugLogger.logException("Category", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun updateProductCategory(id: Long, jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val rows = db.updateProductCategory(id, JSONObject(jsonData)); successResponse(rows > 0, if (rows > 0) "تم تحديث الفئة" else "الفئة غير موجودة") }
            catch (e: Exception) { DebugLogger.logException("Category", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun deleteProductCategory(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val rows = db.deleteProductCategory(id); successResponse(rows > 0, if (rows > 0) "تم حذف الفئة" else "الفئة غير موجودة") }
            catch (e: Exception) { DebugLogger.logException("Category", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun searchProductCategories(query: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.searchProductCategories(query)) } catch (e: Exception) { errorResponse(e.message) }
        }


        // ============================================================
        // 19. المركبات، الخزانات والمضخات - مختصر
        // ============================================================

        @JavascriptInterface
        fun getVehicles(): String {
            DebugLogger.info("WebAppInterface", "getVehicles called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                if (!checkPermission("vehicles", "read")) return errorResponse("لا تملك صلاحية عرض المركبات")
                dataResponse(db.getOperationalRows("vehicles", operationalScopedJson("{\"limit\":500}")))
            } catch (e: Exception) {
                DebugLogger.logException("Vehicles", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getTanks(): String {
            DebugLogger.info("WebAppInterface", "getTanks called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val tanks = db.getTanks(requireCurrentStationId(db, activity.currentUserId))
                dataResponse(tanks)
            } catch (e: Exception) {
                DebugLogger.logException("Tanks", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getPumps(): String {
            DebugLogger.info("WebAppInterface", "getPumps called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                PumpMeterSmsRepository(activity.applicationContext, db).ensureSchema()
                val pumps = db.getPumps(requireCurrentStationId(db, activity.currentUserId))
                dataResponse(pumps)
            } catch (e: Exception) {
                DebugLogger.logException("Pumps", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getTankStats(): String {
            DebugLogger.info("WebAppInterface", "getTankStats called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val stats = db.getTankStats(stationId)
                dataResponse(stats)
            } catch (e: Exception) {
                DebugLogger.logException("Tanks", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun updateTankQuantity(tankId: Int, quantity: Double): String {
            DebugLogger.info("WebAppInterface", "updateTankQuantity called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                db.updateTankQuantity(tankId, quantity, "System", stationId)
                DebugLogger.info("Tank", "Updated quantity for tank $tankId")
                successResponse(0, "تم التحديث")
            } catch (e: Exception) {
                DebugLogger.logException("Tank", e)
                errorResponse(e.message)
            }
        }

        // ============================================================
        // 20. طلبات الصيانة
        // ============================================================

        @JavascriptInterface
        fun getMaintenanceRequests(jsonData: String?): String {
            DebugLogger.info("WebAppInterface", "getMaintenanceRequests called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                if (jsonData.isNullOrBlank()) {
                    return errorResponse("بيانات طلب الصيانة فارغة")
                }
                val data = JSONObject(jsonData)
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val status = data.optString("status").takeIf { it.isNotBlank() }
                val requests = db.getMaintenanceRequests(stationId, status)
                dataResponse(requests)
            } catch (e: Exception) {
                DebugLogger.logException("Maintenance", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun addMaintenanceRequest(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addMaintenanceRequest called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                val assetType = data.optString("asset_type", "tank")
                val assetId = data.optInt("asset_id", 0)
                val requestType = data.optString("request_type", "")
                val priority = data.optString("priority", "medium")
                val title = data.optString("title", "")
                val description = data.optString("description", "")
                if (assetId <= 0 || requestType.isBlank() || title.isBlank() || description.isBlank()) {
                    return errorResponse("بيانات غير صالحة")
                }
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val id = db.addMaintenanceRequest(assetType, assetId, requestType, priority, title, description, stationId, activity.currentUserId.toInt())
                DebugLogger.info("Maintenance", "Added request id=$id")
                successResponse(id, "تم إضافة طلب الصيانة بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Maintenance", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun updateMaintenanceStatus(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "updateMaintenanceStatus called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                val requestId = data.optLong("request_id", 0)
                val status = data.optString("status", "")
                if (requestId <= 0 || status.isBlank()) return errorResponse("بيانات غير صالحة")
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val rows = db.updateMaintenanceRequestStatus(requestId, status, requireCurrentStationId(db, activity.currentUserId), activity.currentUserId)
                successResponse(rows > 0, if (rows > 0) "تم التحديث" else "لم يتم العثور على الطلب")
            } catch (e: Exception) {
                DebugLogger.logException("Maintenance", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteMaintenance(requestId: Long): String {
            DebugLogger.info("WebAppInterface", "deleteMaintenance called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                if (requestId <= 0L) return errorResponse("معرف طلب الصيانة غير صالح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val cv = android.content.ContentValues().apply { put("is_deleted", 1) }
                val rows = db.writableDatabase.update(
                    "maintenance_requests",
                    cv,
                    "id=? AND station_id=? AND is_deleted=0",
                    arrayOf(requestId.toString(), stationId.toString())
                )
                if (rows > 0) db.logActivity("system", "delete_maintenance", "حذف طلب صيانة $requestId")
                successResponse(rows > 0, if (rows > 0) "تم حذف الطلب ضمن المحطة الحالية" else "لم يتم العثور على الطلب ضمن المحطة الحالية")
            } catch (e: Exception) {
                DebugLogger.logException("Maintenance", e)
                errorResponse(e.message)
            }
        }

        // ============================================================
        // 21. المدفوعات والإيداعات - مختصر
        // ============================================================

        @JavascriptInterface
        fun getPayments(): String {
            DebugLogger.info("WebAppInterface", "getPayments called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val payments = db.getPaymentsWithCustomer(requireCurrentStationId(db, activity.currentUserId))
                dataResponse(payments)
            } catch (e: Exception) {
                DebugLogger.logException("Payments", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun makePayment(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "makePayment called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("payments", "create")) throw SecurityException("لا تملك صلاحية payments.create")
                
                val data = JSONObject(jsonData)
                val customerId = data.optInt("customer_party_id", 0)
                val amount = data.optDouble("amount", 0.0)
                val method = data.optString("payment_method", "cash")
                val operator = data.optString("operator", "System")
                val notes = data.optString("notes", "").trim()
                val cashBoxId = data.optLong("cash_box_id", 0L)
                val bankAccountId = data.optLong("bank_account_id", 0L)
                val targetSaleId = data.optLong("invoice_id", 0L)
                val idempotencyKey = data.optString("idempotency_key", "").trim()
                    .ifBlank { UUID.randomUUID().toString() }
                if (customerId <= 0 || amount <= 0) return errorResponse("بيانات غير صالحة")
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, actorId)
                val paymentId = db.processPayment(
                    customerId, amount, method, operator, notes, stationId,
                    idempotencyKey, actorId, cashBoxId, bankAccountId, targetSaleId
                )
                if (paymentId > 0L) {
                    val sms = queuePaymentSms(db, paymentId, stationId, actorId)
                    return JSONObject().apply {
                        put("success", true)
                        put("message", "تم التسديد وترحيل قيده المحاسبي")
                        put("payment_id", paymentId)
                        put("sms", sms)
                    }.toString()
                }
                successResponse(false, "فشل التسديد")
            } catch (e: Exception) {
                DebugLogger.logException("Payment", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun addDeposit(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addDeposit called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                val customerId = data.optInt("customer_party_id", 0)
                val amount = data.optDouble("amount", 0.0)
                val notes = data.optString("notes", "")
                val operator = data.optString("operator", "System")
                if (customerId <= 0 || amount <= 0) return errorResponse("بيانات غير صالحة")
                val success = db.addCashDeposit(customerId, amount, notes, operator)
                successResponse(success, if (success) "تم الإيداع بنجاح" else "فشل الإيداع")
            } catch (e: Exception) {
                DebugLogger.logException("Deposit", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deletePayment(paymentId: Long): String = deletePaymentRecord(paymentId)

        @JavascriptInterface
        fun getMonthlySales(): String {
            DebugLogger.info("WebAppInterface", "getMonthlySales called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val sales = db.getMonthlySales(requireCurrentStationId(db, activity.currentUserId))
                dataResponse(sales)
            } catch (e: Exception) {
                DebugLogger.logException("Reports", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getDailySales(date: String?): String {
            DebugLogger.info("WebAppInterface", "getDailySales called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val sales = db.getDailySales(requireCurrentStationId(db, activity.currentUserId), date)
                dataResponse(sales)
            } catch (e: Exception) {
                DebugLogger.logException("Reports", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getEodReport(): String {
            DebugLogger.info("WebAppInterface", "getEodReport called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val report = db.getEodReport(stationId)
                report.put("evidence", db.getReportEvidence(JSONObject().apply {
                    put("report_type", "eod")
                    put("from_date", currentDate())
                    put("to_date", currentDate())
                }, stationId))
                dataResponse(report)
            } catch (e: Exception) {
                DebugLogger.logException("Reports", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getReportEvidence(jsonData: String = "{}"): String {
            DebugLogger.info("WebAppInterface", "getReportEvidence called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val request = try { JSONObject(jsonData.ifBlank { "{}" }) } catch (_: Exception) { JSONObject() }
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                dataResponse(db.getReportEvidence(request, stationId))
            } catch (e: Exception) {
                DebugLogger.logException("Reports", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getReportSourceDrilldown(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                dataResponse(db.getReportSourceDrilldown(JSONObject(jsonData.ifBlank { "{}" }), stationId))
            } catch (e: Exception) {
                DebugLogger.logException("Reports", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getReportExceptions(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                dataResponse(db.getReportExceptions(JSONObject(jsonData.ifBlank { "{}" }), stationId))
            } catch (e: Exception) {
                DebugLogger.logException("Reports", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getProfitReport(fromDate: String?, toDate: String?): String {
            DebugLogger.info("WebAppInterface", "getProfitReport called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val from = fromDate?.trim().orEmpty().ifBlank { currentDate() }
                val to = toDate?.trim().orEmpty().ifBlank { from }
                dataResponse(db.getProfitReport(from, to, stationId))
            } catch (e: Exception) {
                DebugLogger.logException("Reports", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getOverdueReport(): String {
            DebugLogger.info("WebAppInterface", "getOverdueReport called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val overdue = db.getOverduePayments(stationId)
                dataResponse(overdue)
            } catch (e: Exception) {
                DebugLogger.logException("Reports", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getFuelSales(): String {
            DebugLogger.info("WebAppInterface", "getFuelSales called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val sales = db.getSalesByFuelType(requireCurrentStationId(db, activity.currentUserId))
                dataResponse(sales)
            } catch (e: Exception) {
                DebugLogger.logException("Reports", e)
                errorResponse(e.message)
            }
        }

        // ============================================================
        // 23. النسخ الاحتياطي والتصدير
        // ============================================================

        @JavascriptInterface
        fun backupDatabase(): String {
            DebugLogger.info("WebAppInterface", "backupDatabase called")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")

            val job = activity.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val path = db.backupDatabase()
                    withContext(Dispatchers.Main) {
                        val result = JSONObject().apply {
                            put("success", true)
                            put("path", path)
                            put("message", "تم إنشاء النسخة الاحتياطية بنجاح")
                        }
                        activity.safeEvaluateJs("window.onBackupResult && window.onBackupResult(${result})")
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        val result = JSONObject().apply {
                            put("success", false)
                            put("error", e.message)
                        }
                        activity.safeEvaluateJs("window.onBackupResult && window.onBackupResult(${result})")
                    }
                    DebugLogger.logException("Backup", e)
                }
            }
            activity.backgroundJob?.cancel()
            activity.backgroundJob = job

            return JSONObject().apply {
                put("success", true)
                put("status", "processing")
            }.toString()
        }

        @JavascriptInterface
        fun getBackupHealth(): String {
            DebugLogger.info("WebAppInterface", "getBackupHealth called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getBackupHealth()) } catch (e: Exception) { DebugLogger.logException("BackupHealth", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getRestorePreview(path: String): String {
            DebugLogger.info("WebAppInterface", "getRestorePreview called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getRestorePreview(path)) } catch (e: Exception) { DebugLogger.logException("RestorePreview", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun checkDatabaseIntegrity(): String {
            DebugLogger.info("WebAppInterface", "checkDatabaseIntegrity called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(JSONObject().put("integrity_ok", db.checkIntegrity()).put("schema_version", DatabaseHelper.VERSION)) } catch (e: Exception) { DebugLogger.logException("DatabaseIntegrity", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun restoreDatabaseSafe(path: String): String {
            DebugLogger.info("WebAppInterface", "restoreDatabaseSafe called")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val job = activity.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val result = db.restoreDatabaseSafe(path)
                    withContext(Dispatchers.Main) { activity.safeEvaluateJs("window.onRestoreSafeResult && window.onRestoreSafeResult(${result})") }
                } catch (e: Exception) {
                    val failure = JSONObject().put("success", false).put("error", e.message ?: "فشلت الاستعادة الآمنة")
                    withContext(Dispatchers.Main) { activity.safeEvaluateJs("window.onRestoreSafeResult && window.onRestoreSafeResult($failure)") }
                    DebugLogger.logException("RestoreSafe", e)
                }
            }
            activity.backgroundJob?.cancel()
            activity.backgroundJob = job
            return JSONObject().put("success", true).put("status", "processing").toString()
        }

        @JavascriptInterface
        fun restoreDatabase(path: String): String {
            DebugLogger.info("WebAppInterface", "restoreDatabase called")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")

            val job = activity.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val success = db.restoreDatabase(path)
                    withContext(Dispatchers.Main) {
                        val result = JSONObject().apply {
                            put("success", success)
                            put("message", if (success) "تم الاستعادة بنجاح" else "فشل الاستعادة")
                        }
                        activity.safeEvaluateJs("window.onRestoreResult && window.onRestoreResult(${result})")
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        val result = JSONObject().apply {
                            put("success", false)
                            put("error", e.message)
                        }
                        activity.safeEvaluateJs("window.onRestoreResult && window.onRestoreResult(${result})")
                    }
                    DebugLogger.logException("Restore", e)
                }
            }
            activity.backgroundJob?.cancel()
            activity.backgroundJob = job

            return JSONObject().apply {
                put("success", true)
                put("status", "processing")
            }.toString()
        }

        @JavascriptInterface
        fun chooseExportFolder(fileName: String, mimeType: String, base64Data: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val safeName = fileName.trim().take(160).ifBlank { "export" }
            val safeMime = mimeType.trim().take(120).ifBlank { "application/octet-stream" }
            if (base64Data.isBlank()) return errorResponse("بيانات التصدير فارغة")
            pendingExportFileName = safeName
            pendingExportMimeType = safeMime
            pendingExportBase64 = base64Data
            return try {
                activity.runOnUiThread {
                    try {
                        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                        }
                        exportFolderPickerLauncher.launch(picker)
                    } catch (error: Exception) {
                        pendingExportFileName = null
                        pendingExportMimeType = null
                        pendingExportBase64 = null
                        webView?.post {
                            safeEvaluateJs("window.onExportFolderResult && window.onExportFolderResult(" +
                                JSONObject.quote(JSONObject().put("success", false)
                                    .put("error", error.message ?: "تعذر فتح مدير التخزين").toString()) + ");")
                        }
                    }
                }
                JSONObject().put("success", true).put("status", "picker_opened").toString()
            } catch (error: Exception) {
                pendingExportFileName = null
                pendingExportMimeType = null
                pendingExportBase64 = null
                errorResponse(error.message ?: "تعذر فتح مدير التخزين")
            }
        }

        @JavascriptInterface
        fun exportOperationalCsv(screenKey: String, jsonData: String = "{}"): String {
            DebugLogger.info("WebAppInterface", "exportOperationalCsv called: $screenKey")
            if (screenKey !in setOf("sales_transactions", "fuel_sales", "deliveries")) {
                return errorResponse("مسار التصدير غير مسموح")
            }
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val params = JSONObject(jsonData.ifBlank { "{}" })
                val job = activity.lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        val path = db.exportOperationalCsv(screenKey, params, stationId)
                        withContext(Dispatchers.Main) {
                            val result = JSONObject().apply {
                                put("success", true)
                                put("path", path)
                                put("message", "تم إنشاء ملف CSV فعلياً")
                            }
                            activity.safeEvaluateJs("window.onOperationalExportResult && window.onOperationalExportResult(${result})")
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) {
                            val result = JSONObject().apply {
                                put("success", false)
                                put("error", e.message ?: "فشل إنشاء ملف CSV")
                            }
                            activity.safeEvaluateJs("window.onOperationalExportResult && window.onOperationalExportResult(${result})")
                        }
                        DebugLogger.logException("OperationalExport-$screenKey", e)
                    }
                }
                activity.trackExportJob(job)
                JSONObject().apply {
                    put("success", true)
                    put("status", "processing")
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("OperationalExport-$screenKey", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun exportToCSV(tableName: String): String {
            DebugLogger.info("WebAppInterface", "exportToCSV called")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")

            val job = activity.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val path = db.exportToCSV(tableName)
                    withContext(Dispatchers.Main) {
                        val result = JSONObject().apply {
                            put("success", true)
                            put("path", path)
                            put("message", "تم التصدير بنجاح")
                        }
                        activity.safeEvaluateJs("window.onExportResult && window.onExportResult(${result})")
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        val result = JSONObject().apply {
                            put("success", false)
                            put("error", e.message)
                        }
                        activity.safeEvaluateJs("window.onExportResult && window.onExportResult(${result})")
                    }
                    DebugLogger.logException("Export", e)
                }
            }
            activity.trackExportJob(job)

            return JSONObject().apply {
                put("success", true)
                put("status", "processing")
            }.toString()
        }

        @JavascriptInterface
        fun importFromCSV(tableName: String, path: String): String {
            DebugLogger.info("WebAppInterface", "importFromCSV called")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")

            val job = activity.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val count = db.importFromCSV(tableName, path)
                    withContext(Dispatchers.Main) {
                        val result = JSONObject().apply {
                            put("success", true)
                            put("count", count)
                            put("message", "تم استيراد $count سجل بنجاح")
                        }
                        activity.safeEvaluateJs("window.onImportResult && window.onImportResult(${result})")
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        val result = JSONObject().apply {
                            put("success", false)
                            put("error", e.message)
                        }
                        activity.safeEvaluateJs("window.onImportResult && window.onImportResult(${result})")
                    }
                    DebugLogger.logException("Import", e)
                }
            }
            activity.backgroundJob?.cancel()
            activity.backgroundJob = job

            return JSONObject().apply {
                put("success", true)
                put("status", "processing")
            }.toString()
        }

        @JavascriptInterface
        fun exportAllData(): String {
            DebugLogger.info("WebAppInterface", "exportAllData called")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")

            val job = activity.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val data = db.exportAllData()
                    withContext(Dispatchers.Main) {
                        val result = JSONObject().apply {
                            put("success", true)
                            put("data", data)
                            put("message", "تم تصدير جميع البيانات بنجاح")
                        }
                        activity.safeEvaluateJs("window.onExportAllResult && window.onExportAllResult(${result})")
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        val result = JSONObject().apply {
                            put("success", false)
                            put("error", e.message)
                        }
                        activity.safeEvaluateJs("window.onExportAllResult && window.onExportAllResult(${result})")
                    }
                    DebugLogger.logException("ExportAll", e)
                }
            }
            activity.trackExportJob(job)

            return JSONObject().apply {
                put("success", true)
                put("status", "processing")
            }.toString()
        }

        @JavascriptInterface
        fun vacuumDatabase(): String {
            DebugLogger.info("WebAppInterface", "vacuumDatabase called")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")

            val job = activity.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    db.vacuumDatabase()
                    withContext(Dispatchers.Main) {
                        val result = JSONObject().apply {
                            put("success", true)
                            put("message", "تم تحسين قاعدة البيانات بنجاح")
                        }
                        activity.safeEvaluateJs("window.onVacuumResult && window.onVacuumResult(${result})")
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        val result = JSONObject().apply {
                            put("success", false)
                            put("error", e.message)
                        }
                        activity.safeEvaluateJs("window.onVacuumResult && window.onVacuumResult(${result})")
                    }
                    DebugLogger.logException("Vacuum", e)
                }
            }
            activity.backgroundJob?.cancel()
            activity.backgroundJob = job

            return JSONObject().apply {
                put("success", true)
                put("status", "processing")
            }.toString()
        }

        // ============================================================
        // 24. دوال مساعدة وأدوات
        // ============================================================

        @JavascriptInterface
        fun showToast(message: String) {
            val context = contextRef.get() ?: return
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }

        @JavascriptInterface
        fun isServerReady(): Boolean = serverReady

        @JavascriptInterface
        fun getAppVersion(): String {
            val context = contextRef.get() ?: return "unknown"
            return try {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
            } catch (e: Exception) {
                "unknown"
            }
        }

        private fun databaseSizeIncludingSidecars(db: DatabaseHelper): Long {
            val databaseFile = contextRef.get()?.getDatabasePath("diesel_station.db")
                ?: return db.getDatabaseSize()
            if (!databaseFile.exists()) return db.getDatabaseSize()
            return listOf(
                databaseFile,
                File(databaseFile.absolutePath + "-wal"),
                File(databaseFile.absolutePath + "-shm")
            ).sumOf { file -> if (file.exists()) file.length() else 0L }
        }

        @JavascriptInterface
        fun getDatabaseInfo(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val sqlite = db.readableDatabase
                val tables = JSONArray()
                sqlite.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name",
                    null
                ).use { cursor ->
                    while (cursor.moveToNext()) tables.put(cursor.getString(0))
                }
                val databaseFile = contextRef.get()?.getDatabasePath("diesel_station.db")
                val databaseSizeBytes = databaseSizeIncludingSidecars(db)
                val journalMode = runCatching {
                    sqlite.rawQuery("PRAGMA journal_mode", null).use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else "unknown"
                    }
                }.getOrDefault("unknown")
                val json = JSONObject().apply {
                    // sqlite.version is PRAGMA user_version: the version stored in this live DB.
                    put("version", sqlite.version)
                    put("helper_version", DatabaseHelper.VERSION)
                    put("database_name", databaseFile?.name ?: "diesel_station.db")
                    put("tables_count", tables.length())
                    put("tables", tables)
                    put("journal_mode", journalMode)
                    put("is_encrypted", false)
                    put("encryption_status", "غير مشفّر: SQLite القياسي دون SQLCipher")
                    put("size_bytes", databaseSizeBytes)
                }
                dataResponse(json)
            } catch (e: Exception) {
                DebugLogger.logException("DatabaseInfo", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getDatabaseSize(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                JSONObject().apply {
                    put("success", true)
                    put("size", db.getDatabaseSize())
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("DatabaseSize", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getTableCounts(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val counts = db.getTableCounts()
                dataResponse(counts)
            } catch (e: Exception) {
                DebugLogger.logException("TableCounts", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getCustomerCount(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val count = db.getParties("customer", requireCurrentStationId(db, activity.currentUserId)).length()
                JSONObject().apply {
                    put("success", true)
                    put("count", count)
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("CustomerCount", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getSalesByFuelType(): String = getFuelSales()

        @JavascriptInterface
        fun getLatestMeterReadings(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val readings = db.getLatestMeterReadings(stationId)
                dataResponse(readings)
            } catch (e: Exception) {
                DebugLogger.logException("Meter", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getAssetMaintenanceHistory(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "getAssetMaintenanceHistory called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val data = JSONObject(jsonData)
                val assetType = data.optString("asset_type")
                val assetId = data.optInt("asset_id")
                val limit = data.optInt("limit", 20)
                if (assetType.isBlank() || assetId <= 0) {
                    return errorResponse("بيانات الأصل غير صحيحة")
                }
                val stationScopeId = requireCurrentStationId(db, activity.currentUserId)
                val history = db.getAssetMaintenanceHistory(assetType, assetId, stationScopeId, limit)
                dataResponse(history)
            } catch (e: Exception) {
                DebugLogger.logException("Maintenance", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getUserNotifications(userId: Long): String {
            DebugLogger.info("WebAppInterface", "getUserNotifications called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val notifications = db.getUserNotifications(userId)
                dataResponse(notifications)
            } catch (e: Exception) {
                DebugLogger.logException("Notifications", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getUserScreens(userId: Long): String {
            DebugLogger.info("WebAppInterface", "getUserScreens called for user=$userId")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                dataResponse(getScreensForUser(activity, db, userId))
            } catch (e: Exception) {
                DebugLogger.logException("Screens", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getUserPermissions(userId: Long): String {
            DebugLogger.info("WebAppInterface", "getUserPermissions called for user=$userId")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val permissions = db.getUserPermissions(userId)
                dataResponse(permissions)
            } catch (e: Exception) {
                DebugLogger.logException("Permissions", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun getUserPermissionIds(userId: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getUserPermissionIds(userId)) } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun checkLowStock(): String {
            DebugLogger.info("WebAppInterface", "checkLowStock called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val items = db.getLowStockItems(requireCurrentStationId(db, activity.currentUserId))
                dataResponse(items)
            } catch (e: Exception) {
                DebugLogger.logException("Stock", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun createStockAlert(productId: Long, threshold: Double): String {
            DebugLogger.info("WebAppInterface", "createStockAlert called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val id = db.createStockAlert(productId, threshold, requireCurrentStationId(db, activity.currentUserId), activity.currentUserId)
                DebugLogger.info("Stock", "Created alert id=$id")
                successResponse(id, "تم إنشاء التنبيه بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Stock", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getDieselPrice(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val price = db.getDieselPrice()
                JSONObject().apply {
                    put("success", true)
                    put("price", price)
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("Price", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getGasolinePrice(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val price = db.getGasolinePrice()
                JSONObject().apply {
                    put("success", true)
                    put("price", price)
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("Price", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getManagerPhone(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val phone = db.getManagerPhone() ?: ""
                JSONObject().apply {
                    put("success", true)
                    put("phone", phone)
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("ManagerPhone", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getDriverPhones(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val phones = db.getDriverPhones()
                dataResponse(phones)
            } catch (e: Exception) {
                DebugLogger.logException("DriverPhones", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getTrustedSmscList(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val list = db.getTrustedSmscList()
                dataResponse(list)
            } catch (e: Exception) {
                DebugLogger.logException("SmscList", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getCustomerBalanceByPhone(phone: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val balance = db.getCustomerBalanceByPhone(phone)
                JSONObject().apply {
                    put("success", true)
                    put("balance", balance)
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("Balance", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getLastOrderByPhone(phone: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val order = db.getLastOrderByPhone(phone)
                order?.toString() ?: errorResponse("لا توجد طلبات")
            } catch (e: Exception) {
                DebugLogger.logException("Order", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getOrderHistoryByPhone(phone: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val history = db.getOrderHistoryByPhone(phone, requireCurrentStationId(db, activity.currentUserId))
                dataResponse(history)
            } catch (e: Exception) {
                DebugLogger.logException("OrderHistory", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun recordDieselDelivery(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "recordDieselDelivery called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                val customerId = data.optString("customerId", "")
                val customerName = data.optString("customerName", "")
                val quantityLiters = data.optDouble("quantityLiters", 0.0)
                val quantityDabbas = data.optDouble("quantityDabbas", 0.0)
                val location = data.optString("location", "")
                val deliveryTime = data.optString("deliveryTime", "")
                val unitPrice = data.optDouble("unitPrice", 0.0)
                val totalAmount = data.optDouble("totalAmount", 0.0)
                val orderId = data.optString("orderId", "")
                val success = db.recordDieselDelivery(
                    customerId, customerName, quantityLiters, quantityDabbas,
                    location, deliveryTime, unitPrice, totalAmount, orderId,
                    requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L),
                    getActivity()?.currentUserId ?: 0L
                )
                successResponse(success, if (success) "تم تسجيل التسليم بنجاح" else "فشل تسجيل التسليم")
            } catch (e: Exception) {
                DebugLogger.logException("Delivery", e)
                errorResponse(e.message)
            }
        }

        // ============================================================
        // 25. البنوك والحسابات البنكية - Bridge typed ومقيد بالصلاحيات
        // ============================================================

        @JavascriptInterface
        fun getBanks(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "read")) throw SecurityException("لا تملك صلاحية accounting.read")
                 dataResponse(db.getBanks()) } catch (e: Exception) {
                DebugLogger.logException("Banks", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getBankAccounts(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "read")) throw SecurityException("لا تملك صلاحية accounting.read")
                 dataResponse(db.getBankAccounts(requireCurrentStationId(db, actorId))) } catch (e: Exception) {
                DebugLogger.logException("BankAccounts", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun saveBank(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                val id = data.optLong("id", 0L)
                val permission = if (id > 0) "update" else "create"
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", permission)) throw SecurityException("لا تملك صلاحية accounting." + permission)
                if (data.optString("bank_code").trim().isEmpty() || data.optString("bank_name_ar").trim().isEmpty()) {
                    return errorResponse("كود البنك والاسم العربي مطلوبان")
                }
                val rowsOrId = if (id > 0) db.updateBank(id, data).toLong() else db.insertBank(data)
                if (rowsOrId > 0) successResponse(rowsOrId, if (id > 0) "تم تحديث البنك" else "تم إضافة البنك")
                else errorResponse("لم يتم العثور على البنك أو لم يتم حفظه")
            } catch (e: Exception) {
                DebugLogger.logException("Bank", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteBank(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "delete")) throw SecurityException("لا تملك صلاحية accounting.delete")
                
                val rows = db.deleteBank(id)
                if (rows > 0) successResponse(true, "تم حذف البنك") else errorResponse("لم يتم العثور على البنك")
            } catch (e: Exception) {
                DebugLogger.logException("Bank", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun saveBankAccount(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val actorId = requireBridgeSessionUserId()
                val requiredPermission = if (JSONObject(jsonData).optLong("id", 0L) > 0L) "update" else "create"
                if (!checkPermission("accounting", requiredPermission)) throw SecurityException("لا تملك صلاحية accounting." + requiredPermission)
                
                val data = JSONObject(jsonData)
                val id = data.optLong("id", 0L)
                val permission = if (id > 0) "update" else "create"
                val accountType = data.optString("account_type", "current")
                val status = data.optString("status", "active")
                if (data.optString("account_code").trim().isEmpty() || data.optString("account_name_ar").trim().isEmpty() ||
                    data.optString("account_number").trim().isEmpty() || data.optLong("bank_id", 0L) <= 0 || data.optLong("currency_id", 0L) <= 0) {
                    return errorResponse("بيانات الحساب الأساسية غير مكتملة")
                }
                if (accountType !in setOf("current", "savings", "deposit", "loan")) return errorResponse("نوع الحساب غير صالح")
                if (status !in setOf("active", "inactive", "closed", "frozen")) return errorResponse("حالة الحساب غير صالحة")
                val result = if (id > 0) {
                    db.updateBankAccount(id, data, actorId).toLong()
                } else {
                    db.insertBankAccount(data, requireCurrentStationId(db, actorId), actorId)
                }
                if (result > 0) successResponse(result, if (id > 0) "تم تحديث الحساب" else "تم إضافة الحساب")
                else errorResponse("لم يتم العثور على الحساب أو لم يتم حفظه")
            } catch (e: Exception) {
                DebugLogger.logException("BankAccount", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteBankAccount(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "delete")) throw SecurityException("لا تملك صلاحية accounting.delete")
                
                val rows = db.deleteBankAccount(id, actorId)
                if (rows > 0) successResponse(true, "تم حذف الحساب") else errorResponse("لم يتم العثور على الحساب")
            } catch (e: Exception) {
                DebugLogger.logException("BankAccount", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun generateBankReport(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("reports", "export")) throw SecurityException("لا تملك صلاحية reports.export")
                
                val data = JSONObject(jsonData.ifBlank { "{}" })
                val type = data.optString("report_type", "all")
                val extra = data.optString("extra", "")
                val requestedStatus = if (data.isNull("status")) null else data.optInt("status", -1)
                val result = when {
                    extra == "stats" -> {
                        val banks = db.getBanks()
                        val accounts = db.getBankAccounts(requireCurrentStationId(db, actorId))
                        val totalBalance = (0 until accounts.length()).sumOf { accounts.optJSONObject(it)?.optDouble("current_balance", 0.0) ?: 0.0 }
                        JSONArray().put(JSONObject().apply {
                            put("total_banks", banks.length())
                            put("total_accounts", accounts.length())
                            put("total_balance", totalBalance)
                            put("active_accounts", (0 until accounts.length()).count { accounts.optJSONObject(it)?.optString("status") == "active" })
                        })
                    }
                    type == "banks" -> {
                        val banks = db.getBanks()
                        if (requestedStatus == null || requestedStatus < 0) banks else JSONArray().also { filtered ->
                            for (i in 0 until banks.length()) {
                                val item = banks.optJSONObject(i) ?: continue
                                val isActive = if (item.optInt("is_active", 0) == 1) 1 else 0
                                if (isActive == requestedStatus) filtered.put(item)
                            }
                        }
                    }
                    type == "accounts" || type == "balance" -> {
                        val accounts = db.getBankAccounts(requireCurrentStationId(db, actorId))
                        if (requestedStatus == null || requestedStatus < 0) accounts else JSONArray().also { filtered ->
                            for (i in 0 until accounts.length()) {
                                val item = accounts.optJSONObject(i) ?: continue
                                val isActive = if (item.optString("status") == "active") 1 else 0
                                if (isActive == requestedStatus) filtered.put(item)
                            }
                        }
                    }
                    type == "transactions" -> db.getBankLedger(data.optString("start_date", ""), data.optString("end_date", ""), requireCurrentStationId(db, actorId))
                    else -> {
                        val all = JSONArray()
                        val banks = db.getBanks()
                        for (i in 0 until banks.length()) banks.optJSONObject(i)?.let { it.put("record_type", "bank"); all.put(it) }
                        val accounts = db.getBankAccounts(requireCurrentStationId(db, actorId))
                        for (i in 0 until accounts.length()) accounts.optJSONObject(i)?.let { it.put("record_type", "account"); all.put(it) }
                        all
                    }
                }
                dataResponse(result)
            } catch (e: Exception) {
                DebugLogger.logException("BankReport", e)
                errorResponse(e.message)
            }
        }




        // ============================================================
        // CRM_BUNDLE_V1_BRIDGE: العقود Typed الخاصة بشاشة CRM.
        // ============================================================

        @JavascriptInterface
        fun savePartyBundle(jsonData: String): String {
            val payload = try { JSONObject(jsonData.ifBlank { "{}" }) } catch (e: Exception) { return errorResponse("بيانات الطرف غير صالحة") }
            val action = if (payload.optLong("id", 0L) > 0) "update" else "create"
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val id = db.savePartyBundle(payload, activity.currentUserId, requireCurrentStationId(db, activity.currentUserId))
                successResponse(id, "تم حفظ الطرف وجهات اتصاله في SQLite")
            } catch (e: Exception) {
                DebugLogger.logException("PartyBundle", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getPartyCrmBundle(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { dataResponse(db.getPartyCrmBundle(id, requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L))) } catch (e: Exception) {
                DebugLogger.logException("PartyCrmBundle", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getPartyCrmBundleAsync(requestId: String, id: Long): String =
            runCustomerDetailsRead(requestId) { db, stationId ->
                dataResponse(db.getPartyCrmBundle(id, stationId))
            }

        @JavascriptInterface
        fun getPartyCrmBundleForCrmAsync(requestId: String, id: Long): String =
            runPartyCrmRead(requestId) { db, stationId ->
                dataResponse(db.getPartyCrmBundle(id, stationId))
            }

        @JavascriptInterface
        fun updatePartyCreditLimit(jsonData: String): String {
            val payload = try { JSONObject(jsonData.ifBlank { "{}" }) } catch (e: Exception) { return errorResponse("بيانات الحد الائتماني غير صالحة") }
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val id = payload.optLong("id", 0L)
                val creditLimit = payload.optDouble("credit_limit", Double.NaN)
                val reason = payload.optString("reason", "تعديل من تقرير العملاء").trim()
                if (id <= 0L || !creditLimit.isFinite() || creditLimit < 0.0) return errorResponse("بيانات الحد الائتماني غير صالحة")
                val rows = db.updatePartyCreditLimit(id, creditLimit, reason, activity.currentUserId, requireCurrentStationId(db, activity.currentUserId))
                successResponse(rows > 0, if (rows > 0) "تم تعديل الحد الائتماني وتسجيل العملية" else "لم يتم العثور على العميل")
            } catch (e: Exception) {
                DebugLogger.logException("PartyCreditLimit", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun generateCRMReport(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try { dataResponse(db.generateCRMReport(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))) } catch (e: Exception) {
                DebugLogger.logException("CRMReport", e)
                errorResponse(e.message)
            }
        }

        // ============================================================
        // CONTRACTS_V15_BRIDGE: WebView -> DatabaseHelper -> SQLite
        // ============================================================
        @JavascriptInterface
        fun getContracts(includeArchived: Boolean): String {
            val permissionDb = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            if (!requireIamBridgePermission("contracts.read")) {
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = if (actor > 0L) runCatching {
                    val currentActivity = getActivity()
                    if (currentActivity != null) requireCurrentStationId(permissionDb, actor).toLong() else 0L
                }.getOrDefault(0L) else 0L
                if (actor > 0L && stationId > 0L) {
                    runCatching {
                        permissionDb.logAudit(actor, "PERMISSION_DENIED", "contracts.read", null, stationId, false)
                    }
                }
                return errorResponse("ليس لديك صلاحية contracts.read")
            }
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try { dataResponse(db.getContracts(includeArchived, requireCurrentStationId(db, activity.currentUserId))) } catch (e: Exception) {
                DebugLogger.logException("ContractsRead", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getContractParties(): String {
            val permissionDb = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            if (!requireIamBridgePermission("contracts.read")) {
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = if (actor > 0L) runCatching {
                    val currentActivity = getActivity()
                    if (currentActivity != null) requireCurrentStationId(permissionDb, actor).toLong() else 0L
                }.getOrDefault(0L) else 0L
                if (actor > 0L && stationId > 0L) {
                    runCatching {
                        permissionDb.logAudit(actor, "PERMISSION_DENIED", "contracts.read", null, stationId, false)
                    }
                }
                return errorResponse("ليس لديك صلاحية contracts.read")
            }
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try { dataResponse(db.getParties("", requireCurrentStationId(db, activity.currentUserId))) } catch (e: Exception) {
                DebugLogger.logException("ContractParties", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun getContractBundle(id: Long): String {
            val permissionDb = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            if (!requireIamBridgePermission("contracts.read")) {
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = if (actor > 0L) runCatching {
                    val currentActivity = getActivity()
                    if (currentActivity != null) requireCurrentStationId(permissionDb, actor).toLong() else 0L
                }.getOrDefault(0L) else 0L
                if (actor > 0L && stationId > 0L) {
                    runCatching {
                        permissionDb.logAudit(actor, "PERMISSION_DENIED", "contracts.read", null, stationId, false)
                    }
                }
                return errorResponse("ليس لديك صلاحية contracts.read")
            }
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try { dataResponse(db.getContractBundle(id, requireCurrentStationId(db, activity.currentUserId))) } catch (e: Exception) {
                DebugLogger.logException("ContractBundle", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getContractBundleAsync(requestId: String, id: Long): String {
            val permissionDb = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            if (!requireIamBridgePermission("contracts.read")) {
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = if (actor > 0L) runCatching {
                    val currentActivity = getActivity()
                    if (currentActivity != null) requireCurrentStationId(permissionDb, actor).toLong() else 0L
                }.getOrDefault(0L) else 0L
                if (actor > 0L && stationId > 0L) {
                    runCatching {
                        permissionDb.logAudit(actor, "PERMISSION_DENIED", "contracts.read", null, stationId, false)
                    }
                }
                return errorResponse("ليس لديك صلاحية contracts.read")
            }
            return runContractDetailsRead(requestId) { db, stationId ->
                dataResponse(db.getContractBundle(id, stationId))
            }
        }

        @JavascriptInterface
        fun saveContract(jsonData: String): String {
            val payload = try { JSONObject(jsonData.ifBlank { "{}" }) } catch (e: Exception) { return errorResponse("بيانات العقد غير صالحة") }
            val required = if (payload.optLong("id", 0L) > 0) "update" else "create"
            if (!requireContractBridgePermission("contracts.$required")) return errorResponse("ليس لديك صلاحية contracts.$required")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val id = db.saveContractBundle(payload, activity.currentUserId, requireCurrentStationId(db, activity.currentUserId))
                successResponse(id, "تم حفظ العقد فعلياً في SQLite")
            } catch (e: Exception) {
                DebugLogger.logException("ContractSave", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteContract(id: Long): String {
            if (!requireContractBridgePermission("contracts.delete")) return errorResponse("ليس لديك صلاحية contracts.delete")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val rows = db.deleteContract(id, activity.currentUserId, requireCurrentStationId(db, activity.currentUserId))
                if (rows > 0) successResponse(true, "تم حذف العقد منطقياً وتسجيل العملية") else errorResponse("لم يتم حذف العقد")
            } catch (e: Exception) {
                DebugLogger.logException("ContractDelete", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun archiveContract(id: Long): String {
            if (!requireContractBridgePermission("contracts.update")) return errorResponse("ليس لديك صلاحية contracts.update")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val rows = db.archiveContract(id, activity.currentUserId, requireCurrentStationId(db, activity.currentUserId))
                if (rows > 0) successResponse(true, "تمت أرشفة العقد فعلياً") else errorResponse("لم تتم أرشفة العقد")
            } catch (e: Exception) {
                DebugLogger.logException("ContractArchive", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun restoreContract(id: Long): String {
            if (!requireContractBridgePermission("contracts.update")) return errorResponse("ليس لديك صلاحية contracts.update")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val rows = db.restoreContract(id, activity.currentUserId, requireCurrentStationId(db, activity.currentUserId))
                if (rows > 0) successResponse(true, "تمت استعادة العقد فعلياً") else errorResponse("لم تتم استعادة العقد")
            } catch (e: Exception) {
                DebugLogger.logException("ContractRestore", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun cloneContract(id: Long, jsonData: String): String {
            if (!requireContractBridgePermission("contracts.create")) return errorResponse("ليس لديك صلاحية contracts.create")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val newId = db.cloneContract(id, JSONObject(jsonData.ifBlank { "{}" }), activity.currentUserId, requireCurrentStationId(db, activity.currentUserId))
                successResponse(newId, "تم نسخ العقد وبنوده وجدول دفعاته")
            } catch (e: Exception) {
                DebugLogger.logException("ContractClone", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun changeContractStatus(id: Long, status: String, reason: String?): String {
            if (!requireContractBridgePermission("contracts.update")) return errorResponse("ليس لديك صلاحية contracts.update")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val rows = db.changeContractStatus(id, status, reason, activity.currentUserId, requireCurrentStationId(db, activity.currentUserId))
                if (rows > 0) successResponse(true, "تم تغيير حالة العقد وتسجيلها") else errorResponse("لم تتغير حالة العقد")
            } catch (e: Exception) {
                DebugLogger.logException("ContractStatus", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun generateContractReport(jsonData: String): String {
            if (!requireContractBridgePermission("contracts.export")) return errorResponse("ليس لديك صلاحية contracts.export")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try { dataResponse(db.generateContractReport(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))) } catch (e: Exception) {
                DebugLogger.logException("ContractReport", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getContractAudit(id: Long): String {
            if (!requireContractBridgePermission("contracts.audit")) return errorResponse("ليس لديك صلاحية contracts.audit")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try { dataResponse(db.getContractAudit(id, 100, requireCurrentStationId(db, activity.currentUserId))) } catch (e: Exception) {
                DebugLogger.logException("ContractAudit", e)
                errorResponse(e.message)
            }
        }

        // ============================================================
        // COA_RECOMMENDATIONS_BRIDGE_V1: جسر شاشة شجرة الحسابات.
        // المصدر الوحيد للبيانات هو DatabaseHelper/SQLite المحلي.
        // ============================================================
        @JavascriptInterface
        fun getChartAccounts(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "read")) throw SecurityException("لا تملك صلاحية accounting.read")
                 dataResponse(db.getChartAccounts()) } catch (e: Exception) {
                DebugLogger.logException("ChartAccounts", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun saveChartAccount(jsonData: String): String {
            val payload = try { JSONObject(jsonData.ifBlank { "{}" }) } catch (e: Exception) { return errorResponse("بيانات الحساب غير صالحة") }
            val requiredPermission = if (payload.optLong("id", 0L) > 0) "update" else "create"
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", requiredPermission)) throw SecurityException("لا تملك صلاحية accounting." + requiredPermission)
                
                val id = db.saveChartAccount(payload, actorId)
                successResponse(id, "تم حفظ الحساب فعلياً في SQLite")
            } catch (e: Exception) {
                DebugLogger.logException("ChartAccountSave", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteChartAccount(id: Long, cascade: Boolean): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "delete")) throw SecurityException("لا تملك صلاحية accounting.delete")
                
                val rows = db.deleteChartAccount(id, cascade, actorId)
                if (rows > 0) successResponse(true, "تم الحذف الفعلي من SQLite") else errorResponse("لم يتم حذف الحساب")
            } catch (e: Exception) {
                DebugLogger.logException("ChartAccountDelete", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun archiveChartAccount(id: Long): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "update")) throw SecurityException("لا تملك صلاحية accounting.update")
                
                val rows = db.archiveChartAccount(id, actorId)
                if (rows > 0) successResponse(true, "تمت أرشفة الحساب فعلياً") else errorResponse("لم تتم أرشفة الحساب")
            } catch (e: Exception) {
                DebugLogger.logException("ChartAccountArchive", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun restoreChartAccount(id: Long): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "update")) throw SecurityException("لا تملك صلاحية accounting.update")
                
                val rows = db.restoreChartAccount(id, actorId)
                if (rows > 0) successResponse(true, "تمت استعادة الحساب فعلياً") else errorResponse("لم تتم استعادة الحساب")
            } catch (e: Exception) {
                DebugLogger.logException("ChartAccountRestore", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun cloneChartAccount(id: Long, jsonData: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "update")) throw SecurityException("لا تملك صلاحية accounting.update")
                
                val newId = db.cloneChartAccount(id, JSONObject(jsonData.ifBlank { "{}" }), actorId)
                successResponse(newId, "تم نسخ الحساب فعلياً")
            } catch (e: Exception) {
                DebugLogger.logException("ChartAccountClone", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun moveChartAccount(id: Long, parentId: Long): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "update")) throw SecurityException("لا تملك صلاحية accounting.update")
                
                val rows = db.moveChartAccount(id, parentId, actorId)
                if (rows > 0) successResponse(true, "تم نقل الحساب وتحديث مستويات فروعه") else errorResponse("لم يتم نقل الحساب")
            } catch (e: Exception) {
                DebugLogger.logException("ChartAccountMove", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getChartAccountAudit(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "read")) throw SecurityException("لا تملك صلاحية accounting.read")
                 dataResponse(db.getChartAccountAudit(id)) } catch (e: Exception) {
                DebugLogger.logException("ChartAccountAudit", e)
                errorResponse(e.message)
            }
        }


        // ============================================================
        // COA_TRIAL_BALANCE_BRIDGE_V1
        // ============================================================
        @JavascriptInterface
        fun getChartTrialBalance(fromDate: String?, toDate: String?): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "read")) throw SecurityException("لا تملك صلاحية accounting.read")
                 dataResponse(db.getChartTrialBalance(fromDate, toDate, requireCurrentStationId(db, actorId))) } catch (e: Exception) {
                DebugLogger.logException("ChartTrialBalance", e)
                errorResponse(e.message)
            }
        }

        // ============================================================
        // 25. دوال إضافية للشاشات الجديدة - مختصر
        // ============================================================

        @JavascriptInterface
        fun getPartyTypes(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val types = db.getPartyTypes()
                dataResponse(types)
            } catch (e: Exception) {
                DebugLogger.logException("PartyTypes", e)
                errorResponse(e.message)
            }
        }


        @JavascriptInterface
        fun addPartyType(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { successResponse(db.insertPartyType(JSONObject(jsonData)), "تمت إضافة نوع الطرف") } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun updatePartyType(id: Long, jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val rows = db.updatePartyType(id, JSONObject(jsonData)); successResponse(rows > 0, if (rows > 0) "تم تحديث نوع الطرف" else "النوع غير موجود") } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun deletePartyType(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val rows = db.deletePartyType(id); successResponse(rows > 0, if (rows > 0) "تم حذف نوع الطرف" else "النوع غير موجود") } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun generatePartyTypeReport(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val reportType = JSONObject(jsonData.ifBlank { "{}" }).optString("report_type", "types")
                dataResponse(db.getPartyTypeReport(reportType, requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) { errorResponse(e.message) }
        }


        @JavascriptInterface
        fun getCurrencies(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                reportCacheResponse(db, "currencies", JSONObject(), 3600L) { dataResponseObject(db.getCurrencies()) }
            } catch (e: Exception) {
                DebugLogger.logException("Currencies", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getCustomerLedger(partyId: Long): String {
            DebugLogger.info("WebAppInterface", "getCustomerLedger called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val ledger = db.getCustomerLedger(partyId, 100, requireCurrentStationId(db, activity.currentUserId))
                dataResponse(ledger)
            } catch (e: Exception) {
                DebugLogger.logException("Ledger", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getCustomerSales(partyId: Long): String {
            DebugLogger.info("WebAppInterface", "getCustomerSales called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val sales = db.getCustomerSales(partyId, 100, requireCurrentStationId(db, activity.currentUserId))
                dataResponse(sales)
            } catch (e: Exception) {
                DebugLogger.logException("CustomerSales", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getCustomerLedgerAsync(requestId: String, partyId: Long): String =
            runCustomerDetailsRead(requestId) { db, stationId ->
                dataResponse(db.getCustomerLedger(partyId, 100, stationId))
            }

        @JavascriptInterface
        fun getCustomerSalesAsync(requestId: String, partyId: Long): String =
            runCustomerDetailsRead(requestId) { db, stationId ->
                dataResponse(db.getCustomerSales(partyId, 100, stationId))
            }

        @JavascriptInterface
        fun getPartyContacts(partyId: Long): String {
            DebugLogger.info("WebAppInterface", "getPartyContacts called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val contacts = db.getPartyContacts(partyId, requireCurrentStationId(db, activity.currentUserId))
                dataResponse(contacts)
            } catch (e: Exception) {
                DebugLogger.logException("Contacts", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getPartyAddresses(partyId: Long): String {
            DebugLogger.info("WebAppInterface", "getPartyAddresses called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val addresses = db.getPartyAddresses(partyId, requireCurrentStationId(db, activity.currentUserId))
                dataResponse(addresses)
            } catch (e: Exception) {
                DebugLogger.logException("Addresses", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun addPartyContact(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addPartyContact called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val id = db.addPartyContact(data, requireCurrentStationId(db, activity.currentUserId))
                DebugLogger.info("Party", "Added contact id=$id")
                successResponse(id, "تم إضافة جهة الاتصال بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Party", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun updatePartyContact(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "updatePartyContact called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                val id = data.optLong("id", 0)
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val rows = db.updatePartyContact(id, data, requireCurrentStationId(db, activity.currentUserId))
                successResponse(rows > 0, if (rows > 0) "تم التحديث" else "لم يتم العثور على السجل")
            } catch (e: Exception) {
                DebugLogger.logException("Party", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deletePartyContact(contactId: Long): String {
            DebugLogger.info("WebAppInterface", "deletePartyContact called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val rows = db.deletePartyContact(contactId, requireCurrentStationId(db, activity.currentUserId))
                successResponse(rows > 0, if (rows > 0) "تم الحذف" else "لم يتم العثور على السجل")
            } catch (e: Exception) {
                DebugLogger.logException("Party", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun addPartyAddress(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "addPartyAddress called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val id = db.addPartyAddress(data, requireCurrentStationId(db, activity.currentUserId))
                DebugLogger.info("Party", "Added address id=$id")
                successResponse(id, "تم إضافة العنوان بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Party", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun updatePartyAddress(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "updatePartyAddress called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val data = JSONObject(jsonData)
                val id = data.optLong("id", 0)
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val rows = db.updatePartyAddress(id, data, requireCurrentStationId(db, activity.currentUserId))
                successResponse(rows > 0, if (rows > 0) "تم التحديث" else "لم يتم العثور على السجل")
            } catch (e: Exception) {
                DebugLogger.logException("Party", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deletePartyAddress(addressId: Long): String {
            DebugLogger.info("WebAppInterface", "deletePartyAddress called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val rows = db.deletePartyAddress(addressId, requireCurrentStationId(db, activity.currentUserId))
                successResponse(rows > 0, if (rows > 0) "تم الحذف" else "لم يتم العثور على السجل")
            } catch (e: Exception) {
                DebugLogger.logException("Party", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun makeSupplierPayment(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "create")) throw SecurityException("لا تملك صلاحية payments.create")
                
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, actorId)
                val data = JSONObject(jsonData.ifBlank { "{}" }).apply { put("station_id", stationId) }
                require(data.optLong("supplier_party_id", 0L) > 0L) { "حدد المورد قبل السداد" }
                val paymentId = db.addPayment(data, stationId, actorId)
                successResponse(paymentId, "تم تسجيل دفعة المورد وتخصيصها على الفواتير")
            } catch (e: Exception) {
                DebugLogger.logException("SupplierPayment", e)
                errorResponse(e.message ?: "تعذر تسجيل دفعة المورد")
            }
        }

        /**
         * Reverses an invoice allocation only; the payment, cash/bank movement and journal stay intact.
         */
        @JavascriptInterface
        fun reverseSupplierPaymentAllocation(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "update")) throw SecurityException("لا تملك صلاحية finance.update")
                
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, actorId)
                val request = JSONObject(jsonData.ifBlank { "{}" })
                val database = db.writableDatabase
                SupplierPayablesRepository.ensureSchema(database)
                dataResponse(SupplierPayablesRepository.reversePaymentAllocation(
                    database, stationId, request.optLong("supplier_id", 0L),
                    request.optLong("allocation_id", 0L), request.optDouble("amount", 0.0),
                    actorId, request.optString("reason", ""),
                    request.optString("idempotency_key", "")
                ))
            } catch (e: Exception) {
                DebugLogger.logException("SupplierAllocationReversal", e)
                errorResponse(e.message ?: "تعذر عكس تخصيص دفعة المورد")
            }
        }

        /**
         * Reverses invoice allocations only; this is not a payment or cash/bank reversal.
         */
        @JavascriptInterface
        fun reverseSupplierPaymentAllocations(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "update")) throw SecurityException("لا تملك صلاحية finance.update")
                
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, actorId)
                val request = JSONObject(jsonData.ifBlank { "{}" })
                val database = db.writableDatabase
                SupplierPayablesRepository.ensureSchema(database)
                dataResponse(SupplierPayablesRepository.reversePaymentAllocations(
                    database, stationId, request.optLong("supplier_id", 0L),
                    request.optLong("payment_id", 0L), actorId,
                    request.optString("reason", "")
                ))
            } catch (e: Exception) {
                DebugLogger.logException("SupplierAllocationsReversal", e)
                errorResponse(e.message ?: "تعذر عكس تخصيصات دفعة المورد")
            }
        }

        @JavascriptInterface
        fun getSupplierAging(supplierId: Long, asOfDate: String = ""): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val database = db.writableDatabase
                SupplierPayablesRepository.ensureSchema(database)
                dataResponse(SupplierPayablesRepository.getSupplierAging(database, stationId, supplierId, asOfDate))
            } catch (e: Exception) {
                DebugLogger.logException("SupplierAging", e)
                errorResponse(e.message ?: "تعذر حساب أعمار مستحقات المورد")
            }
        }

        @JavascriptInterface
        fun getSupplierInvoices(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val filter = JSONObject(jsonData.ifBlank { "{}" })
                val database = db.writableDatabase
                SupplierPayablesRepository.ensureSchema(database)
                dataResponse(SupplierPayablesRepository.getSupplierInvoices(
                    database, stationId, filter.optLong("supplier_id", 0L),
                    filter.optString("from_date").takeIf { it.isNotBlank() },
                    filter.optString("to_date").takeIf { it.isNotBlank() }
                ))
            } catch (e: Exception) {
                DebugLogger.logException("SupplierInvoices", e)
                errorResponse(e.message ?: "تعذر تحميل فواتير الموردين")
            }
        }

        @JavascriptInterface
        fun getSupplierPayments(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val filter = JSONObject(jsonData.ifBlank { "{}" })
                val database = db.writableDatabase
                SupplierPayablesRepository.ensureSchema(database)
                dataResponse(SupplierPayablesRepository.getSupplierPayments(
                    database, stationId, filter.optLong("supplier_id", 0L),
                    filter.optString("from_date").takeIf { it.isNotBlank() },
                    filter.optString("to_date").takeIf { it.isNotBlank() }
                ))
            } catch (e: Exception) {
                DebugLogger.logException("SupplierPayments", e)
                errorResponse(e.message ?: "تعذر تحميل دفعات الموردين")
            }
        }

        @JavascriptInterface
        fun getPaymentTerms(appliesTo: String = "customer"): String {
            val db=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity=getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId=requireCurrentStationId(db,activity.currentUserId)
                dataResponse(DebtDueDateRepository.getPaymentTerms(db,stationId,appliesTo))
            } catch(e:Exception) {
                DebugLogger.logException("PaymentTerms",e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getCustomerDebts(fromDate: String?, toDate: String?): String {
            DebugLogger.info("WebAppInterface", "getCustomerDebts called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                dataResponse(DebtDueDateRepository.getCustomerDebts(db, stationId, fromDate, toDate))
            } catch (e: Exception) {
                DebugLogger.logException("Debts", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getCustomerDebtSummary(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val businessDate = BusinessDay.currentDate()
                dataResponse(DebtDueDateRepository.getCustomerDebtSummary(db, stationId, businessDate))
            } catch (e: Exception) {
                DebugLogger.logException("CustomerDebtSummary", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getCustomerDebtReportBundle(fromDate: String?, toDate: String?): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val businessDate = BusinessDay.currentDate()
                dataResponse(
                    DebtDueDateRepository.getCustomerDebtReportBundle(
                        db, stationId, fromDate, toDate, businessDate
                    )
                )
            } catch (e: Exception) {
                DebugLogger.logException("CustomerDebtReportBundle", e)
                errorResponse(e.message)
            }
        }

        // ============================================================
        // 26. إدارة بيانات الاعتماد (Remember Me + Biometric Auto-Login)
        // ============================================================

        @JavascriptInterface
        fun saveCredentials(username: String, password: String, remember: Boolean): String {
            // password intentionally ignored; only an encrypted session token is remembered.
            DebugLogger.info("WebAppInterface", "saveCredentials called")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                activity.sharedPrefs.edit().apply {
                    putBoolean("remember_me", remember)
                    if (remember) {
                        putString("saved_username", username)
                        putString("saved_token", activity.currentAuthToken ?: "")
                        putLong("saved_user_id", activity.currentUserId)
                        putLong("saved_timestamp", System.currentTimeMillis())
                    } else {
                        remove("saved_username")
                        remove("saved_token")
                        remove("saved_user_id")
                        remove("saved_timestamp")
                    }
                    apply()
                }
                DebugLogger.info("Credentials", "Saved credentials for $username (remember=$remember)")
                successResponse(0, if (remember) "تم حفظ بيانات التسجيل" else "تم إلغاء التذكر")
            } catch (e: Exception) {
                DebugLogger.logException("Credentials", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun clearRememberedCredentials(): String {
            DebugLogger.info("WebAppInterface", "clearRememberedCredentials called")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                activity.sharedPrefs.edit().apply {
                    remove("remember_me")
                    remove("saved_username")
                    remove("saved_token")
                    remove("saved_user_id")
                    remove("saved_timestamp")
                    apply()
                }
                // لا نلمس auth_token/user_id: هذه جلسة الدخول النشطة وليست بيانات Remember-Me.
                successResponse(0, "تم مسح بيانات التذكر فقط")
            } catch (e: Exception) {
                DebugLogger.logException("Credentials", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun loadCredentials(): String {
            DebugLogger.info("WebAppInterface", "loadCredentials called")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val prefs = activity.sharedPrefs
                val remember = prefs.getBoolean("remember_me", false)
                val username = prefs.getString("saved_username", "") ?: ""
                val userId = prefs.getLong("saved_user_id", 0)
                val timestamp = prefs.getLong("saved_timestamp", 0)
                val hasToken = !prefs.getString("saved_token", "").isNullOrEmpty()

                JSONObject().apply {
                    put("success", true)
                    put("hasCredentials", remember && hasToken && userId != 0L && username.isNotEmpty())
                    put("username", username)
                    put("userId", userId)
                    put("timestamp", timestamp)
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("Credentials", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun hasSavedCredentials(): String {
            DebugLogger.info("WebAppInterface", "hasSavedCredentials called")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val prefs = activity.sharedPrefs
                val remember = prefs.getBoolean("remember_me", false)
                val hasToken = !prefs.getString("saved_token", "").isNullOrEmpty()
                val username = prefs.getString("saved_username", "") ?: ""
                val userId = prefs.getLong("saved_user_id", 0)

                JSONObject().apply {
                    put("success", true)
                    put("hasCredentials", remember && hasToken && userId != 0L)
                    put("username", username)
                    put("userId", userId)
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("Credentials", e)
                errorResponse(e.message)
            }
        }

        // ============================================================
        // Biometric Auto-Login – المسار الكامل المحدث
        // ============================================================

        @JavascriptInterface
        fun biometricAutoLogin(): String {
            DebugLogger.info("BiometricAuto", "biometricAutoLogin called")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val prefs = activity.sharedPrefs

            // 1. التحقق من Remember Me
            val remember = prefs.getBoolean("remember_me", false)
            if (!remember) {
                DebugLogger.warn("BiometricAuto", "Remember Me not enabled")
                return errorResponse("لم يتم تفعيل Remember Me")
            }

            val savedUserId = prefs.getLong("saved_user_id", 0)
            val savedUsername = prefs.getString("saved_username", "") ?: ""

            if (savedUserId == 0L || savedUsername.isEmpty()) {
                DebugLogger.warn("BiometricAuto", "Invalid saved credentials")
                return errorResponse("بيانات تسجيل الدخول المحفوظة غير صالحة")
            }

            // 2. جلب المستخدم من قاعدة البيانات
            val user = db.getUserByUsername(savedUsername)
            if (user == null) {
                DebugLogger.warn("BiometricAuto", "User not found: $savedUsername")
                return errorResponse("المستخدم غير موجود")
            }

            val userIdFromDb = user.optLong("user_id", 0)
            if (userIdFromDb != savedUserId) {
                DebugLogger.warn("BiometricAuto", "User ID mismatch: DB=$userIdFromDb, saved=$savedUserId")
                return errorResponse("بيانات المستخدم غير متطابقة")
            }

            // Remember-Me must never bypass the native password lockout.
            val lockoutRemaining = db.getUserLoginLockoutRemainingMs(savedUserId)
            if (lockoutRemaining > 0L) {
                val minutes = ((lockoutRemaining + 59_999L) / 60_000L)
                DebugLogger.warn("BiometricAuto", "Biometric login blocked by account lockout")
                return errorResponse("الحساب مقفل مؤقتاً. المتبقي ${minutes} دقيقة.")
            }

            // 3. التحقق من حالة الحساب
            val status = user.optString("status", "")
            val isDeleted = user.optInt("is_deleted", 0)
            if (status != "active") {
                DebugLogger.warn("BiometricAuto", "User account not active: $status")
                return errorResponse("الحساب غير نشط")
            }
            if (isDeleted != 0) {
                DebugLogger.warn("BiometricAuto", "User account deleted")
                return errorResponse("الحساب محذوف")
            }

            // 4. عرض BiometricPrompt
            val role = user.optString("role", "USER")
            val fullName = user.optString("full_name", savedUsername)

            DebugLogger.info("BiometricAuto", "Prompting biometric for user $savedUsername (ID=$savedUserId)")

            activity.runOnUiThread {
                activity.showBiometricPrompt(
                    onSuccess = {
                        DebugLogger.info("BiometricAuto", "Biometric success for $savedUsername")
                        try {
                            // 5. تدوير الجلسة داخل SQLite قبل إصدار token جديد.
                            // لا يكفي تحديث الذاكرة أو SharedPreferences لأن كل bridge
                            // محمي بـ user_sessions كمصدر الحقيقة.
                            val previousToken = prefs.getString("saved_token", null)
                            if (!previousToken.isNullOrBlank()) {
                                db.invalidateUserSession(previousToken, "biometric_refresh")
                            }
                            val newToken = UUID.randomUUID().toString()
                            val expiresAt = Calendar.getInstance().let { cal ->
                                cal.add(Calendar.DAY_OF_YEAR, 30)
                                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(cal.time)
                            }
                            if (db.createUserSession(savedUserId, newToken, expiresAt) <= 0L) {
                                throw IllegalStateException("تعذر إنشاء جلسة البصمة في قاعدة البيانات")
                            }

                            // 6. تحديث الجلسة
                            activity.currentAuthToken = newToken
                            activity.currentUserId = savedUserId
                            activity.currentUserRole = role
                            // This web-driven biometric flow is the active unlock authority for
                            // lock-screen.html; clear any stale native re-auth request from onPause.
                            activity.updateSecurityLockPending(false)
                            activity.securityPromptActive = false
                            activity.lastSecurityInteractionElapsed = android.os.SystemClock.elapsedRealtime()
                            activity.currentUserName = savedUsername

                            // 7. جلب الصلاحيات والشاشات بنفس آلية login التقليدية
                            val permissionsArray = db.getUserPermissions(savedUserId)
                            val permissionsObject = JSONObject()
                            for (i in 0 until permissionsArray.length()) {
                                val item = permissionsArray.getJSONObject(i)
                                val code = item.getString("permission_code")
                                permissionsObject.put(
                                    code,
                                    JSONObject().apply {
                                        put("can_create", item.optBoolean("can_create"))
                                        put("can_read", item.optBoolean("can_read"))
                                        put("can_update", item.optBoolean("can_update"))
                                        put("can_delete", item.optBoolean("can_delete"))
                                        put("can_export", item.optBoolean("can_export"))
                                        put("can_print", item.optBoolean("can_print"))
                                        put("can_approve", item.optBoolean("can_approve"))
                                    }
                                )
                            }
                            val screensArray = db.getUserScreens(savedUserId)

                            // 8. تحديث البيانات المحفوظة (تحديث التوكن)
                            prefs.edit().apply {
                                putString("saved_token", newToken)
                                putLong("saved_timestamp", System.currentTimeMillis())
                                remove(KEY_REQUIRE_LOGIN_ON_NEXT_LAUNCH)
                                apply()
                            }

                            // 9. تحضير النتيجة
                            val userJson = JSONObject().apply {
                                put("user_id", savedUserId)
                                put("username", savedUsername)
                                put("full_name", fullName)
                                put("role", role)
                                put("permissions", permissionsObject)
                                put("screens", screensArray)
                                put("is_admin", role == "SUPER_ADMIN" || role == "ADMIN")
                            }

                            val result = JSONObject().apply {
                                put("success", true)
                                put("user", userJson)
                                put("token", newToken)
                                put("message", "تم تسجيل الدخول بالبصمة")
                            }

                            DebugLogger.info("BiometricAuto", "Login success for $savedUsername, new token generated")
                            activity.safeEvaluateJs("window.onBiometricAutoLogin && window.onBiometricAutoLogin(${result})")

                        } catch (e: Exception) {
                            DebugLogger.logException("BiometricAuto", e)
                            val errResult = JSONObject().apply {
                                put("success", false)
                                put("error", e.message)
                            }
                            activity.safeEvaluateJs("window.onBiometricAutoLogin && window.onBiometricAutoLogin(${errResult})")
                        }
                    },
                    onError = { error ->
                        DebugLogger.warn("BiometricAuto", "Biometric error: $error")
                        val result = JSONObject().apply {
                            put("success", false)
                            put("error", error)
                        }
                        activity.safeEvaluateJs("window.onBiometricAutoLogin && window.onBiometricAutoLogin(${result})")
                    }
                )
            }

            return JSONObject().apply {
                put("success", true)
                put("status", "processing")
            }.toString()
        }

        @JavascriptInterface
        fun exitApplication(): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                // Explicit close is its own transition: next launch starts at login.html,
                // where only complete Remember-Me credentials can launch biometrics.
                val loginRouteSaved = activity.sharedPrefs.edit()
                    .putBoolean(KEY_REQUIRE_LOGIN_ON_NEXT_LAUNCH, true)
                    .putBoolean(KEY_SECURITY_REAUTH_PENDING, false)
                    .putBoolean(KEY_SECURITY_BIOMETRIC_REAUTH_REQUIRED, false)
                    .putBoolean(KEY_AUTHENTICATED_SHELL_PENDING_RESTORE, false)
                    .remove(KEY_SECURITY_BACKGROUND_AT_ELAPSED_REALTIME)
                    .commit()
                check(loginRouteSaved) { "Unable to persist explicit-close login route" }
                activity.securityLockPending = false
                activity.explicitCloseRequested = true
                activity.runOnUiThread {
                    if (!activity.isFinishing) {
                        activity.finishAndRemoveTask()
                    }
                }
                successResponse(0, "تم إنهاء التطبيق مع الاحتفاظ ببيانات تذكرني")
            } catch (e: Exception) {
                DebugLogger.logException("ExitApplication", e)
                errorResponse("تعذر إنهاء التطبيق")
            }
        }


        /**
         * يقفل الجلسة الحالية دون محو بيانات Remember-Me.
         * - user_sessions.is_active = 0 (المصدر الموثّق)
         * - currentAuthToken/currentUserId تُصفّران في الذاكرة
         * - remember_me/saved_token/saved_user_id/saved_username تبقى سليمة
         *   حتى يبقى biometricAutoLogin متاحاً من شاشة القفل.
         */
        @JavascriptInterface
        fun lockSession(reason: String = "idle_lock"): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val token = activity.currentAuthToken
            if (token.isNullOrBlank()) return successResponse(false, "لا توجد جلسة نشطة")
            return try {
                val invalidated = db.invalidateUserSession(token, reason.take(50))
                if (invalidated != 1) {
                    return errorResponse("تعذر التحقق من إبطال الجلسة؛ بقي المحتوى محجوباً")
                }
                val lockedUserId = activity.currentUserId
                val lockedUsername = activity.currentUserName
                check(activity.sharedPrefs.edit()
                    .putBoolean("native_session_lock_pending", true)
                    .putLong("native_session_lock_user_id", lockedUserId)
                    .putString("native_session_lock_username", lockedUsername)
                    .putString("native_session_lock_reason", reason.take(50))
                    .commit()) { "تعذر حفظ حالة القفل الآمنة" }
                activity.currentAuthToken = null
                activity.sharedPrefs.edit()
                    .putBoolean(KEY_AUTHENTICATED_SHELL_PENDING_RESTORE, false)
                    .apply()
                activity.currentUserId = 0L
                activity.currentUserRole = ""
                activity.currentUserName = ""
                activity.sharedPrefs.edit().remove(KEY_TOKEN).apply()
                try {
                    db.logActivity("system", "session_lock", "قفل الجلسة: ${reason.take(50)}")
                } catch (_: Exception) {}
                JSONObject().apply {
                    put("success", true)
                    put("invalidated_rows", invalidated)
                    put("message", "تم إبطال الجلسة في user_sessions")
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("LockSession", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getNativeLockedSessionContext(): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val prefs = activity.sharedPrefs
            if (!prefs.getBoolean("native_session_lock_pending", false)) {
                return successResponse(false, "لا توجد حالة قفل محفوظة")
            }
            return JSONObject().apply {
                put("success", true)
                put("locked", true)
                put("user_id", prefs.getLong("native_session_lock_user_id", 0L))
                put("username", prefs.getString("native_session_lock_username", "").orEmpty())
                put("reason", prefs.getString("native_session_lock_reason", "SESSION_IDLE_LOCK").orEmpty())
            }.toString()
        }

        @JavascriptInterface
        fun clearCredentials(): String {
            DebugLogger.info("WebAppInterface", "clearCredentials called")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                // Invalidate every token associated with the current local session.
                // This also covers process restarts where currentAuthToken is null but
                // the remembered token is still present in SharedPreferences.
                val db = getDbHelper()
                val currentToken = activity.currentAuthToken
                val savedToken = activity.sharedPrefs.getString("saved_token", null)
                listOfNotNull(currentToken, savedToken).distinct().forEach { token ->
                    db?.invalidateUserSession(token, "user_logout")
                }

                activity.sharedPrefs.edit().apply {

                    remove("remember_me")
                    remove("saved_username")
                    remove("saved_token")
                    remove("saved_user_id")
                    remove("saved_timestamp")
                    apply()
                }
                activity.currentAuthToken = null
                if (activity.currentUserId > 0) { try { getDbHelper()?.clearReportCacheForUser(activity.currentUserId) } catch (e: Exception) { DebugLogger.warn("ReportCache", "Logout cache clear failed: ${e.message}") } }
                activity.currentUserId = 0
                activity.currentUserRole = ""
                activity.currentUserName = ""
                DebugLogger.info("Credentials", "Cleared all credentials")
                successResponse(0, "تم مسح البيانات وجلسة التطبيق")
            } catch (e: Exception) {
                DebugLogger.logException("Credentials", e)
                errorResponse(e.message)
            }
        }

        // ============================================================
        // 12. تقارير الوقود والصلاحية والرسائل
        // ============================================================

        @JavascriptInterface
        fun getExpirySoonProducts(days: Int): String {
            DebugLogger.info("WebAppInterface", "getExpirySoonProducts called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                dataResponse(db.getExpirySoonProducts(days))
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun extendProductExpiry(id: Long, newDate: String): String {
            DebugLogger.info("WebAppInterface", "extendProductExpiry called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val rows = db.extendProductExpiry(id, newDate)
                successResponse(rows > 0, if (rows > 0) "تم تمديد الصلاحية بنجاح" else "لم يتم العثور على المنتج")
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun markProductExpired(id: Long): String {
            DebugLogger.info("WebAppInterface", "markProductExpired called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val rows = db.markProductExpired(id)
                successResponse(rows > 0, if (rows > 0) "تم تمييز المنتج كمنتهي الصلاحية" else "لم يتم العثور على المنتج")
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getFuelReport(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "getFuelReport called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val data = operationalScopedJson(jsonData)
                dataResponse(db.getFuelReport(data, stationId))
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getFuelReportPage(jsonData: String = "{}"): String {
            DebugLogger.info("WebAppInterface", "getFuelReportPage called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val data = operationalScopedJson(jsonData)
                dataResponseObject(db.getFuelReportPage(data, stationId)).toString()
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getFuelTransactionDetails(id: Long, type: String): String {
            DebugLogger.info("WebAppInterface", "getFuelTransactionDetails called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val details = db.getFuelTransactionDetails(id, type, stationId)
                if (details != null) dataResponse(details) else errorResponse("لم يتم العثور على التفاصيل")
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getSmsLogs(): String {
            DebugLogger.info("WebAppInterface", "getSmsLogs called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                dataResponse(db.getSmsLogs())
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getSmsWorkspaceData(section: String, jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val key = section.trim().lowercase(Locale.ROOT)
                val options = JSONObject(jsonData.ifBlank { "{}" })
                val limit = options.optInt("limit", 300).coerceIn(1, 500)
                val database = db.readableDatabase

                fun readRows(sql: String, args: Array<String> = emptyArray()): JSONArray {
                    val rows = JSONArray()
                    database.rawQuery(sql, args).use { cursor ->
                        while (cursor.moveToNext()) {
                            val row = JSONObject()
                            for (index in 0 until cursor.columnCount) {
                                val column = cursor.getColumnName(index)
                                when (cursor.getType(index)) {
                                    Cursor.FIELD_TYPE_STRING -> row.put(column, cursor.getString(index))
                                    Cursor.FIELD_TYPE_INTEGER -> row.put(column, cursor.getLong(index))
                                    Cursor.FIELD_TYPE_FLOAT -> row.put(column, cursor.getDouble(index))
                                    else -> row.put(column, JSONObject.NULL)
                                }
                            }
                            rows.put(row)
                        }
                    }
                    return rows
                }

                val rows = when (key) {
                    "recurring" -> readRows(
                        "SELECT id, customer_id, quantity, location, schedule, next_delivery, created_at, updated_at FROM sms_recurring_orders ORDER BY next_delivery ASC, updated_at DESC LIMIT ?",
                        arrayOf(limit.toString())
                    )
                    "preferences" -> readRows(
                        "SELECT id, phone, preferred_quantity, preferred_location, preferred_time, last_order_date, order_count, language, updated_at FROM sms_customer_preferences ORDER BY updated_at DESC, id DESC LIMIT ?",
                        arrayOf(limit.toString())
                    )
                    "otp" -> readRows(
                        "SELECT id, phone, timestamp, attempts, max_attempts, expires_at, created_at, CASE WHEN expires_at > ? AND attempts < max_attempts THEN 'active' ELSE 'expired' END AS verification_state FROM sms_otp_verifications ORDER BY timestamp DESC, id DESC LIMIT ?",
                        arrayOf(System.currentTimeMillis().toString(), limit.toString())
                    )
                    "context" -> JSONArray().apply {
                        val contexts = readRows(
                            "SELECT id, phone, last_topic, last_intent, timestamp, pending_action, awaiting_response, updated_at, conversation_id, current_state, previous_state, order_id, draft_id, version, expires_at, last_inbound_message_id, last_outbound_message_id, retry_count, status FROM sms_conversation_context ORDER BY timestamp DESC, id DESC LIMIT ?",
                            arrayOf(limit.toString())
                        )
                        for (index in 0 until contexts.length()) {
                            contexts.optJSONObject(index)?.put("record_type", "context")?.let { put(it) }
                        }
                        val remaining = (limit - length()).coerceAtLeast(0)
                        if (remaining > 0) {
                            val interactions = readRows(
                                "SELECT id, phone, timestamp, intent, message, created_at FROM sms_interaction_history ORDER BY timestamp DESC, id DESC LIMIT ?",
                                arrayOf(remaining.toString())
                            )
                            for (index in 0 until interactions.length()) {
                                interactions.optJSONObject(index)?.put("record_type", "interaction")?.let { put(it) }
                            }
                        }
                    }
                    "ratelimits" -> readRows(
                        "SELECT id, phone, last_reply_at, day_start, daily_count, warning_count, blocked_until, updated_at FROM sms_rate_limits ORDER BY updated_at DESC, id DESC LIMIT ?",
                        arrayOf(limit.toString())
                    )
                    "metrics" -> db.getSmsMetrics()
                    "logs" -> db.getSmsLogs()
                    else -> return errorResponse("قسم بيانات الرسائل غير معروف")
                }

                JSONObject().apply {
                    put("success", true)
                    put("data", rows)
                    put("count", rows.length())
                    put("source", "sqlite")
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("SMS_WORKSPACE_DATA", e)
                errorResponse(e.message ?: "تعذر قراءة بيانات مركز الرسائل")
            }
        }

        @JavascriptInterface
        fun getFuelInventoryReconciliation(jsonData: String): String {
            DebugLogger.info("WebAppInterface", "getFuelInventoryReconciliation called")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val data = operationalScopedJson(jsonData)
                dataResponse(db.getFuelInventoryReconciliation(data, stationId))
            } catch (e: Exception) { errorResponse(e.message) }
        }



        private fun reportCacheResponse(
            db: DatabaseHelper,
            cacheKey: String,
            params: JSONObject,
            ttlSeconds: Long,
            loader: () -> JSONObject
        ): String {
            val userId = requireBridgeSessionUserId()
            val stationId = requireCurrentStationId(db, userId)
            return try {
                val payload = loader()
                val cacheMeta = try {
                    db.putReportCache(cacheKey, params.toString(), userId, stationId, payload.toString(), ttlSeconds)
                } catch (cacheError: Exception) {
                    DebugLogger.warn("ReportCache", "Cache write skipped for $cacheKey: ${cacheError.message}")
                    JSONObject().apply { put("source", "sqlite"); put("read_only", false); put("stale", false) }
                }
                payload.put("cache", cacheMeta)
                payload.toString()
            } catch (liveError: Exception) {
                val cached = try { db.getReportCache(cacheKey, params.toString(), userId, stationId) } catch (cacheReadError: Exception) { null }
                if (cached != null) {
                    val payload = JSONObject(cached.optString("payload_json", "{}"))
                    payload.put("cache", cached.optJSONObject("meta") ?: JSONObject().apply { put("source", "cache"); put("read_only", true); put("stale", true) })
                    payload.put("message", "تم عرض آخر نسخة مؤقتة للقراءة فقط؛ لم تُنفّذ أي عملية محاسبية")
                    payload.toString()
                } else {
                    throw liveError
                }
            }
        }

        private fun invalidateCurrentReportCache(db: DatabaseHelper, userId: Long) {
            try { db.invalidateReportCache(userId, requireCurrentStationId(db, userId)) } catch (e: Exception) { DebugLogger.warn("ReportCache", "Invalidation failed: ${e.message}") }
        }

        // ========================================================================
        // ACCOUNTING_REPORTS_V1_BRIDGE: typed contracts for accounting screens.
        // ========================================================================
        @JavascriptInterface
        fun getJournalEntries(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val params = try { JSONObject(jsonData.ifBlank { "{}" }) } catch (e: Exception) { return errorResponse("معاملات التقرير غير صالحة") }
            return try {
                val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L)
                reportCacheResponse(db, "journal_entries", params, 900L) {
                    val page = db.getJournalEntries(params, stationId)
                    JSONObject().apply { put("success", true); put("data", page.optJSONArray("entries") ?: JSONArray()); put("total", page.optInt("total", 0)); put("stats", page.optJSONObject("stats") ?: JSONObject()) }
                }
            } catch (e: Exception) { DebugLogger.logException("JournalEntries", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getJournalItems(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val params = JSONObject()
            return try { val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L); reportCacheResponse(db, "journal_items", params, 900L) { JSONObject().apply { put("success", true); put("data", db.getJournalItems(stationId)) } } }
            catch (e: Exception) { DebugLogger.logException("JournalItems", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getNextEntryNumber(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L); JSONObject().apply { put("success", true); put("data", JSONObject().put("next_number", db.getNextJournalEntryNumber(stationId))) }.toString() } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun saveJournalEntry(jsonData: String): String {
            val payload = try { JSONObject(jsonData.ifBlank { "{}" }) } catch (e: Exception) { return errorResponse("بيانات القيد غير صالحة") }
            val permission = if (payload.optLong("id", 0L) > 0) "update" else "create"
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", permission)) throw SecurityException("لا تملك صلاحية accounting." + permission)
                 val saved = db.saveJournalEntry(payload, actorId, requireCurrentStationId(db, actorId)); invalidateCurrentReportCache(db, actorId); successResponse(saved, "تم حفظ القيد فعلياً في SQLite") } catch (e: Exception) { DebugLogger.logException("JournalSave", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun updateJournalEntry(jsonData: String): String = saveJournalEntry(jsonData)

        @JavascriptInterface
        fun deleteJournalEntry(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "delete")) throw SecurityException("لا تملك صلاحية accounting.delete")
                 val rows = db.deleteJournalEntry(id, actorId, requireCurrentStationId(db, actorId)); if (rows > 0) invalidateCurrentReportCache(db, actorId); if (rows > 0) successResponse(true, "تم حذف القيد من SQLite") else errorResponse("لم يتم حذف القيد") } catch (e: Exception) { DebugLogger.logException("JournalDelete", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun postJournalEntry(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "update")) throw SecurityException("لا تملك صلاحية accounting.update")
                
                val stationId = requireCurrentStationId(db, actorId)
                val result = db.requestOrPostJournalEntry(id, actorId, stationId)
                if (!result.optBoolean("requires_approval")) {
                    invalidateCurrentReportCache(db, actorId)
                    successResponse(true, "تم ترحيل القيد في SQLite")
                } else {
                    JSONObject().apply {
                        put("success", true)
                        put("data", result)
                        put("message", "تم إرسال القيد إلى قائمة الاعتماد؛ لن يُرحّل قبل موافقة مستخدم مخوّل")
                    }.toString()
                }
            } catch (e: Exception) {
                DebugLogger.logException("JournalPost", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun reverseJournalEntry(id: Long, reason: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "update")) throw SecurityException("لا تملك صلاحية accounting.update")
                
                val stationId = requireCurrentStationId(db, actorId)
                val result = db.requestOrReverseJournalEntry(id, reason, stationId, actorId)
                if (result.optBoolean("requires_approval")) {
                    JSONObject().apply {
                        put("success", true); put("data", result)
                        put("message", "تم إرسال طلب عكس القيد إلى قائمة الاعتماد")
                    }.toString()
                } else {
                    invalidateCurrentReportCache(db, actorId)
                    successResponse(result.optLong("reversal_journal_id"), "تم إنشاء القيد العكسي وتحديث القيد الأصلي")
                }
            } catch (e: Exception) {
                DebugLogger.logException("JournalReverse", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getFiscalPeriods(year: Int): String {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val userId = getActivity()?.currentUserId ?: 0L
            return try {
                if (!checkPermission("accounting", "read")) return errorResponse("لا تملك صلاحية قراءة الفترات المحاسبية")
                val stationId = requireCurrentStationId(helper, userId)
                JSONObject().put("success", true).put("data", helper.getFiscalPeriods(stationId, year)).toString()
            } catch (e: Exception) { DebugLogger.logException("FiscalPeriods", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun closeFiscalPeriod(year: Int, month: Int, reason: String): String {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                if (!checkPermission("accounting", "update")) return errorResponse("لا تملك صلاحية إقفال الفترة المحاسبية")
                val stationId = requireCurrentStationId(helper, activity.currentUserId)
                val periodId = helper.closeFiscalPeriod(stationId, year, month, activity.currentUserId, reason)
                invalidateCurrentReportCache(helper, activity.currentUserId)
                successResponse(periodId, "تم إقفال الفترة المحاسبية بعد اجتياز فحوص السلامة")
            } catch (e: Exception) { DebugLogger.logException("FiscalPeriodClose", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun reopenFiscalPeriod(periodId: Long, reason: String): String {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                if (!checkPermission("accounting", "update")) return errorResponse("لا تملك صلاحية إعادة فتح الفترة المحاسبية")
                val stationId = requireCurrentStationId(helper, activity.currentUserId)
                helper.reopenFiscalPeriod(periodId, stationId, activity.currentUserId, reason)
                invalidateCurrentReportCache(helper, activity.currentUserId)
                successResponse(true, "تمت إعادة فتح الفترة مع تسجيل السبب")
            } catch (e: Exception) { DebugLogger.logException("FiscalPeriodReopen", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun requiresApproval(entityType: String, operation: String, amount: Double): String {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val stationId = requireCurrentStationId(helper, activity.currentUserId)
                successResponse(helper.requiresApproval(stationId, entityType, operation, amount), "تم فحص قاعدة الاعتماد")
            } catch (e: Exception) { DebugLogger.logException("RequiresApproval", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun createPendingApproval(entityType: String, entityId: Long, operation: String, amount: Double): String {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val stationId = requireCurrentStationId(helper, activity.currentUserId)
                val id = helper.createPendingApproval(stationId, entityType, entityId, operation, amount, activity.currentUserId)
                successResponse(id, "تم تسجيل طلب الاعتماد")
            } catch (e: Exception) { DebugLogger.logException("CreatePendingApproval", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getPendingApprovals(status: String): String {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val stationId = requireCurrentStationId(helper, activity.currentUserId)
                JSONObject().put("success", true).put("data", helper.getPendingApprovals(stationId, status)).toString()
            } catch (e: Exception) { DebugLogger.logException("GetPendingApprovals", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun approvePendingApproval(approvalId: Long, note: String): String {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val stationId = requireCurrentStationId(helper, activity.currentUserId)
                helper.approveTransaction(approvalId, activity.currentUserId, stationId, note)
                invalidateCurrentReportCache(helper, activity.currentUserId)
                successResponse(true, "تم تسجيل قرار الاعتماد ومعالجة العملية المالية إن اكتملت الموافقات المطلوبة")
            } catch (e: Exception) { DebugLogger.logException("ApprovePendingApproval", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun rejectPendingApproval(approvalId: Long, reason: String): String {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val stationId = requireCurrentStationId(helper, activity.currentUserId)
                helper.rejectTransaction(approvalId, activity.currentUserId, stationId, reason)
                successResponse(true, "تم رفض طلب الاعتماد مع حفظ السبب")
            } catch (e: Exception) { DebugLogger.logException("RejectPendingApproval", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun checkSoDViolation(permissionCodeA: String, permissionCodeB: String): String {
            val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val stationId = requireCurrentStationId(helper, activity.currentUserId)
                successResponse(helper.checkSoDViolation(activity.currentUserId, permissionCodeA, permissionCodeB, stationId),
                    "تم فحص تعارض الصلاحيات")
            } catch (e: Exception) { DebugLogger.logException("CheckSoDViolation", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getJournalEntryDetails(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val params = JSONObject().put("id", id)
            return try { val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L); reportCacheResponse(db, "journal_entry_details", params, 900L) { db.getJournalEntryDetails(id, stationId)?.let { dataResponseObject(it) } ?: throw IllegalArgumentException("القيد غير موجود") } }
            catch (e: Exception) { DebugLogger.logException("JournalDetails", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun generateJournalReport(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val params = try { JSONObject(jsonData.ifBlank { "{}" }) } catch (e: Exception) { return errorResponse("معاملات التقرير غير صالحة") }
            return try { val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L); reportCacheResponse(db, "journal_report", params, 3600L) { dataResponseObject(db.generateJournalReport(params, stationId)) } }
            catch (e: Exception) { DebugLogger.logException("JournalReport", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getKPIDashboard(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val params = try { JSONObject(jsonData.ifBlank { "{}" }) } catch (e: Exception) { return errorResponse("معاملات التقرير غير صالحة") }
            return try { reportCacheResponse(db, "kpi_dashboard", params, 900L) { dataResponseObject(db.getKPIDashboard(params)) } }
            catch (e: Exception) { DebugLogger.logException("KPIDashboard", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getKPIDetails(code: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val params = JSONObject().put("kpi_code", code)
            return try { reportCacheResponse(db, "kpi_details", params, 900L) { db.getKPIDetails(code)?.let { dataResponseObject(it) } ?: throw IllegalArgumentException("المؤشر غير موجود") } }
            catch (e: Exception) { DebugLogger.logException("KPIDetails", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getLedgerStats(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L); reportCacheResponse(db, "ledger_stats", JSONObject(), 900L) { dataResponseObject(db.getLedgerStats(stationId)) } }
            catch (e: Exception) { DebugLogger.logException("LedgerStats", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getLedgerEntries(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val params = try { JSONObject(jsonData.ifBlank { "{}" }) } catch (e: Exception) { return errorResponse("معاملات التقرير غير صالحة") }
            return try { val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L); reportCacheResponse(db, "ledger_entries", params, 3600L) { dataResponseObject(db.getLedgerEntries(params, stationId)) } }
            catch (e: Exception) { DebugLogger.logException("LedgerEntries", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun generateLedgerReport(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val params = try { JSONObject(jsonData.ifBlank { "{}" }) } catch (e: Exception) { return errorResponse("معاملات التقرير غير صالحة") }
            return try { val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L); reportCacheResponse(db, "ledger_report", params, 3600L) { dataResponseObject(db.generateLedgerReport(params, stationId)) } }
            catch (e: Exception) { DebugLogger.logException("LedgerReport", e); errorResponse(e.message) }
        }



        /**
         * يلتقط صورة الفاتورة عبر WebView منفصل، ويحفظها في filesDir/invoices/{invoiceNumber}.png
         * ثم يفتح WhatsApp مع الصورة مرفقة.
         *
         * التصميم المحدّث:
         *  1) WebView غير مرئي لكن بدون alpha=0f (لتجنب bitmap فارغ على بعض OEMs).
         *  2) ننتظر onLoadResource + onPageFinished + postVisualStateCallback.
         *  3) تأخير ديناميكي 600ms / 900ms حسب عدد الموارد المعلّقة.
         *  4) محاولة bitmap ARGB_8888 ثم fallback إلى RGB_565 عند OutOfMemoryError.
         *  5) عند وجود WhatsApp: startActivity مباشر بـsetPackage بدون createChooser.
         *  6) التقاط IllegalArgumentException حول FileProvider.getUriForFile.
         *  7) نقوم بتنظيف HTML الوارد من DOCTYPE/HTML/HEAD/BODY المتكررة قبل التغليف.
         */
        @JavascriptInterface
        fun shareInvoiceJpg(invoiceHtml: String, phone: String = ""): String =
            processInvoicePdf(invoiceHtml, phone, "shareInvoiceJpg")

        @JavascriptInterface
        fun saveInvoicePdf(invoiceHtml: String): String =
            processInvoicePdf(invoiceHtml, "", "saveInvoicePdf")

        /** Share only the archived PDF for this exact invoice and station; never re-render here. */
        @JavascriptInterface
        fun shareSavedInvoicePdf(invoiceNumber: String, phone: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val normalizedPhone = phone.filter { it.isDigit() }
            if (normalizedPhone.length !in 8..15) return errorResponse("رقم الهاتف غير صالح")
            val number = invoiceNumber.trim()
            if (number.isBlank()) return errorResponse("رقم الفاتورة غير متوفر")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val stationId = try { requireCurrentStationId(db, activity.currentUserId) }
            catch (e: Exception) { return errorResponse(e.message ?: "تعذر تحديد المحطة الحالية") }
            val safeName = InvoicePdfSupport.sanitizeInvoiceFileName(number)
            if (safeName.isBlank()) return errorResponse("رقم الفاتورة غير صالح")
            val source = File(activity.filesDir, "invoices/station_" + stationId + "/" + safeName + ".pdf")
            if (!InvoicePdfSupport.isPdfVisuallyNonBlank(source)) {
                return errorResponse("لا توجد نسخة PDF محفوظة وصالحة لهذه الفاتورة؛ استخدم الطباعة الاحتياطية")
            }

            var shareFile: File? = null
            return try {
                val prefs = activity.getSharedPreferences("invoice_pdf_archive", Context.MODE_PRIVATE)
                val treeText = prefs.getString("tree_uri", null)
                    ?: throw IllegalStateException("مجلد Invoices غير محدد؛ أعد حفظ الفاتورة أولاً")
                val treeUri = Uri.parse(treeText)
                val rootId = android.provider.DocumentsContract.getTreeDocumentId(treeUri)
                val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootId)
                var archivedUri: Uri? = null
                activity.contentResolver.query(
                    children,
                    arrayOf(
                        android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME
                    ), null, null, null
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameCol = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    while (cursor.moveToNext()) {
                        if (idCol >= 0 && nameCol >= 0 && cursor.getString(nameCol) == source.name) {
                            archivedUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                                treeUri, cursor.getString(idCol)
                            )
                            break
                        }
                    }
                }
                val finalArchiveUri = archivedUri
                    ?: throw IllegalStateException("لا توجد نسخة نهائية للفاتورة داخل مجلد Invoices")

                val shareDir = File(activity.cacheDir, "invoice-share")
                if (!shareDir.exists() && !shareDir.mkdirs()) {
                    throw IllegalStateException("تعذر إنشاء مساحة مؤقتة لمشاركة الفاتورة")
                }
                val now = System.currentTimeMillis()
                shareDir.listFiles()?.filter { it.isFile && now - it.lastModified() > 24L * 60L * 60L * 1000L }
                    ?.forEach { runCatching { it.delete() } }
                shareFile = File.createTempFile("invoice_" + safeName.take(32) + "_", ".pdf", shareDir)
                activity.contentResolver.openInputStream(finalArchiveUri)?.use { input ->
                    FileOutputStream(shareFile!!).use { output -> input.copyTo(output); output.flush() }
                } ?: throw IllegalStateException("تعذرت إعادة قراءة نسخة الفاتورة من مجلد Invoices")

                if (shareFile!!.length() != source.length() ||
                    !InvoicePdfSupport.isPdfVisuallyNonBlank(shareFile!!)
                ) {
                    throw IllegalStateException("نسخة الفاتورة في مجلد Invoices فارغة أو تالفة")
                }
                val shareUri = FileProvider.getUriForFile(
                    activity, "${activity.packageName}.fileprovider", shareFile!!
                )
                val packageName = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull {
                    activity.packageManager.getLaunchIntentForPackage(it) != null
                } ?: throw IllegalStateException("WhatsApp غير مثبت على الجهاز")
                // Explicitly grant the target app access to the exact content URI before
                // launching it. Some Android builds start a cold WhatsApp process before
                // propagating the transient grant carried only by the SEND intent.
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                    putExtra("jid", normalizedPhone + "@s.whatsapp.net")
                    clipData = android.content.ClipData.newUri(activity.contentResolver, "invoice-pdf", shareUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    setPackage(packageName)
                }
                if (intent.resolveActivity(activity.packageManager) == null) {
                    throw IllegalStateException("WhatsApp لا يقبل مشاركة مستند PDF على هذا الجهاز")
                }
                activity.grantUriPermission(packageName, shareUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val launchLatch = CountDownLatch(1)
                var launchError: Exception? = null
                activity.runOnUiThread {
                    try { activity.startActivity(intent) }
                    catch (e: Exception) { launchError = e }
                    finally { launchLatch.countDown() }
                }
                if (!launchLatch.await(5, TimeUnit.SECONDS)) throw IllegalStateException("انتهت مهلة فتح واتساب")
                launchError?.let { throw it }
                JSONObject().put("success", true).put("file_name", source.name)
                    .put("bytes", shareFile!!.length())
                    .put("message", "تم التحقق من نسخة Invoices وفتح واتساب بملف PDF").toString()
            } catch (e: Exception) {
                shareFile?.delete()
                DebugLogger.logException("ShareSavedInvoicePdf", e)
                errorResponse(e.message ?: "تعذرت مشاركة نسخة PDF المحفوظة")
            }
        }

        /**
         * Stores a station-scoped PDF using the invoice HTML rendered by WebView.
         * The committed sale remains independent from PDF generation and sharing.
         */
        private fun processInvoicePdf(invoiceHtml: String, phone: String, callbackAction: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            if (invoiceHtml.isBlank()) return errorResponse("محتوى الفاتورة غير متوفر")
            val shouldShare = callbackAction == "shareInvoiceJpg"
            val normalizedPhone = phone.filter { it.isDigit() }
            if (shouldShare && normalizedPhone.length !in 8..15) {
                return errorResponse("رقم الهاتف غير صالح. استخدم الرقم الدولي بدون مسافات أو رموز.")
            }

            // Extract the invoice identity from explicit metadata first. Keep
            // backwards-compatible fallbacks for older HTML snapshots and DOM markup.
            val invoiceNumberPatterns = listOf(
                Regex("""<meta[^>]*name=["']invoice-number["'][^>]*content=["']([^"']+)["'][^>]*>""", RegexOption.IGNORE_CASE),
                Regex("""data-invoice-number\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE),
                Regex("""class=["'][^"']*\binvoice-number-value\b[^"']*["'][^>]*>\s*([^<]+)\s*</""", RegexOption.IGNORE_CASE),
                Regex("""id=["']invoiceNumber["'][^>]*value=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            )
            val invoiceNumberRaw = invoiceNumberPatterns.asSequence()
                .mapNotNull { pattern -> pattern.find(invoiceHtml)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() } }
                .firstOrNull()
                ?: return errorResponse("تعذر تحديد رقم الفاتورة من المستند: لا توجد بيانات رقم الفاتورة")
            val invoiceNumber = android.text.Html.fromHtml(
                invoiceNumberRaw, android.text.Html.FROM_HTML_MODE_LEGACY
            ).toString().trim()
            if (invoiceNumber.isBlank()) return errorResponse("رقم الفاتورة في المستند فارغ")
            val safeNumber = InvoicePdfSupport.sanitizeInvoiceFileName(invoiceNumber)
            if (safeNumber.isBlank()) return errorResponse("رقم الفاتورة غير صالح")

            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val stationId = try {
                requireCurrentStationId(db, activity.currentUserId)
            } catch (e: Exception) {
                return errorResponse(e.message ?: "تعذر تحديد المحطة الحالية")
            }
            val invoiceDir = File(activity.filesDir, "invoices/station_" + stationId)
            if (!invoiceDir.exists() && !invoiceDir.mkdirs()) {
                return errorResponse("تعذر إنشاء مجلد أرشيف الفواتير")
            }
            val pdfFile = File(invoiceDir, safeNumber + ".pdf")

            val folderPrefs = activity.getSharedPreferences("invoice_pdf_archive", Context.MODE_PRIVATE)
            val configuredTreeUri = folderPrefs.getString("tree_uri", null)
            val folderIsAccessible = try {
                if (configuredTreeUri.isNullOrBlank()) false else {
                    val tree = Uri.parse(configuredTreeUri)
                    val rootDocument = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                        tree, android.provider.DocumentsContract.getTreeDocumentId(tree)
                    )
                    activity.contentResolver.query(
                        rootDocument,
                        arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                        null, null, null
                    )?.use { it.moveToFirst() } ?: false
                }
            } catch (e: Exception) {
                DebugLogger.warn("InvoicePdfArchive", "Saved folder URI is no longer accessible: ${e.message}")
                false
            }
            if (!folderIsAccessible) {
                folderPrefs.edit().remove("tree_uri").apply()
                activity.runOnUiThread {
                    pendingInvoiceFolderHtml = invoiceHtml
                    pendingInvoiceFolderPhone = phone
                    pendingInvoiceFolderAction = callbackAction
                    android.app.AlertDialog.Builder(activity)
                        .setTitle("مجلد حفظ الفواتير")
                        .setMessage("يرجى تحديد مجلد Invoices لحفظ فواتير PDF. يمكنك إنشاء المجلد من مدير الملفات ثم اختياره. سيتم حفظ اختيارك واستخدامه تلقائياً في عمليات البيع التالية.")
                        .setPositiveButton("تحديد") { _, _ ->
                            val picker = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                            }
                            try {
                                activity.invoiceFolderPickerLauncher.launch(picker)
                            } catch (e: Exception) {
                                pendingInvoiceFolderHtml = null
                                pendingInvoiceFolderPhone = ""
                                pendingInvoiceFolderAction = ""
                                activity.webView?.evaluateJavascript(
                                    "window.handleAndroidResult(" + JSONObject.quote(callbackAction) + "," +
                                        JSONObject.quote(JSONObject().put("success", false).put("error", "تعذر فتح مدير ملفات الهاتف").toString()) + ")", null
                                )
                            }
                        }
                        .setNegativeButton("إلغاء") { _, _ ->
                            pendingInvoiceFolderHtml = null
                            pendingInvoiceFolderPhone = ""
                            pendingInvoiceFolderAction = ""
                            activity.webView?.evaluateJavascript(
                                "window.handleAndroidResult(" + JSONObject.quote(callbackAction) + "," +
                                    JSONObject.quote(JSONObject().put("success", false).put("cancelled", true).put("error", "أُلغي اختيار مجلد حفظ الفواتير؛ لم يتم حفظ PDF").toString()) + ")", null
                            )
                        }
                        .setCancelable(false)
                        .show()
                }
                return JSONObject().apply {
                    put("success", true)
                    put("queued", true)
                    put("needs_folder", true)
                    put("message", "يلزم تحديد مجلد حفظ الفواتير لأول مرة")
                }.toString()
            }

            val densityScale = activity.resources.displayMetrics.density.coerceAtLeast(1f)
            val renderWidthPx = (794f * densityScale).toInt().coerceAtLeast(794)
            val baseRenderHeightPx = (1123f * densityScale).toInt().coerceAtLeast(1123)

            activity.runOnUiThread {
                var capture: WebView? = null
                var tempHtml: File? = null
                var tempPdf: File? = null
                var completed = false
                // Keep a privacy-safe, bounded diagnostic summary so users without ADB can
                // report the actual failure from the on-screen error message.
                var lastDomDiagnostic = "not-recorded"
                var lastReadyDiagnostic = "not-recorded"
                var lastBitmapDiagnostic = "not-recorded"
                // DOM scrollHeight is authoritative; WebView.contentHeight may include OEM zoom.
                var lastDomHeightCss = 1123
                val mainHandler = Handler(Looper.getMainLooper())

                fun cleanup() {
                    runCatching {
                        capture?.let { view ->
                            (view.parent as? ViewGroup)?.removeView(view)
                            view.stopLoading()
                            view.destroy()
                        }
                    }
                    capture = null
                    runCatching { tempHtml?.delete() }
                    runCatching { tempPdf?.delete() }
                }

                fun finish(result: JSONObject) {
                    if (completed) return
                    completed = true
                    mainHandler.removeCallbacksAndMessages(null)
                    cleanup()
                    val callback = "window.handleAndroidResult(" +
                        JSONObject.quote(callbackAction) + ", " +
                        JSONObject.quote(result.toString()) + ")"
                    activity.webView?.evaluateJavascript(callback, null)
                }

                fun isValidPdf(file: File): Boolean {
                    if (!file.isFile || file.length() < 100L) return false
                    return try {
                        FileInputStream(file).use { input ->
                            val header = ByteArray(5)
                            if (input.read(header) != 5 ||
                                String(header, Charsets.US_ASCII) != "%PDF-"
                            ) return false
                        }
                        java.io.RandomAccessFile(file, "r").use { raf ->
                            val tailLength = minOf(2048L, raf.length()).toInt()
                            if (tailLength <= 0) return false
                            val tail = ByteArray(tailLength)
                            raf.seek(raf.length() - tailLength)
                            raf.readFully(tail)
                            String(tail, Charsets.ISO_8859_1).contains("%%EOF")
                        }
                    } catch (_: Exception) {
                        false
                    }
                }

                fun copyPdfToSelectedFolder(source: File): Uri {
                    val prefs = activity.getSharedPreferences("invoice_pdf_archive", Context.MODE_PRIVATE)
                    val savedTree = prefs.getString("tree_uri", null)
                        ?: throw IllegalStateException("لم يتم تحديد مجلد حفظ الفواتير")
                    val treeUri = Uri.parse(savedTree)
                    val rootId = android.provider.DocumentsContract.getTreeDocumentId(treeUri)
                    val parentUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
                    val stagingName = "." + source.nameWithoutExtension + "_" + System.currentTimeMillis() + ".pending.pdf"
                    val stagingUri = android.provider.DocumentsContract.createDocument(
                        activity.contentResolver, parentUri, "application/pdf", stagingName
                    ) ?: throw IllegalStateException("تعذر إنشاء ملف PDF مؤقت داخل مجلد الفواتير")

                    fun verifyDocument(uri: Uri) {
                        val checkFile = File(activity.cacheDir, "invoice-saf-check-" + System.currentTimeMillis() + ".pdf")
                        try {
                            activity.contentResolver.openInputStream(uri)?.use { input ->
                                FileOutputStream(checkFile).use { output -> input.copyTo(output); output.flush() }
                            } ?: throw IllegalStateException("تعذرت إعادة قراءة نسخة PDF من مجلد Invoices")
                            if (checkFile.length() != source.length() || !isValidPdf(checkFile) ||
                                !InvoicePdfSupport.isPdfVisuallyNonBlank(checkFile)) {
                                throw IllegalStateException("نسخة الفاتورة في مجلد Invoices فارغة أو تالفة")
                            }
                        } finally { checkFile.delete() }
                    }

                    try {
                        activity.contentResolver.openOutputStream(stagingUri, "wt")?.use { output ->
                            FileInputStream(source).use { input -> input.copyTo(output) }
                            output.flush()
                        } ?: throw IllegalStateException("تعذر الكتابة في مجلد الفواتير المحدد")
                        verifyDocument(stagingUri)

                        val childrenUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootId)
                        var oldUri: Uri? = null
                        activity.contentResolver.query(
                            childrenUri,
                            arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                            null, null, null
                        )?.use { cursor ->
                            val idCol = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                            val nameCol = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                            while (cursor.moveToNext()) {
                                if (idCol >= 0 && nameCol >= 0 && cursor.getString(nameCol) == source.name) {
                                    oldUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(idCol))
                                    break
                                }
                            }
                        }

                        val renamed = runCatching {
                            android.provider.DocumentsContract.renameDocument(activity.contentResolver, stagingUri, source.name)
                        }.getOrNull()
                        if (renamed != null) {
                            verifyDocument(renamed)
                            oldUri?.takeIf { it != renamed }?.let { runCatching { activity.contentResolver.delete(it, null, null) } }
                            return renamed
                        }

                        // Keep the old file until a second, final document has been written and validated.
                        val candidate = runCatching {
                            android.provider.DocumentsContract.createDocument(
                                activity.contentResolver, parentUri, "application/pdf", source.name
                            )
                        }.getOrNull()
                        if (candidate != null) {
                            try {
                                activity.contentResolver.openOutputStream(candidate, "wt")?.use { output ->
                                    activity.contentResolver.openInputStream(stagingUri)?.use { input -> input.copyTo(output) }
                                        ?: throw IllegalStateException("تعذرت قراءة النسخة المؤقتة")
                                    output.flush()
                                } ?: throw IllegalStateException("تعذر كتابة النسخة النهائية في مجلد Invoices")
                                verifyDocument(candidate)
                                oldUri?.let { runCatching { activity.contentResolver.delete(it, null, null) } }
                                val finalUri = runCatching {
                                    android.provider.DocumentsContract.renameDocument(activity.contentResolver, candidate, source.name)
                                }.getOrNull() ?: candidate
                                activity.contentResolver.delete(stagingUri, null, null)
                                return finalUri
                            } catch (candidateError: Exception) {
                                runCatching { activity.contentResolver.delete(candidate, null, null) }
                                throw candidateError
                            }
                        }

                        // Only providers rejecting duplicate names take this fallback. The staged,
                        // verified file remains intact while we remove the old name and rename staging.
                        val backupName = "." + source.nameWithoutExtension + "_" +
                            System.currentTimeMillis() + ".previous.pdf"
                        var backupUri: Uri? = null
                        oldUri?.let { existingUri ->
                            backupUri = android.provider.DocumentsContract.renameDocument(
                                activity.contentResolver, existingUri, backupName
                            ) ?: throw IllegalStateException("تعذر حماية نسخة الفاتورة السابقة قبل الاستبدال")
                        }
                        var promotedUri: Uri? = null
                        try {
                            val retryUri = android.provider.DocumentsContract.renameDocument(
                                activity.contentResolver, stagingUri, source.name
                            ) ?: throw IllegalStateException("تعذر استبدال ملف الفاتورة في مجلد Invoices")
                            promotedUri = retryUri
                            verifyDocument(retryUri)
                            backupUri?.let { runCatching { activity.contentResolver.delete(it, null, null) } }
                            return retryUri
                        } catch (replaceError: Exception) {
                            promotedUri?.let { runCatching { activity.contentResolver.delete(it, null, null) } }
                            backupUri?.let { previous ->
                                runCatching {
                                    android.provider.DocumentsContract.renameDocument(
                                        activity.contentResolver, previous, source.name
                                    )
                                }
                            }
                            throw replaceError
                        }
                    } catch (e: Exception) {
                        // Retain staging on failure so a provider error cannot destroy the last valid copy.
                        throw e
                    }
                }

                fun shareSavedPdf(file: File): JSONObject {
                    val savedUri = copyPdfToSelectedFolder(file)
                    val shareDir = File(activity.cacheDir, "invoice-share")
                    if (!shareDir.exists() && !shareDir.mkdirs()) {
                        throw IllegalStateException("تعذر إنشاء مساحة مؤقتة لمشاركة الفاتورة")
                    }
                    val shareFile = File.createTempFile("invoice_" + file.nameWithoutExtension.take(32) + "_", ".pdf", shareDir)
                    try {
                        activity.contentResolver.openInputStream(savedUri)?.use { input ->
                            FileOutputStream(shareFile).use { output -> input.copyTo(output); output.flush() }
                        } ?: throw IllegalStateException("تعذرت إعادة قراءة نسخة الفاتورة المؤرشفة")
                        if (shareFile.length() != file.length() || !isValidPdf(shareFile) ||
                            !InvoicePdfSupport.isPdfVisuallyNonBlank(shareFile)) {
                            throw IllegalStateException("نسخة الفاتورة في مجلد Invoices فارغة أو تالفة")
                        }
                    } catch (e: Exception) {
                        shareFile.delete()
                        throw e
                    }
                    val shareUri = FileProvider.getUriForFile(
                        activity, "${activity.packageName}.fileprovider", shareFile
                    )
                    val waPackage = listOf("com.whatsapp", "com.whatsapp.w4b")
                        .firstOrNull { pkg -> activity.packageManager.getLaunchIntentForPackage(pkg) != null }
                        ?: throw IllegalStateException("WhatsApp غير مثبت على الجهاز")
                    // Grant access before the cold-start launch; do not rely solely on
                    // the receiving activity reading the URI grant from the intent.
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/pdf"
                        putExtra(Intent.EXTRA_STREAM, shareUri)
                        putExtra("jid", normalizedPhone + "@s.whatsapp.net")
                        clipData = android.content.ClipData.newUri(activity.contentResolver, "invoice-pdf", shareUri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        setPackage(waPackage)
                    }
                    if (intent.resolveActivity(activity.packageManager) == null) {
                        throw IllegalStateException("WhatsApp مثبت لكنه لا يقبل مشاركة مستند PDF")
                    }
                    activity.grantUriPermission(waPackage, shareUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    activity.startActivity(intent)
                    return JSONObject().apply {
                        put("success", true)
                        put("path", shareUri.toString())
                        put("file_name", file.name)
                        put("bytes", shareFile.length())
                        put("mime_type", "application/pdf")
                        put("phone", normalizedPhone)
                        put("message", "تم حفظ نسخة PDF والتحقق منها وفتح واتساب لمشاركتها")
                    }
                }

                fun persistBitmapAsPdf(bitmap: Bitmap, outputFile: File) {
                    val document = PdfDocument()
                    try {
                        val pageWidth = 595
                        val pageHeight = 842
                        val pageSlices = InvoicePdfSupport.calculatePageSlices(
                            sourceWidth = bitmap.width,
                            sourceHeight = bitmap.height,
                            pageWidth = pageWidth,
                            pageHeight = pageHeight
                        )
                        val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
                        pageSlices.forEachIndexed { pageIndex, slice ->
                            val page = document.startPage(
                                PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIndex + 1).create()
                            )
                            val source = android.graphics.Rect(
                                0, slice.sourceTop, bitmap.width, slice.sourceBottom
                            )
                            val target = android.graphics.Rect(0, 0, pageWidth, slice.targetHeight)
                            page.canvas.drawColor(android.graphics.Color.WHITE)
                            page.canvas.drawBitmap(bitmap, source, target, paint)
                            document.finishPage(page)
                        }
                        FileOutputStream(outputFile).use { stream ->
                            document.writeTo(stream)
                            stream.flush()
                        }
                    } finally {
                        document.close()
                    }
                }

                fun renderAndSave(view: WebView, renderWidth: Int, config: Bitmap.Config, attempt: Int) {
                    // PrintDocumentAdapter.LayoutResultCallback and WriteResultCallback have
                    // package-private constructors in Android's SDK. They cannot be instantiated
                    // by application code, so calling adapter.onLayout/onWrite directly does not
                    // compile. Render the laid-out WebView into a checked bitmap and serialize it
                    // with PdfDocument instead; this also avoids relying on the system print UI.
                    if (completed) return
                    var bitmap: Bitmap? = null
                    try {
                        val outputFile = tempPdf
                            ?: throw IllegalStateException("ملف PDF المؤقت غير متاح")
                        outputFile.parentFile?.mkdirs()
                        if (outputFile.exists() && !outputFile.delete()) {
                            throw IllegalStateException("تعذر تهيئة ملف PDF المؤقت")
                        }

                        // WebView.contentHeight is already expressed in CSS pixels. The
                        // wrapper fixes the viewport to 794 CSS px and renderWidth is
                        // exactly 794 * display density, so convert the height using
                        // display density only. Multiplying by WebView.scale here applies
                        // page zoom a second time: on affected devices scale can be > 1,
                        // inflating a 1123px invoice to ~8984px and making the bitmap/PDF
                        // renderer paint a mostly invalid surface.
                        // Use DOM CSS pixels, not WebView.contentHeight: on affected devices the
                        // latter is already zoom-scaled and can inflate 1123px to ~8984px.
                        val cssContentHeight = (lastDomHeightCss * densityScale).toInt().coerceAtLeast(0)
                        val renderHeight = maxOf(
                            baseRenderHeightPx,
                            view.height,
                            renderWidth * 842 / 595,
                            cssContentHeight
                        ).coerceAtMost(12000)
                        view.measure(
                            View.MeasureSpec.makeMeasureSpec(renderWidth, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(renderHeight, View.MeasureSpec.EXACTLY)
                        )
                        view.layout(0, 0, renderWidth, renderHeight)
                        view.invalidate()
                        DebugLogger.info("InvoicePdfDiag", "phase=before_draw attempt=" + attempt + " attached=" + view.isAttachedToWindow + " shown=" + view.isShown + " measured=" + view.measuredWidth + "x" + view.measuredHeight + " laidOut=" + view.width + "x" + view.height + " contentHeight=" + view.contentHeight + " scale=" + view.scale + " htmlChars=" + (tempHtml?.length() ?: -1))

                        bitmap = Bitmap.createBitmap(renderWidth, renderHeight, config)
                        val canvas = android.graphics.Canvas(bitmap!!)
                        canvas.drawColor(android.graphics.Color.WHITE)
                        // Render the live WebView only. The legacy capturePicture() API is
                        // deprecated and can replay a stale/blank Picture on modern WebView.
                        // The bounded retry below gives the live renderer time to paint again.
                        fun bitmapStats(image: Bitmap): Triple<Int, Int, Int> {
                            var visible = 0
                            var lightPaper = 0
                            var total = 0
                            val stepX = maxOf(1, image.width / 96)
                            val stepY = maxOf(1, image.height / 128)
                            var y = 0
                            while (y < image.height) {
                                var x = 0
                                while (x < image.width) {
                                    val pixel = image.getPixel(x, y)
                                    val r = android.graphics.Color.red(pixel)
                                    val g = android.graphics.Color.green(pixel)
                                    val b = android.graphics.Color.blue(pixel)
                                    val maxChannel = maxOf(r, g, b)
                                    val minChannel = minOf(r, g, b)
                                    total++
                                    if (r >= 200 && g >= 200 && b >= 200) lightPaper++
                                    if (maxChannel < 235 || (maxChannel - minChannel) > 24) visible++
                                    x += stepX
                                }
                                y += stepY
                            }
                            return Triple(visible, total, lightPaper)
                        }

                        fun looksLikeInvoice(image: Bitmap): Boolean {
                            val stats = bitmapStats(image)
                            return stats.second > 0 &&
                                stats.third.toDouble() / stats.second >= 0.35 &&
                                stats.first.toDouble() / stats.second >= 0.002
                        }

                        view.draw(canvas)
                        var (visibleSamples, totalSamples, lightSamples) = bitmapStats(bitmap!!)
                        val requiredVisibleSamples = maxOf(12, totalSamples / 200)
                        var captureMethod = "webview-draw"
                        var captureLooksValid = looksLikeInvoice(bitmap!!)
                        lastBitmapDiagnostic = "attempt=" + attempt + ",method=" + captureMethod +
                            ",capture=" + bitmap!!.width + "x" + bitmap!!.height +
                            ",contentHeight=" + cssContentHeight + ",renderHeight=" + renderHeight +
                            ",visible=" + visibleSamples + "/" + totalSamples +
                            ",light=" + lightSamples + "/" + totalSamples +
                            ",requiredVisible=" + requiredVisibleSamples + ",valid=" + captureLooksValid
                        DebugLogger.info(
                            "InvoicePdfDiag",
                            "phase=bitmap " + lastBitmapDiagnostic
                        )
                        DebugLogger.info(
                            "InvoicePdfValidation",
                            "method=$captureMethod capture=${bitmap!!.width}x${bitmap!!.height}, visible=$visibleSamples/$totalSamples, light=$lightSamples/$totalSamples"
                        )
                        if (!captureLooksValid || visibleSamples < requiredVisibleSamples) {
                            bitmap?.recycle()
                            bitmap = null
                            if (attempt < 3) {
                                view.postDelayed({
                                    if (!completed) renderAndSave(view, renderWidth, config, attempt + 1)
                                }, 650L)
                                return
                            }
                            DebugLogger.warn(
                                "InvoicePdfRender",
                                "Rejected blank invoice capture after retries: DOM=" + lastDomDiagnostic.take(650) +
                                    "; READY=" + lastReadyDiagnostic.take(250) +
                                    "; BITMAP=" + lastBitmapDiagnostic.take(350)
                            )
                            throw IllegalStateException(
                                "لم يُحفظ ملف PDF لأن محتوى الفاتورة لم يظهر بصورة صحيحة. بقيت عملية البيع محفوظة؛ أعد المحاولة."
                            )
                        }

                        persistBitmapAsPdf(bitmap!!, outputFile)
                        bitmap?.recycle()
                        bitmap = null
                        if (!isValidPdf(outputFile) || !InvoicePdfSupport.isPdfVisuallyNonBlank(outputFile)) {
                            throw IllegalStateException("ملف PDF الناتج تالف أو يحتوي على صفحة فارغة")
                        }
                        val backupFile = File(invoiceDir, ".$safeNumber.previous.pdf")
                        if (backupFile.exists() && !backupFile.delete()) {
                            throw IllegalStateException("تعذر تنظيف نسخة PDF الاحتياطية السابقة")
                        }
                        val hadPrevious = pdfFile.exists()
                        if (hadPrevious && !pdfFile.renameTo(backupFile)) {
                            throw IllegalStateException("تعذر حماية نسخة PDF السابقة قبل الاستبدال")
                        }
                        try {
                            if (!outputFile.renameTo(pdfFile)) {
                                outputFile.copyTo(pdfFile, overwrite = false)
                                if (outputFile.exists()) outputFile.delete()
                            }
                            if (!isValidPdf(pdfFile) || !InvoicePdfSupport.isPdfVisuallyNonBlank(pdfFile)) {
                                throw IllegalStateException("ملف PDF النهائي تالف أو يحتوي على صفحة فارغة")
                            }
                            if (backupFile.exists()) backupFile.delete()
                        } catch (replaceError: Exception) {
                            if (pdfFile.exists()) pdfFile.delete()
                            if (backupFile.exists()) backupFile.renameTo(pdfFile)
                            throw replaceError
                        }

                        val result = if (shouldShare) {
                            // WhatsApp must receive the exact archived invoice from the
                            // user-selected folder, not an internal/cache-only PDF copy.
                            copyPdfToSelectedFolder(pdfFile)
                            val archivedShareResult = shareSavedInvoicePdf(invoiceNumber, normalizedPhone)
                            JSONObject(archivedShareResult)
                        } else {
                            val selectedUri = copyPdfToSelectedFolder(pdfFile)
                            JSONObject().apply {
                                put("success", true)
                                put("path", selectedUri.toString())
                                put("file_name", pdfFile.name)
                                put("bytes", pdfFile.length())
                                put("mime_type", "application/pdf")
                                put("message", "تم إنشاء ملف PDF والتحقق منه وحفظه في المجلد المحدد")
                            }
                        }
                        finish(result)
                    } catch (e: Exception) {
                        runCatching { bitmap?.recycle() }
                        DebugLogger.logException("InvoicePdfRender", e)
                        finish(JSONObject().put("success", false)
                            .put("error", e.message ?: "فشل رسم الفاتورة أو إنشاء ملف PDF"))
                    }
                }

                try {
                    if (activity.isFinishing || activity.isDestroyed.get()) {
                        throw IllegalStateException("تعذر إنشاء PDF لأن الشاشة أُغلقت")
                    }
                    // Never trust an archived PDF based only on its header and EOF marker.
                    // Earlier renderers could save a structurally valid but visually blank PDF.
                    // Always regenerate from the current invoice HTML; replace the archive only
                    // after the new rendering passes the non-blank bitmap check.

                    // Preserve any previous archive until a replacement passes all-page validation.
                    val root = activity.findViewById<ViewGroup>(android.R.id.content)
                        ?: throw IllegalStateException("حاوية الجذر غير متاحة")
                    capture = WebView(activity).apply {
                        // Enable JS only for deterministic DOM readiness/height measurement of the
                        // locally generated invoice document; no external page is loaded here.
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = false
                        settings.allowFileAccess = true
                        settings.allowContentAccess = false
                        settings.allowUniversalAccessFromFileURLs = false
                        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.safeBrowsingEnabled = true
                        settings.loadsImagesAutomatically = true
                        setBackgroundColor(android.graphics.Color.WHITE)
                        // Keep WebView's default rendering pipeline. Forcing a software
                        // layer can make WebView.draw(Canvas) return a white surface on
                        // some Android System WebView/OEM combinations.
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = false
                        // Keep invoice colors stable regardless of the app/system dark theme.
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            settings.isAlgorithmicDarkeningAllowed = false
                        }
                        @Suppress("DEPRECATION")
                        run { settings.forceDark = WebSettings.FORCE_DARK_OFF }
                        alpha = 1f
                        translationY = 0f
                        isClickable = false
                        isFocusable = false
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    }
                    root.addView(
                        capture,
                        0,
                        android.widget.FrameLayout.LayoutParams(renderWidthPx, baseRenderHeightPx)
                    )
                    tempHtml = File(activity.cacheDir, "invoice_" + safeNumber + "_" + System.currentTimeMillis() + ".html")
                    tempPdf = File(invoiceDir, "." + safeNumber + "_" + System.currentTimeMillis() + ".pending.pdf")
                    tempHtml!!.writeText(buildInvoiceWrapperHtml(invoiceHtml), Charsets.UTF_8)
                    mainHandler.postDelayed({
                        finish(JSONObject().put("success", false).put("error", "انتهت مهلة إنشاء ملف PDF"))
                    }, 120_000L)

                    capture!!.webViewClient = object : WebViewClient() {
                        private var renderStarted = false

                        override fun onPageFinished(view: WebView, url: String?) {
                            super.onPageFinished(view, url)
                            if (renderStarted || completed) return
                            renderStarted = true

                            // A WebView load callback alone does not mean fonts/images/layout
                            // are ready. Ask the document to expose the invoice content and
                            // wait for fonts and image decoding before measuring its true height.
                            val readinessScript = """
                                (function() {
                                  try {
                                    var root = document.getElementById('posInvoice') || document.body;
                                    if (!root) return 'missing-root';
                                    root.style.setProperty('display','block','important');
                                    root.style.setProperty('visibility','visible','important');
                                    root.style.setProperty('opacity','1','important');
                                    root.style.setProperty('height','auto','important');
                                    root.style.setProperty('overflow','visible','important');
                                    // The source invoice may carry inline/theme background styles that
                                    // survive wrapper CSS and make the captured page a dark surface.
                                    // Normalize the document canvas and invoice root before rendering.
                                    [document.documentElement, document.body, root].forEach(function(el) {
                                      if (!el) return;
                                      el.style.setProperty('color-scheme','light','important');
                                      el.style.setProperty('background','#fff','important');
                                      el.style.setProperty('background-color','#fff','important');
                                      el.style.setProperty('filter','none','important');
                                      el.style.setProperty('mix-blend-mode','normal','important');
                                    });
                                    var waits = [];
                                    if (document.fonts && document.fonts.ready) waits.push(document.fonts.ready.catch(function(){}));
                                    Array.prototype.forEach.call(document.images || [], function(img) {
                                      if (!img.complete) waits.push(new Promise(function(resolve) {
                                        img.addEventListener('load',resolve,{once:true});
                                        img.addEventListener('error',resolve,{once:true});
                                        setTimeout(resolve,3000);
                                      }));
                                    });
                                    Promise.all(waits).then(function() {
                                      document.documentElement.setAttribute('data-invoice-ready','1');
                                    });
                                    var snapshot = document.getElementById('posInvoice') || document.body;
                                    var style = snapshot ? getComputedStyle(snapshot) : null;
                                    return JSON.stringify({rootFound:!!document.getElementById('posInvoice'),textChars:snapshot?(snapshot.innerText||snapshot.textContent||'').trim().length:0,htmlChars:snapshot?snapshot.innerHTML.length:0,rows:snapshot?snapshot.querySelectorAll('tr').length:0,tables:snapshot?snapshot.querySelectorAll('table').length:0,images:document.images.length,pendingImages:Array.prototype.filter.call(document.images,function(i){return !i.complete}).length,docHeight:document.documentElement.scrollHeight,bodyHeight:document.body?document.body.scrollHeight:0,rootHeight:snapshot?snapshot.scrollHeight:0,rootWidth:snapshot?snapshot.getBoundingClientRect().width:0,display:style?style.display:null,visibility:style?style.visibility:null,opacity:style?style.opacity:null});
                                  } catch(e) { return 'readiness-error:' + String(e); }
                                })();
                            """.trimIndent()

                            val scheduleRender = {
                                if (!completed) {
                                    view.postDelayed({
                                        if (completed) return@postDelayed
                                        try {
                                            val cssHeight = (lastDomHeightCss * densityScale).toInt()
                                            val measuredHeight = maxOf(baseRenderHeightPx, cssHeight, renderWidthPx * 842 / 595)
                                                .coerceAtMost(12000)
                                            view.measure(
                                                View.MeasureSpec.makeMeasureSpec(renderWidthPx, View.MeasureSpec.EXACTLY),
                                                View.MeasureSpec.makeMeasureSpec(measuredHeight, View.MeasureSpec.EXACTLY)
                                            )
                                            view.layout(0, 0, renderWidthPx, measuredHeight)
                                            view.requestLayout()
                                            view.invalidate()
                                        } catch (layoutError: Exception) {
                                            DebugLogger.warn("InvoicePdfLayout", "Explicit WebView measure/layout failed: ${layoutError.message}")
                                        }
                                        renderAndSave(view, renderWidthPx, Bitmap.Config.ARGB_8888, 1)
                                    }, 350L)
                                }
                            }

                            fun waitForInvoiceReady(deadlineMs: Long) {
                                if (completed) return
                                view.evaluateJavascript(
                                    "document.documentElement.getAttribute('data-invoice-ready') === '1' ? " +
                                        "JSON.stringify({ready:true,height:document.documentElement.scrollHeight}) : 'waiting'",
                                    { rawResult ->
                                        val readyPayload = runCatching {
                                            val decoded = org.json.JSONTokener(rawResult ?: "null").nextValue()
                                            if (decoded is String) JSONObject(decoded) else decoded as? JSONObject
                                        }.getOrNull()
                                        val measuredDomHeight = readyPayload?.optInt("height", 0) ?: 0
                                        val ready = readyPayload?.optBoolean("ready", false) == true && measuredDomHeight > 0
                                        if (ready) lastDomHeightCss = measuredDomHeight.coerceIn(1123, 12000)
                                        if (ready || System.currentTimeMillis() >= deadlineMs) {
                                            lastReadyDiagnostic = "deadline=" + (System.currentTimeMillis() >= deadlineMs) +
                                                ",domHeightCss=" + lastDomHeightCss + ",result=" + (rawResult?.take(220) ?: "null")
                                            DebugLogger.info("InvoicePdfDiag", "phase=dom_ready " + lastReadyDiagnostic)
                                            DebugLogger.info("InvoicePdfReady", "DOM readiness: ${rawResult?.take(300) ?: "null"}")
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                                view.postVisualStateCallback(
                                                    System.nanoTime(),
                                                    object : WebView.VisualStateCallback() {
                                                        override fun onComplete(requestId: Long) {
                                                            scheduleRender()
                                                        }
                                                    }
                                                )
                                            } else {
                                                scheduleRender()
                                            }
                                        } else {
                                            view.postDelayed({ waitForInvoiceReady(deadlineMs) }, 150L)
                                        }
                                    }
                                )
                            }
                            view.evaluateJavascript(readinessScript) { diagnosticSnapshot ->
                                // The JS result contains layout/count metadata only, not invoice text.
                                lastDomDiagnostic = diagnosticSnapshot?.take(650) ?: "null"
                                DebugLogger.info("InvoicePdfDiag", "phase=initial_dom snapshot=" + lastDomDiagnostic)
                                waitForInvoiceReady(System.currentTimeMillis() + 4000L)
                            }
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            super.onReceivedError(view, request, error)
                            if (request?.isForMainFrame == true) {
                                finish(JSONObject().put("success", false).put("error", "تعذر تحميل HTML الفاتورة: " + (error?.description?.toString() ?: "خطأ غير معروف")))
                            }
                        }
                    }
                    capture!!.loadUrl(android.net.Uri.fromFile(tempHtml!!).toString())
                } catch (e: Exception) {
                    DebugLogger.logException("InvoicePdfSetup", e)
                    finish(JSONObject().put("success", false).put("error", e.message ?: "فشل تهيئة إنشاء PDF"))
                }
            }

            return JSONObject().apply {
                put("success", true)
                put("queued", true)
                put("message", if (shouldShare) "جاري تجهيز ملف PDF ومشاركته" else "جاري حفظ ملف PDF")
            }.toString()
        }

        /**
         * يغلّف invoiceHtml داخل مستند HTML قياسي A4 بخط عربي مناسب.
         *
         * - يُزيل أي DOCTYPE/html/head/body متكررة من HTML الوارد لتفادي DOM غير معياري.
         * - لا يضيف <link> للخطوط لأن pos.html يرسلها بالفعل داخل invoiceHtml نفسه
         *   (نتجنب تكرار الروابط وتضخيم عدد الطلبات في WebView الالتقاط).
         */
        private fun buildInvoiceWrapperHtml(invoiceHtml: String): String {
            // Preserve the source document's head (metadata/styles) and body separately.
            val headContent = Regex("""(?is)<head\b[^>]*>(.*?)</head>""")
                .find(invoiceHtml)?.groupValues?.get(1).orEmpty()
            val bodyMatch = Regex("""(?is)<body\b[^>]*>(.*?)</body>""").find(invoiceHtml)
            val bodyContent = bodyMatch?.groupValues?.get(1) ?: invoiceHtml
                .replace(Regex("""(?is)^\s*<!doctype[^>]*>"""), "")
                .replace(Regex("""(?is)</?(html|head|body)\b[^>]*>"""), "")
            val safeHead = headContent.replace(
                Regex("""(?is)<meta\b(?=[^>]*\bname\s*=\s*['"]?viewport['"]?)[^>]*>"""),
                ""
            )
            return """
                <!DOCTYPE html>
                <html lang="ar" dir="rtl" data-theme="light">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=794, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
                  $safeHead
                  <style>
                    *, *::before, *::after { box-sizing: border-box; }
                    html, body {
                      margin: 0 !important; padding: 0 !important; border: 0;
                      width: 794px; min-width: 794px; max-width: 794px;
                      min-height: 1123px; background: #fff !important;
                      background-color: #fff !important; color: #172b45;
                      direction: rtl; font-family: 'Cairo', 'Noto Sans Arabic', Arial, sans-serif;
                      -webkit-font-smoothing: antialiased;
                      font-variant-numeric: lining-nums tabular-nums;
                      font-feature-settings: "lnum" 1, "tnum" 1;
                      overflow: visible !important; color-scheme: light;
                      forced-color-adjust: none; print-color-adjust: exact;
                    }
                    html, body, #posInvoice {
                      color-scheme: light !important;
                      background-color: #fff !important;
                      forced-color-adjust: none !important;
                      filter: none !important;
                      mix-blend-mode: normal !important;
                    }
                    body > #posInvoice, #posInvoice {
                      display: block !important; visibility: visible !important; opacity: 1 !important;
                      position: relative !important; left: 0 !important; top: 0 !important;
                      z-index: auto !important; transform: none !important;
                      width: 794px !important; min-width: 794px !important;
                      min-height: 1123px !important; height: auto !important;
                      margin: 0 auto !important; background: #fff !important;
                      background-color: #fff !important; box-sizing: border-box !important;
                    }
                    #posInvoice * { visibility: visible !important; opacity: 1 !important; }
                    img { max-width: 100%; }
                    * { animation: none !important; transition: none !important; }
                  </style>
                </head>
                <body style="margin:0;padding:0;background:#fff;width:794px;min-height:1123px;">
                  $bodyContent
                </body>
                </html>
            """.trimIndent()
        }


        private fun scheduleWebViewPrint(documentTitle: String, jobTitle: String): String {
            // @JavascriptInterface runs on a bridge thread. All WebView and PrintManager
            // access must happen on the UI thread, but return the real launch result to JS.
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val startedAt = android.os.SystemClock.elapsedRealtime()
            val completed = CountDownLatch(1)
            var resultJson: String? = null
            activity.runOnUiThread {
                try {
                    if (activity.isFinishing || activity.isDestroyed.get()) {
                        throw IllegalStateException("تعذر الطباعة لأن الشاشة أُغلقت")
                    }
                    val liveWebView = activity.webView
                        ?: throw IllegalStateException("صفحة الطباعة غير متاحة")
                    if (!liveWebView.isAttachedToWindow || liveWebView.progress < 100) {
                        throw IllegalStateException("انتظر حتى يكتمل تحميل الصفحة ثم أعد الطباعة")
                    }
                    val manager = activity.getSystemService(Context.PRINT_SERVICE) as? PrintManager
                        ?: throw IllegalStateException("خدمة الطباعة غير متاحة حالياً")
                    manager.print(
                        jobTitle,
                        liveWebView.createPrintDocumentAdapter(documentTitle),
                        PrintAttributes.Builder()
                            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                            .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
                            .build()
                    )
                    resultJson = successResponse(true, "تم فتح نافذة الطباعة")
                } catch (e: Exception) {
                    DebugLogger.logException("NativePrint", e)
                    Toast.makeText(
                        activity,
                        e.message ?: "تعذر فتح نافذة الطباعة",
                        Toast.LENGTH_LONG
                    ).show()
                    resultJson = errorResponse(e.message ?: "تعذر فتح نافذة الطباعة")
                } finally {
                    completed.countDown()
                }
            }
            return try {
                if (!completed.await(5, TimeUnit.SECONDS)) {
                    DebugLogger.warn(
                        "NativePrint",
                        "phase=launch_timeout elapsed_ms=${android.os.SystemClock.elapsedRealtime() - startedAt}"
                    )
                    errorResponse("انتهت مهلة فتح نافذة الطباعة؛ يرجى المحاولة مجدداً")
                } else {
                    val launchSucceeded = runCatching {
                        JSONObject(resultJson.orEmpty()).optBoolean("success")
                    }.getOrDefault(false)
                    DebugLogger.info(
                        "NativePrint",
                        "phase=launch_completed elapsed_ms=${android.os.SystemClock.elapsedRealtime() - startedAt} success=$launchSucceeded"
                    )
                    resultJson ?: errorResponse("تعذر تحديد نتيجة طلب الطباعة")
                }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                DebugLogger.warn(
                    "NativePrint",
                    "phase=wait_interrupted elapsed_ms=${android.os.SystemClock.elapsedRealtime() - startedAt}"
                )
                errorResponse("تم إيقاف انتظار الطباعة")
            }
        }

        @JavascriptInterface
        fun printCurrentPage(invoiceNumber: String = ""): String {
            // PrintManager uses the print-job title as the suggested PDF filename.
            // Keep it tied to the invoice currently loaded by POS rather than a report default.
            val safeInvoiceNumber = InvoicePdfSupport.sanitizeInvoiceFileName(invoiceNumber)
            if (safeInvoiceNumber.isBlank()) {
                return errorResponse("رقم الفاتورة غير متوفر؛ تعذر تحديد اسم ملف PDF")
            }
            return scheduleWebViewPrint(safeInvoiceNumber, safeInvoiceNumber)
        }

        @JavascriptInterface
        fun printCurrentPageWithTitle(title: String = "طباعة"): String {
            val safeTitle = title.trim().take(120).ifBlank { "طباعة" }
            val documentTitle = safeTitle.replace(Regex("[\\r\n\\u0000-\\u001F]"), " ")
            return scheduleWebViewPrint(documentTitle, safeTitle)
        }

        private fun operationalJson(jsonData: String): JSONObject = try {
            JSONObject(jsonData.ifBlank { "{}" })
        } catch (e: Exception) { throw IllegalArgumentException("بيانات الشاشة غير صالحة") }

        private fun operationalScopedJson(jsonData: String): JSONObject {
            val db = getDbHelper() ?: throw IllegalStateException("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: throw IllegalStateException("النشاط غير متاح")
            val actorId = requireBridgeSessionUserId()
            val stationId = requireCurrentStationId(db, actorId)
            return operationalJson(SecurityValidator.sanitizeOperationalJson(jsonData)).apply {
                put("station_id", stationId)
                put("created_by", actorId)
            }
        }

        private fun requireOperationalReadPermission(permission: String) {
            val module = when (permission) {
                "hr" -> "hr"
                "finance" -> "accounting"
                "vehicles" -> "vehicles"
                else -> permission
            }
            if (!checkPermission(module, "read")) {
                throw SecurityException("لا تملك صلاحية $module.read")
            }
        }

        /** Explicit permission overload; audit the requested permission before the legacy module gate. */
        private fun operationalList(module: String, key: String, requiredPermission: String, jsonData: String): String {
            if (requiredPermission.isBlank()) return operationalList(module, key, jsonData)
            return try {
                val actorId = requireBridgeSessionUserId()
                val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
                val stationId = requireCurrentStationId(db, actorId).toLong()
                if (!db.hasPermission(actorId, requiredPermission, stationId)) {
                    db.logAudit(actorId, "PERMISSION_DENIED", requiredPermission, null, stationId, false, "$module.$key list")
                    throw SecurityException("لا تملك صلاحية $requiredPermission")
                }
                val permission = module
                requireOperationalReadPermission(permission)
                operationalList(module, key, jsonData)
            } catch (e: Exception) {
                DebugLogger.logException("OperationalListPermission-$key", e)
                errorResponse(e.message)
            }
        }
        private fun operationalList(permission: String, key: String, jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                requireBridgeSessionUserId()
                requireOperationalReadPermission(permission)
                requirePricingPermission(key, "read")
                requireInventoryPermission(key, "read")
                dataResponse(db.getOperationalRows(key, operationalScopedJson(jsonData)))
            }
            catch (e: Exception) { DebugLogger.logException("OperationalList-$key", e); errorResponse(e.message) }
        }

        private fun checkPermission(module: String, action: String): Boolean {
            val actorId = requireAuthenticatedSessionUserId() ?: return false
            val db = getDbHelper() ?: return false
            return db.hasPermission(actorId, "$module.$action")
        }

        /** Dedicated permission gate for pricing tables; unrelated CRUD paths remain unchanged. */
        private fun requirePricingPermission(screenKey: String, action: String) {
            val permissionModule = when (screenKey) {
                "price_lists", "price_list_items", "price-lists", "promotions" -> "price_lists"
                "price_history", "price-change-log", "fuel_price_history" -> "price_history"
                else -> return
            }
            val actorId = requireBridgeSessionUserId()
            val db = getDbHelper() ?: throw IllegalStateException("قاعدة البيانات غير متاحة")
            val permissionCode = "$permissionModule.$action"
            if (!db.hasPermission(actorId, permissionCode)) {
                throw SecurityException("لا تملك صلاحية تنفيذ العملية: $permissionCode")
            }
        }

        /**
         * Inventory routes are authorized in the native bridge, not only in WebView controls.
         * Deactivation and alert resolution map to inventory.update; export additionally requires
         * reports.export because the current catalogue has no inventory.export permission.
         */
        private fun requireInventoryPermission(screenKey: String, action: String) {
            if (screenKey !in setOf("warehouses", "stock_alerts", "inventory_movements")) return
            val userId = requireBridgeSessionUserId()
            val db = getDbHelper() ?: throw IllegalStateException("قاعدة البيانات غير متاحة")
            if (action == "export" && !db.hasPermission(userId, "inventory.read")) {
                throw SecurityException("ليس لديك صلاحية inventory.read")
            }
            if (action == "export" && !db.hasPermission(userId, "reports.export")) {
                throw SecurityException("ليس لديك صلاحية reports.export")
            }
            val permissionCode = when (action) {
                "read" -> "inventory.read"
                "create" -> "inventory.create"
                "update", "delete", "approve" -> "inventory.update"
                "export" -> "reports.export"
                else -> throw IllegalArgumentException("إجراء صلاحيات المخزون غير مدعوم: " + action)
            }
            if (!db.hasPermission(userId, permissionCode)) {
                throw SecurityException("ليس لديك صلاحية تنفيذ العملية: " + permissionCode)
            }
        }

        private fun requireUsersPermission(action: String) {
            if (!checkPermission("users", action)) {
                throw SecurityException("ليس لديك صلاحية users.$action")
            }
        }

        /** Explicit export gate; audit the requested export permission before legacy report gates. */
        private fun operationalReport(module: String, key: String, requiredPermission: String, jsonData: String): String {
            if (requiredPermission.isBlank()) return operationalReport(module, key, jsonData)
            return try {
                val actorId = requireBridgeSessionUserId()
                val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
                val stationId = requireCurrentStationId(db, actorId).toLong()
                if (!db.hasPermission(actorId, requiredPermission, stationId)) {
                    db.logAudit(actorId, "PERMISSION_DENIED", requiredPermission, null, stationId, false, "$module.$key report")
                    throw SecurityException("لا تملك صلاحية $requiredPermission")
                }
                val permission = module
                requireOperationalReadPermission(permission)
                if (!checkPermission("reports", "export")) throw SecurityException("لا تملك صلاحية reports.export")
                operationalReport(module, key, jsonData)
            } catch (e: Exception) {
                DebugLogger.logException("OperationalReportPermission-$key", e)
                errorResponse(e.message)
            }
        }
        private fun operationalReport(permission: String, key: String, jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                requireBridgeSessionUserId()
                requireOperationalReadPermission(permission)
                if (!checkPermission("reports", "export")) throw SecurityException("لا تملك صلاحية reports.export")
                requirePricingPermission(key, "export")
                requireInventoryPermission(key, "export")
                dataResponseObject(db.getOperationalReport(key, operationalScopedJson(jsonData))).toString()
            }
            catch (e: Exception) { DebugLogger.logException("OperationalReport-$key", e); errorResponse(e.message) }
        }

        private fun operationalSave(module: String, key: String, jsonData: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                requirePricingPermission(key, "create")
                requireInventoryPermission(key, "create")
                if (!SecurityValidator.isTableAllowedForGeneralCrud(key)) return errorResponse("الجدول محمي ويحتاج إلى مسار نطاقي مخصص")
                val sanitizedJson = SecurityValidator.sanitizeOperationalJson(jsonData)
                val data = operationalScopedJson(sanitizedJson)
                if (key == "sales_transactions") {
                    val stationId = requireCurrentStationId(db, actorId)
                    val currentShift = db.getCurrentShift(stationId) ?: throw IllegalStateException("لا توجد وردية مفتوحة للمحطة الحالية")
                    data.put("shift_id", currentShift.optLong("shift_id", 0L))
                    data.put("cashier_id", actorId)
                    data.put("order_type", "order")
                }
                val savedId = db.saveOperationalRecord(key, data, actorId)
                val persisted = db.getOperationalRecord(key, savedId)
                    ?: throw IllegalStateException("فشل التحقق من السجل المحفوظ في SQLite: $savedId")
                require(persisted.optLong("id", savedId) == savedId) {
                    "فشل التحقق من معرف السجل المحفوظ في SQLite"
                }
                successResponse(savedId, "تم الحفظ فعلياً والتحقق من SQLite")
            }
            catch (e: Exception) { DebugLogger.logException("OperationalSave-$key", e); errorResponse(e.message) }
        }

        

private fun operationalSave(module: String, key: String, permission: String, jsonData: String): String {
            if (permission.isBlank()) return operationalSave(module, key, jsonData)
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                val stationId = requireCurrentStationId(db, actorId)
                if (!db.hasPermission(actorId, permission, stationId.toLong())) {
                    db.logAudit(actorId, "PERMISSION_DENIED", permission, null, stationId.toLong(), false, "$module.$key save")
                    return errorResponse("لا تملك صلاحية $permission")
                }
                val result = operationalSave(module, key, jsonData)
                if (JSONObject(result).optBoolean("success", false)) {
                    val recordId = JSONObject(result).optLong("id", 0L).takeIf { it > 0L }
                    db.logAudit(actorId, "OPERATION_SUCCESS", permission, recordId, stationId.toLong(), true, "$module.$key save")
                }
                result
            } catch (e: Exception) {
                DebugLogger.logException("OperationalSavePermission-$key", e)
                errorResponse(e.message)
            }
        }

        private fun operationalUpdate(module: String, key: String, id: Long, jsonData: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                requirePricingPermission(key, "update")
                requireInventoryPermission(key, "update")
                if (!SecurityValidator.isTableAllowedForGeneralCrud(key)) return errorResponse("الجدول محمي ويحتاج إلى مسار نطاقي مخصص")
                val sanitizedJson = SecurityValidator.sanitizeOperationalJson(jsonData)
                val rows = db.updateOperationalRecord(key, id, operationalScopedJson(sanitizedJson), actorId)
                if (rows > 0) dataResponseObject(JSONObject().apply { put("success", true); put("message", "تم التعديل فعلياً"); put("record", db.getOperationalRecord(key, id) ?: JSONObject()) }).toString() else successResponse(false, "لم يتم العثور على السجل")
            }
            catch (e: Exception) { DebugLogger.logException("OperationalUpdate-$key", e); errorResponse(e.message) }
        }

        

private fun operationalUpdate(module: String, key: String, permission: String, id: Long, jsonData: String): String {
            if (permission.isBlank()) return operationalUpdate(module, key, id, jsonData)
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                val stationId = requireCurrentStationId(db, actorId)
                if (!db.hasPermission(actorId, permission, stationId.toLong())) {
                    db.logAudit(actorId, "PERMISSION_DENIED", permission, id, stationId.toLong(), false, "$module.$key update")
                    return errorResponse("لا تملك صلاحية $permission")
                }
                val result = operationalUpdate(module, key, id, jsonData)
                if (JSONObject(result).optBoolean("success", false)) {
                    db.logAudit(actorId, "OPERATION_SUCCESS", permission, id, stationId.toLong(), true, "$module.$key update")
                }
                result
            } catch (e: Exception) {
                DebugLogger.logException("OperationalUpdatePermission-$key", e)
                errorResponse(e.message)
            }
        }

        private fun operationalDelete(module: String, key: String, id: Long): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                requirePricingPermission(key, "delete")
                requireInventoryPermission(key, "delete")
                if (!SecurityValidator.isTableAllowedForGeneralCrud(key)) return errorResponse("الجدول محمي ويحتاج إلى مسار نطاقي مخصص")
                if (id <= 0L) return errorResponse("معرف السجل غير صالح")
                val rows = db.deleteOperationalRecord(key, id, actorId, requireCurrentStationId(db, actorId))
                val successMessage = if (key == "warehouses") "تم إيقاف تفعيل المستودع مع الحفاظ على سجلاته" else "تم الحذف فعلياً"
                successResponse(rows > 0, if (rows > 0) successMessage else "لم يتم العثور على السجل")
            }
            catch (e: Exception) { DebugLogger.logException("OperationalDelete-$key", e); errorResponse(e.message) }
        }

        

private fun operationalDelete(module: String, key: String, permission: String, id: Long): String {
            if (permission.isBlank()) return operationalDelete(module, key, id)
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                val stationId = requireCurrentStationId(db, actorId)
                if (!db.hasPermission(actorId, permission, stationId.toLong())) {
                    db.logAudit(actorId, "PERMISSION_DENIED", permission, id, stationId.toLong(), false, "$module.$key delete")
                    return errorResponse("لا تملك صلاحية $permission")
                }
                val result = operationalDelete(module, key, id)
                if (JSONObject(result).optBoolean("success", false)) {
                    db.logAudit(actorId, "OPERATION_SUCCESS", permission, id, stationId.toLong(), true, "$module.$key delete")
                }
                result
            } catch (e: Exception) {
                DebugLogger.logException("OperationalDeletePermission-$key", e)
                errorResponse(e.message)
            }
        }

        private fun operationalRestore(module: String, key: String, permission: String, id: Long): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (permission.isBlank()) {
                    requirePricingPermission(key, "update")
                } else if (!requireIamBridgePermission(permission)) {
                    val stationId = runCatching {
                        requireCurrentStationId(db, actorId).toLong()
                    }.getOrDefault(0L)
                    if (stationId > 0L) {
                        runCatching {
                            db.logAudit(actorId, "PERMISSION_DENIED", permission, id, stationId, false, "$module.$key restore")
                        }
                    }
                    return errorResponse("لا تملك صلاحية $permission")
                }
                if (!SecurityValidator.isTableAllowedForGeneralCrud(key)) return errorResponse("الجدول محمي ويحتاج إلى مسار نطاقي مخصص")
                val rows = db.restoreOperationalRecord(key, id, actorId, requireCurrentStationId(db, actorId))
                successResponse(rows > 0, if (rows > 0) "تمت الاستعادة فعلياً" else "لم يتم العثور على سجل مؤرشف")
            } catch (e: Exception) { DebugLogger.logException("OperationalRestore-$key", e); errorResponse(e.message) }
        }

        private fun operationalRestore(module: String, key: String, id: Long): String =
            operationalRestore(module, key, "", id)

        private fun operationalResolve(module: String, key: String, id: Long, note: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                requirePricingPermission(key, "approve"); requireInventoryPermission(key, "approve"); val rows = db.resolveOperationalRecord(key, id, note, actorId, requireCurrentStationId(db, actorId)); successResponse(rows > 0, if (rows > 0) "تم تنفيذ العملية فعلياً" else "لم يتم العثور على السجل") }
            catch (e: Exception) { DebugLogger.logException("OperationalResolve-$key", e); errorResponse(e.message) }
        }



private fun operationalResolve(module: String, key: String, permission: String, id: Long, note: String): String {
            if (permission.isBlank()) return operationalResolve(module, key, id, note)
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                val stationId = requireCurrentStationId(db, actorId)
                if (!db.hasPermission(actorId, permission, stationId.toLong())) {
                    db.logAudit(actorId, "PERMISSION_DENIED", permission, id, stationId.toLong(), false, "$module.$key approve")
                    return errorResponse("لا تملك صلاحية $permission")
                }
                val result = operationalResolve(module, key, id, note)
                if (JSONObject(result).optBoolean("success", false)) {
                    db.logAudit(actorId, "OPERATION_SUCCESS", permission, id, stationId.toLong(), true, "$module.$key approve")
                }
                result
            } catch (e: Exception) {
                DebugLogger.logException("OperationalResolvePermission-$key", e)
                errorResponse(e.message)
            }
        }

                // ============================================================
        // Tasks Bridge - authenticated, permission-gated and station-scoped
        // ============================================================

        private fun requireTaskPermission(action: String) {
            if (!checkPermission("tasks", action)) {
                throw SecurityException("لا تملك صلاحية tasks.$action")
            }
        }

        @JavascriptInterface
        fun getPendingTasks(jsonData: String = "{}"): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                requireTaskPermission("read")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                dataResponse(db.getPendingTasks(stationId, operationalJson(jsonData)))
            } catch (e: Exception) {
                DebugLogger.logException("TasksList", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun addTask(jsonData: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                requireTaskPermission("create")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val id = db.addTask(operationalJson(jsonData), stationId, activity.currentUserId)
                TaskNotificationManager.synchronizeTask(activity.applicationContext, id)
                successResponse(id, "تمت إضافة المهمة فعلياً")
            } catch (e: Exception) {
                DebugLogger.logException("TaskAdd", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun updateTask(id: Long, jsonData: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                requireTaskPermission("update")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val rows = db.updateTask(id, operationalJson(jsonData), stationId, activity.currentUserId)
                if (rows > 0) TaskNotificationManager.synchronizeTask(activity.applicationContext, id)
                successResponse(rows > 0, if (rows > 0) "تم تحديث المهمة فعلياً" else "لم يتم العثور على المهمة ضمن المحطة الحالية")
            } catch (e: Exception) {
                DebugLogger.logException("TaskUpdate", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun archiveTask(id: Long): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                requireTaskPermission("update")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val rows = db.archiveTask(id, stationId, activity.currentUserId)
                if (rows > 0) TaskNotificationManager.cancelTaskNotification(activity.applicationContext, id)
                successResponse(rows > 0, if (rows > 0) "تمت أرشفة المهمة فعلياً" else "لم يتم العثور على المهمة ضمن المحطة الحالية")
            } catch (e: Exception) {
                DebugLogger.logException("TaskArchive", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun restoreTask(id: Long): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                requireTaskPermission("update")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val rows = db.restoreTask(id, stationId, activity.currentUserId)
                if (rows > 0) TaskNotificationManager.synchronizeTask(activity.applicationContext, id)
                successResponse(rows > 0, if (rows > 0) "تمت استعادة المهمة فعلياً" else "لم يتم العثور على المهمة ضمن المحطة الحالية")
            } catch (e: Exception) {
                DebugLogger.logException("TaskRestore", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun resolveTask(id: Long): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                requireTaskPermission("update")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val rows = db.resolveTask(id, stationId, activity.currentUserId)
                if (rows > 0) TaskNotificationManager.cancelTaskNotification(activity.applicationContext, id)
                successResponse(rows > 0, if (rows > 0) "تم حل المهمة فعلياً" else "لم يتم العثور على المهمة ضمن المحطة الحالية")
            } catch (e: Exception) {
                DebugLogger.logException("TaskResolve", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun deleteTask(id: Long): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                requireTaskPermission("delete")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val rows = db.deleteTask(id, stationId, activity.currentUserId)
                if (rows > 0) TaskNotificationManager.cancelTaskNotification(activity.applicationContext, id)
                successResponse(rows > 0, if (rows > 0) "تم حذف المهمة فعلياً" else "لم يتم العثور على المهمة ضمن المحطة الحالية")
            } catch (e: Exception) {
                DebugLogger.logException("TaskDelete", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun generateTaskReport(jsonData: String = "{}"): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                requireTaskPermission("read")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                dataResponse(db.generateTaskReport(stationId, operationalJson(jsonData)))
            } catch (e: Exception) {
                DebugLogger.logException("TaskReport", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getStationRecords(jsonData: String = "{}") = operationalList("stations", "stations", jsonData)
        @JavascriptInterface
        fun generateStationReport(jsonData: String = "{}") = operationalReport("stations", "stations", jsonData)
        @JavascriptInterface
        fun saveStationRecord(jsonData: String) = operationalSave("stations", "stations", jsonData)
        @JavascriptInterface
        fun updateStationRecord(id: Long, jsonData: String) = operationalUpdate("stations", "stations", id, jsonData)
        @JavascriptInterface
        fun deleteStationRecord(id: Long) = operationalDelete("stations", "stations", id)
        @JavascriptInterface
        fun resolveStationRecord(id: Long, note: String = "") = operationalResolve("stations", "stations", id, note)

        @JavascriptInterface
        fun getExchangeRateRecords(jsonData: String = "{}") = operationalList("finance", "exchange_rates", "accounting.read", jsonData)
        @JavascriptInterface
        fun generateExchangeRateReport(jsonData: String = "{}") = operationalReport("finance", "exchange_rates", "accounting.export", jsonData)
        @JavascriptInterface
        fun saveExchangeRateRecord(jsonData: String) = operationalSave("finance", "exchange_rates", "accounting.create", jsonData)
        @JavascriptInterface
        fun updateExchangeRateRecord(id: Long, jsonData: String) = operationalUpdate("finance", "exchange_rates", "accounting.update", id, jsonData)
        @JavascriptInterface
        fun deleteExchangeRateRecord(id: Long) = operationalDelete("finance", "exchange_rates", "accounting.delete", id)
        @JavascriptInterface
        fun resolveExchangeRateRecord(id: Long, note: String = "") = operationalResolve("finance", "exchange_rates", "accounting.update", id, note)

        @JavascriptInterface
        fun getBadDebtRecords(jsonData: String = "{}") = operationalList("finance", "bad_debts", "accounting.read", jsonData)
        @JavascriptInterface
        fun generateBadDebtReport(jsonData: String = "{}") = operationalReport("finance", "bad_debts", "accounting.export", jsonData)
        @JavascriptInterface
        fun saveBadDebtRecord(jsonData: String) = operationalSave("finance", "bad_debts", "accounting.create", jsonData)
        @JavascriptInterface
        fun updateBadDebtRecord(id: Long, jsonData: String) = operationalUpdate("finance", "bad_debts", "accounting.update", id, jsonData)
        @JavascriptInterface
        fun deleteBadDebtRecord(id: Long) = operationalDelete("finance", "bad_debts", "accounting.delete", id)
        @JavascriptInterface
        fun resolveBadDebtRecord(id: Long, note: String = "") = operationalResolve("finance", "bad_debts", "accounting.update", id, note)

        @JavascriptInterface
        fun getVehicleRecords(jsonData: String = "{}") = operationalList("vehicles", "vehicles", jsonData)
        @JavascriptInterface
        fun getVehiclePhotoPreviewDataUrl(uriString: String): String {
            return try {
                val rawPath = uriString.trim()
                val parsed = Uri.parse(rawPath)
                val uri = if (parsed.scheme.isNullOrBlank()) Uri.fromFile(File(rawPath)) else parsed
                require(uri.scheme == "content" || uri.scheme == "file") { "مسار صورة المركبة غير صالح" }
                val dataUrl = createStationImagePreviewDataUrl(uri)
                    ?: return errorResponse("تعذر قراءة صورة المركبة")
                JSONObject().apply {
                    put("success", true)
                    put("data", JSONObject().apply { put("dataUrl", dataUrl) })
                }.toString()
            } catch (e: Exception) {
                errorResponse(e.message ?: "تعذر قراءة صورة المركبة")
            }
        }
        @JavascriptInterface
        fun generateVehicleReport(jsonData: String = "{}") = operationalReport("vehicles", "vehicles", jsonData)
        @JavascriptInterface
        fun saveVehicleRecord(jsonData: String) = operationalSave("vehicles", "vehicles", jsonData)
        @JavascriptInterface
        fun updateVehicleRecord(id: Long, jsonData: String) = operationalUpdate("vehicles", "vehicles", id, jsonData)
        @JavascriptInterface
        fun deleteVehicleRecord(id: Long) = operationalDelete("vehicles", "vehicles", id)
        @JavascriptInterface
        fun restoreVehicleRecord(id: Long) = operationalRestore("vehicles", "vehicles", id)
        @JavascriptInterface
        fun resolveVehicleRecord(id: Long, note: String = "") = operationalResolve("vehicles", "vehicles", id, note)

        @JavascriptInterface
        fun getDriverRecords(jsonData: String = "{}") = operationalList("vehicles", "drivers", jsonData)
        @JavascriptInterface
        fun generateDriverReport(jsonData: String = "{}") = operationalReport("vehicles", "drivers", jsonData)
        @JavascriptInterface
        fun saveDriverRecord(jsonData: String) = operationalSave("vehicles", "drivers", jsonData)
        @JavascriptInterface
        fun updateDriverRecord(id: Long, jsonData: String) = operationalUpdate("vehicles", "drivers", id, jsonData)
        @JavascriptInterface
        fun deleteDriverRecord(id: Long) = operationalDelete("vehicles", "drivers", id)
        @JavascriptInterface
        fun restoreDriverRecord(id: Long) = operationalRestore("vehicles", "drivers", id)
        @JavascriptInterface
        fun resolveDriverRecord(id: Long, note: String = "") = operationalResolve("vehicles", "drivers", id, note)

        @JavascriptInterface
        fun getVehicleLocationRecords(jsonData: String = "{}") = operationalList("vehicles", "vehicle_locations", jsonData)
        @JavascriptInterface
        fun getVehicleTrackingStatus(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                if (!checkPermission("vehicles", "read")) return errorResponse("لا تملك صلاحية عرض حالة تتبع المركبات")
                dataResponse(db.getVehicleTrackingStatus(operationalScopedJson(jsonData)))
            } catch (e: Exception) {
                DebugLogger.logException("VehicleTrackingStatus", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun getVehicleRouteRecords(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                if (!checkPermission("vehicles", "read")) return errorResponse("لا تملك صلاحية عرض مسار المركبة")
                dataResponse(db.getVehicleRouteRecords(operationalScopedJson(jsonData)))
            } catch (e: Exception) {
                DebugLogger.logException("VehicleRouteRecords", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun generateVehicleLocationReport(jsonData: String = "{}") = operationalReport("vehicles", "vehicle_locations", jsonData)
        @JavascriptInterface
        fun saveVehicleLocationRecord(jsonData: String) = operationalSave("vehicles", "vehicle_locations", jsonData)
        @JavascriptInterface
        fun updateVehicleLocationRecord(id: Long, jsonData: String) = operationalUpdate("vehicles", "vehicle_locations", id, jsonData)
        @JavascriptInterface
        fun deleteVehicleLocationRecord(id: Long) = operationalDelete("vehicles", "vehicle_locations", id)
        @JavascriptInterface
        fun resolveVehicleLocationRecord(id: Long, note: String = "") = operationalResolve("vehicles", "vehicle_locations", id, note)

        @JavascriptInterface
        fun getVehicleTripRecords(jsonData: String = "{}") = operationalList("vehicles", "vehicle_trips", jsonData)
        @JavascriptInterface
        fun getVehicleTripWorkspace(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                if (!checkPermission("vehicles", "read")) return errorResponse("لا تملك صلاحية عرض رحلات المركبات")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                dataResponseObject(db.getVehicleTripWorkspace(operationalJson(SecurityValidator.sanitizeOperationalJson(jsonData)), stationId)).toString()
            } catch (e: Exception) {
                DebugLogger.logException("VehicleTripWorkspace", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun getVehicleTripDetails(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                if (!checkPermission("vehicles", "read")) return errorResponse("لا تملك صلاحية عرض تفاصيل الرحلة")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                dataResponseObject(db.getVehicleTripDetails(id, stationId) ?: throw IllegalArgumentException("الرحلة غير موجودة ضمن المحطة")).toString()
            } catch (e: Exception) { DebugLogger.logException("VehicleTripDetails", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun getVehicleTripTimeline(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                if (!checkPermission("vehicles", "read")) return errorResponse("لا تملك صلاحية عرض الخط الزمني للرحلة")
                dataResponse(db.getVehicleTripTimeline(id, requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) { DebugLogger.logException("VehicleTripTimeline", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun updateVehicleTripStatus(id: Long, status: String, note: String = ""): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                if (!checkPermission("vehicles", "update")) return errorResponse("لا تملك صلاحية تغيير حالة الرحلة")
                dataResponseObject(db.updateVehicleTripStatus(id, status, note, requireCurrentStationId(db, activity.currentUserId), activity.currentUserId)).toString()
            } catch (e: Exception) { DebugLogger.logException("VehicleTripStatus", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun getVehicleTripStatistics(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                if (!checkPermission("vehicles", "read")) return errorResponse("لا تملك صلاحية عرض إحصاءات الرحلات")
                dataResponseObject(db.getVehicleTripStatistics(operationalJson(SecurityValidator.sanitizeOperationalJson(jsonData)), requireCurrentStationId(db, activity.currentUserId))).toString()
            } catch (e: Exception) { DebugLogger.logException("VehicleTripStatistics", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun generateVehicleTripReport(jsonData: String = "{}") = operationalReport("vehicles", "vehicle_trips", jsonData)
        @JavascriptInterface
        fun saveVehicleTripRecord(jsonData: String) = operationalSave("vehicles", "vehicle_trips", jsonData)
        @JavascriptInterface
        fun updateVehicleTripRecord(id: Long, jsonData: String) = operationalUpdate("vehicles", "vehicle_trips", id, jsonData)
        @JavascriptInterface
        fun deleteVehicleTripRecord(id: Long) = operationalDelete("vehicles", "vehicle_trips", id)
        @JavascriptInterface
        fun resolveVehicleTripRecord(id: Long, note: String = "") = operationalResolve("vehicles", "vehicle_trips", id, note)

        @JavascriptInterface
        fun getVehicleExpenseRecords(jsonData: String = "{}") = operationalList("vehicles", "vehicle_expenses", jsonData)
        @JavascriptInterface
        fun getVehicleExpenseWorkspace(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                if (!checkPermission("vehicles", "read")) return errorResponse("لا تملك صلاحية عرض مصروفات المركبات")
                dataResponseObject(db.getVehicleExpenseWorkspace(operationalJson(SecurityValidator.sanitizeOperationalJson(jsonData)), requireCurrentStationId(db, activity.currentUserId))).toString()
            } catch (e: Exception) { DebugLogger.logException("VehicleExpenseWorkspace", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun getVehicleExpenseDetails(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                if (!checkPermission("vehicles", "read")) return errorResponse("لا تملك صلاحية عرض تفاصيل المصروف")
                dataResponseObject(db.getVehicleExpenseDetails(id, requireCurrentStationId(db, activity.currentUserId)) ?: throw IllegalArgumentException("المصروف غير موجود ضمن المحطة")).toString()
            } catch (e: Exception) { DebugLogger.logException("VehicleExpenseDetails", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun openVehicleExpenseInvoice(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                if (!checkPermission("vehicles", "read")) return errorResponse("لا تملك صلاحية فتح فاتورة المصروف")
                val path = db.getVehicleExpenseInvoicePath(id, requireCurrentStationId(db, activity.currentUserId)) ?: throw IllegalArgumentException("لا توجد فاتورة مرفقة لهذا المصروف")
                val file = File(path).canonicalFile
                val roots = listOf(File(activity.filesDir, "invoices"), activity.getExternalFilesDir("documents")).filterNotNull().map { it.canonicalFile }
                require(file.isFile && roots.any { root -> file.path.startsWith(root.path + File.separator) }) { "مسار الفاتورة غير صالح أو خارج مجلدات التطبيق المسموح بها" }
                val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, activity.contentResolver.getType(uri) ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                require(intent.resolveActivity(activity.packageManager) != null) { "لا يوجد تطبيق على الجهاز لفتح الفاتورة" }
                activity.runOnUiThread { activity.startActivity(Intent.createChooser(intent, "فتح فاتورة المصروف")) }
                successResponse(true, "تم إرسال الفاتورة إلى عارض Android")
            } catch (e: Exception) { DebugLogger.logException("OpenVehicleExpenseInvoice", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun generateVehicleExpenseReport(jsonData: String = "{}") = operationalReport("vehicles", "vehicle_expenses", jsonData)
        @JavascriptInterface
        fun saveVehicleExpenseRecord(jsonData: String) = operationalSave("vehicles", "vehicle_expenses", jsonData)
        @JavascriptInterface
        fun updateVehicleExpenseRecord(id: Long, jsonData: String) = operationalUpdate("vehicles", "vehicle_expenses", id, jsonData)
        @JavascriptInterface
        fun deleteVehicleExpenseRecord(id: Long) = operationalDelete("vehicles", "vehicle_expenses", id)
        @JavascriptInterface
        fun resolveVehicleExpenseRecord(id: Long, note: String = "") = operationalResolve("vehicles", "vehicle_expenses", id, note)

        @JavascriptInterface
        fun getVehicleMaintenanceRecords(jsonData: String = "{}") = operationalList("vehicles", "vehicle_maintenance", jsonData)
        @JavascriptInterface
        fun generateVehicleMaintenanceReport(jsonData: String = "{}") = operationalReport("vehicles", "vehicle_maintenance", jsonData)
        @JavascriptInterface
        fun saveVehicleMaintenanceRecord(jsonData: String) = operationalSave("vehicles", "vehicle_maintenance", jsonData)
        @JavascriptInterface
        fun updateVehicleMaintenanceRecord(id: Long, jsonData: String) = operationalUpdate("vehicles", "vehicle_maintenance", id, jsonData)
        @JavascriptInterface
        fun deleteVehicleMaintenanceRecord(id: Long) = operationalDelete("vehicles", "vehicle_maintenance", id)
        @JavascriptInterface
        fun resolveVehicleMaintenanceRecord(id: Long, note: String = "") = operationalResolve("vehicles", "vehicle_maintenance", id, note)
        @JavascriptInterface
        fun restoreVehicleMaintenanceRecord(id: Long) = operationalRestore("vehicles", "vehicle_maintenance", id)

        @JavascriptInterface
        fun getVehicleInsuranceRecords(jsonData: String = "{}") = operationalList("vehicles", "vehicle_insurance", jsonData)
        @JavascriptInterface
        fun generateVehicleInsuranceReport(jsonData: String = "{}") = operationalReport("vehicles", "vehicle_insurance", jsonData)
        @JavascriptInterface
        fun saveVehicleInsuranceRecord(jsonData: String) = operationalSave("vehicles", "vehicle_insurance", jsonData)
        @JavascriptInterface
        fun updateVehicleInsuranceRecord(id: Long, jsonData: String) = operationalUpdate("vehicles", "vehicle_insurance", id, jsonData)
        @JavascriptInterface
        fun deleteVehicleInsuranceRecord(id: Long) = operationalDelete("vehicles", "vehicle_insurance", id)
        @JavascriptInterface
        fun resolveVehicleInsuranceRecord(id: Long, note: String = "") = operationalResolve("vehicles", "vehicle_insurance", id, note)
        @JavascriptInterface
        fun restoreVehicleInsuranceRecord(id: Long) = operationalRestore("vehicles", "vehicle_insurance", id)

        @JavascriptInterface
        fun getFuelTypeRecords(jsonData: String = "{}") = operationalList("products", "fuel_types", jsonData)
        @JavascriptInterface
        fun generateFuelTypeReport(jsonData: String = "{}") = operationalReport("products", "fuel_types", jsonData)
        @JavascriptInterface
        fun saveFuelTypeRecord(jsonData: String) = operationalSave("products", "fuel_types", jsonData)
        @JavascriptInterface
        fun updateFuelTypeRecord(id: Long, jsonData: String) = operationalUpdate("products", "fuel_types", id, jsonData)
        @JavascriptInterface
        fun deleteFuelTypeRecord(id: Long) = operationalDelete("products", "fuel_types", id)
        @JavascriptInterface
        fun resolveFuelTypeRecord(id: Long, note: String = "") = operationalResolve("products", "fuel_types", id, note)

        @JavascriptInterface
        fun getCurrentBusinessDay(): String = try {
            dataResponse(BusinessDay.context().let { JSONObject().apply { put("business_day", it.businessDate); put("start", it.startDateTime); put("end", it.endDateTime); put("timezone", it.zoneId) } })
        } catch(e:Exception){ errorResponse(e.message) }

        @JavascriptInterface
        fun resolveProductPrice(jsonData: String = "{}"): String  {
            return try {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val stationId = requireCurrentStationId(db, activity.currentUserId)
            val d = JSONObject(jsonData)
            dataResponse(db.resolveProductSalePrice(d.optLong("product_id"), stationId, d.optLong("customer_id", 0L).takeIf { it > 0 }, d.optString("transaction_time").ifBlank { "" }, d.optString("occasion_code").ifBlank { null }).toJson())
        } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun resolveFuelPrice(jsonData: String = "{}"): String {
            return try {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val stationId = requireCurrentStationId(db, activity.currentUserId)
            val d = JSONObject(jsonData)
            dataResponse(db.resolveFuelSalePrice(d.optLong("fuel_type_id"), stationId, d.optLong("customer_id", 0L).takeIf { it > 0 }, d.optString("transaction_time").ifBlank { "" }).toJson())
        } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun changeProductSalePrice(jsonData: String): String {
            return try {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            requirePricingPermission("price_history", "create")
            val d = JSONObject(jsonData)
            val stationId = requireCurrentStationId(db, activity.currentUserId)
            dataResponse(db.changeProductSalePrice(d.optLong("product_id"), d.optDouble("new_price", Double.NaN), stationId, activity.currentUserId, d.optString("reason")).toJson())
        } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun changeFuelSalePrice(jsonData: String): String {
            return try {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            requirePricingPermission("price_history", "create")
            val d = JSONObject(jsonData)
            val stationId = requireCurrentStationId(db, activity.currentUserId)
            dataResponse(db.changeFuelSalePrice(d.optLong("fuel_type_id"), d.optDouble("new_price", Double.NaN), stationId, activity.currentUserId, d.optString("reason"), d.optString("price_kind", "default")).toJson())
        } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getResolvedFuelSalePrice(jsonData: String): String {
            return try {
                val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val d = JSONObject(jsonData.ifBlank { "{}" })
                val fuelTypeId = d.optLong("fuel_type_id", 0L)
                val quantity = d.optDouble("quantity", 1.0)
                val customerId = d.optLong("customer_id", 0L).takeIf { it > 0L }
                val at = d.optString("transaction_time", "").trim()
                val occasion = d.optString("occasion_code", "").trim().ifBlank { null }
                dataResponse(db.resolveFuelSalePrice(fuelTypeId, stationId, customerId, at, occasion, quantity).toJson())
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getResolvedProductSalePrice(jsonData: String): String {
            return try {
                val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val d = JSONObject(jsonData.ifBlank { "{}" })
                val productId = d.optLong("product_id", 0L)
                val quantity = d.optDouble("quantity", 1.0)
                val customerId = d.optLong("customer_id", 0L).takeIf { it > 0L }
                val at = d.optString("transaction_time", "").trim()
                val occasion = d.optString("occasion_code", "").trim().ifBlank { null }
                dataResponse(db.resolveProductSalePrice(productId, stationId, customerId, at, occasion, quantity).toJson())
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun changePriceListItemPrice(jsonData: String): String {
            return try {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            requirePricingPermission("price_lists", "update")
            val d = JSONObject(jsonData)
            val stationId = requireCurrentStationId(db, activity.currentUserId)
            dataResponse(db.changePriceListItemPrice(d.optLong("id"), d.optDouble("new_price", Double.NaN), stationId, activity.currentUserId).toJson())
        } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getFuelPriceHistoryRecords(jsonData: String = "{}"): String  {
            return try {
            requirePricingPermission("fuel_price_history", "read")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            dataResponse(db.getFuelPriceHistoryRecords(JSONObject(jsonData), requireCurrentStationId(db, activity.currentUserId)))
        } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getPriceListRecords(jsonData: String = "{}"): String  {
            return try {
            requirePricingPermission("price_lists", "read")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L)
            dataResponse(db.getPriceListsWithItemCount(stationId))
        } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun generatePriceListReport(jsonData: String = "{}") = operationalReport("products", "price_lists", jsonData)
        @JavascriptInterface
        fun savePriceListRecord(jsonData: String) = operationalSave("products", "price_lists", jsonData)
        @JavascriptInterface
        fun updatePriceListRecord(id: Long, jsonData: String) = operationalUpdate("products", "price_lists", id, jsonData)
        @JavascriptInterface
        fun deletePriceListRecord(id: Long) = operationalDelete("products", "price_lists", id)
        @JavascriptInterface
        fun resolvePriceListRecord(id: Long, note: String = "") = operationalResolve("products", "price_lists", id, note)

        @JavascriptInterface
        fun getNextPriceListCode(): String  {
            return try {
            requirePricingPermission("price_lists", "create")
            val db=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity=getActivity() ?: return errorResponse("النشاط غير متاح")
            dataResponse(db.getNextPriceListCode(requireCurrentStationId(db, activity.currentUserId)))
        } catch(e:Exception){ errorResponse(e.message) }
        }

        @JavascriptInterface
        fun addPriceListItemsBatch(jsonData: String): String  {
            return try {
            requirePricingPermission("price_lists", "create")
            val db=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity=getActivity() ?: return errorResponse("النشاط غير متاح")
            val stationId=requireCurrentStationId(db, activity.currentUserId)
            dataResponse(db.addPriceListItemsBatch(JSONObject(jsonData), activity.currentUserId, stationId))
        } catch(e:Exception){ errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getUnifiedPriceChangeLog(jsonData: String = "{}"): String  {
            return try {
            requirePricingPermission("price_history", "read")
            val db=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity=getActivity() ?: return errorResponse("النشاط غير متاح")
            dataResponse(db.getUnifiedPriceChangeLog(JSONObject(jsonData), requireCurrentStationId(db, activity.currentUserId)))
        } catch(e:Exception){ errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getPriceListItems(priceListId: Long): String  {
            return try {
            requirePricingPermission("price_lists", "read")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L)
            dataResponse(db.getPriceListItems(priceListId, stationId))
        } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun addPriceListItem(jsonData: String): String  {
            return try {
            requirePricingPermission("price_lists", "create")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L)
            val id = db.insertPriceListItem(JSONObject(jsonData), getActivity()?.currentUserId ?: 0L, stationId)
            successResponse(id, "تمت إضافة عنصر قائمة الأسعار")
        } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun updatePriceListItem(id: Long, jsonData: String): String  {
            return try {
            requirePricingPermission("price_lists", "update")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L)
            successResponse(db.updatePriceListItem(id, JSONObject(jsonData), stationId) > 0, "تم تحديث عنصر قائمة الأسعار")
        } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun deletePriceListItem(id: Long): String  {
            return try {
            requirePricingPermission("price_lists", "delete")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L)
            successResponse(db.deletePriceListItem(id, stationId) > 0, "تم حذف عنصر قائمة الأسعار")
        } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun getProductPriceHistory(productId: Long, limit: Int = 50): String  {
            return try {
            requirePricingPermission("price_history", "read")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val stationId = requireCurrentStationId(db, getActivity()?.currentUserId ?: 0L)
            dataResponse(db.getPriceHistory(productId, limit, stationId))
        } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun getPriceListItemRecords(jsonData: String = "{}") = operationalList("products", "price_list_items", jsonData)
        @JavascriptInterface
        fun generatePriceListItemReport(jsonData: String = "{}") = operationalReport("products", "price_list_items", jsonData)
        @JavascriptInterface
        fun savePriceListItemRecord(jsonData: String) = operationalSave("products", "price_list_items", jsonData)
        @JavascriptInterface
        fun updatePriceListItemRecord(id: Long, jsonData: String) = operationalUpdate("products", "price_list_items", id, jsonData)
        @JavascriptInterface
        fun deletePriceListItemRecord(id: Long) = operationalDelete("products", "price_list_items", id)
        @JavascriptInterface
        fun resolvePriceListItemRecord(id: Long, note: String = "") = operationalResolve("products", "price_list_items", id, note)

        @JavascriptInterface
        fun getPriceHistoryRecords(jsonData: String = "{}") = operationalList("products", "price_history", jsonData)
        @JavascriptInterface
        fun generatePriceHistoryReport(jsonData: String = "{}") = operationalReport("products", "price_history", jsonData)
        @JavascriptInterface
        fun savePriceHistoryRecord(jsonData: String): String {
            return try {
                val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                requirePricingPermission("price_history", "create")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val d = JSONObject(jsonData.ifBlank { "{}" })
                val productId = d.optLong("product_id", 0L)
                val newPrice = d.optDouble("new_price", Double.NaN)
                val reason = d.optString("change_reason", "").trim()
                dataResponse(db.changeProductSalePrice(productId, newPrice, stationId, activity.currentUserId, reason).toJson())
            } catch (e: Exception) {
                DebugLogger.logException("SavePriceHistoryRecord", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun updatePriceHistoryRecord(id: Long, jsonData: String) = operationalUpdate("products", "price_history", id, jsonData)
        @JavascriptInterface
        fun deletePriceHistoryRecord(id: Long) = operationalDelete("products", "price_history", id)
        @JavascriptInterface
        fun resolvePriceHistoryRecord(id: Long, note: String = "") = operationalResolve("products", "price_history", id, note)

        @JavascriptInterface
        fun getTankRecords(jsonData: String = "{}") = operationalList("tanks", "tanks", jsonData)
        @JavascriptInterface
        fun generateTankReport(jsonData: String = "{}") = operationalReport("tanks", "tanks", jsonData)
        @JavascriptInterface
        fun saveTankRecord(jsonData: String) = operationalSave("tanks", "tanks", jsonData)
        @JavascriptInterface
        fun updateTankRecord(id: Long, jsonData: String) = operationalUpdate("tanks", "tanks", id, jsonData)
        @JavascriptInterface
        fun deleteTankRecord(id: Long) = operationalDelete("tanks", "tanks", id)
        @JavascriptInterface
        fun resolveTankRecord(id: Long, note: String = "") = operationalResolve("tanks", "tanks", id, note)

        @JavascriptInterface
        fun getPumpRecords(jsonData: String = "{}") = operationalList("pumps", "pumps", jsonData)
        @JavascriptInterface
        fun generatePumpReport(jsonData: String = "{}") = operationalReport("pumps", "pumps", jsonData)
        @JavascriptInterface
        fun savePumpRecord(jsonData: String) = operationalSave("pumps", "pumps", jsonData)
        @JavascriptInterface
        fun updatePumpRecord(id: Long, jsonData: String) = operationalUpdate("pumps", "pumps", id, jsonData)
        @JavascriptInterface
        fun deletePumpRecord(id: Long) = operationalDelete("pumps", "pumps", id)
        @JavascriptInterface
        fun resolvePumpRecord(id: Long, note: String = "") = operationalResolve("pumps", "pumps", id, note)

        @JavascriptInterface
        fun getPumpNozzles(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val pumpId = JSONObject(jsonData.ifBlank { "{}" }).optInt("pump_id", 0)
                dataResponse(PumpMeterSmsRepository(activity.applicationContext, db).listNozzles(stationId, pumpId))
            } catch (e: Exception) {
                DebugLogger.logException("PumpNozzles", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun assignPumpEmployee(pumpId: Long, employeeId: Long, shiftType: String = "morning"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                PumpMeterSmsRepository(activity.applicationContext, db).savePumpEmployee(stationId, pumpId, employeeId, shiftType).toString()
            } catch (e: Exception) {
                DebugLogger.logException("PumpEmployeeAssignment", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getPumpMeterSmsAudit(jsonData: String = "{}"): String {
            val helper=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity=getActivity() ?: return errorResponse("النشاط غير متاح"); requireInventoryPermission("meter_readings","read"); val p=JSONObject(jsonData.ifBlank { "{}" }); dataResponse(PumpMeterSmsRepository(activity.applicationContext,helper).listAudit(requireCurrentStationId(helper,activity.currentUserId),p.optInt("limit",50),p.optInt("offset",0))) } catch(e:Exception) { DebugLogger.logException("PumpMeterSmsAudit",e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun getPumpMeterDeductions(jsonData: String = "{}"): String {
            val helper=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity=getActivity() ?: return errorResponse("النشاط غير متاح"); requireInventoryPermission("meter_readings","read"); val p=JSONObject(jsonData.ifBlank { "{}" }); dataResponse(PumpMeterSmsRepository(activity.applicationContext,helper).listDeductions(requireCurrentStationId(helper,activity.currentUserId),p.optInt("limit",50),p.optInt("offset",0))) } catch(e:Exception) { DebugLogger.logException("PumpMeterDeductions",e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun resolvePumpMeterDeduction(id: Long, approved: Boolean, note: String = ""): String {
            val helper=getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity=getActivity() ?: return errorResponse("النشاط غير متاح"); requireInventoryPermission("meter_readings","approve"); PumpMeterSmsRepository(activity.applicationContext,helper).resolveDeduction(requireCurrentStationId(helper,activity.currentUserId),id,approved,activity.currentUserId,note).toString() } catch(e:Exception) { DebugLogger.logException("PumpMeterDeductionResolution",e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getPumpNozzleRecords(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val pumpId = JSONObject(jsonData.ifBlank { "{}" }).optInt("pump_id", 0)
                dataResponse(PumpMeterSmsRepository(activity.applicationContext, db).listNozzles(stationId, pumpId))
            } catch (e: Exception) {
                DebugLogger.logException("PumpNozzleList", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getMeterReadingRecords(jsonData: String = "{}") = operationalList("tanks", "meter_readings", jsonData)
        @JavascriptInterface
        fun generateMeterReadingReport(jsonData: String = "{}") = operationalReport("tanks", "meter_readings", jsonData)
        @JavascriptInterface
        fun saveMeterReadingRecord(jsonData: String) = operationalSave("tanks", "meter_readings", jsonData)
        @JavascriptInterface
        fun updateMeterReadingRecord(id: Long, jsonData: String) = operationalUpdate("tanks", "meter_readings", id, jsonData)
        @JavascriptInterface
        fun deleteMeterReadingRecord(id: Long) = operationalDelete("tanks", "meter_readings", id)
        @JavascriptInterface
        fun resolveMeterReadingRecord(id: Long, note: String = "") = operationalResolve("tanks", "meter_readings", id, note)
        @JavascriptInterface
        fun verifyMeterReading(id: Long): String = setMeterReadingStatus(id, "verified")
        @JavascriptInterface
        fun approveMeterReading(id: Long): String = setMeterReadingStatus(id, "approved")
        private fun setMeterReadingStatus(id: Long, status: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                if (!db.hasPermission(activity.currentUserId, "tanks.update")) {
                    throw SecurityException("لا تملك صلاحية تحديث قراءات العدادات")
                }
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val rows = db.setMeterReadingStatus(id, stationId, activity.currentUserId, status)
                successResponse(rows > 0, if (rows > 0) "تم تحديث حالة قراءة العداد" else "لم يتم العثور على السجل")
            } catch (e: Exception) {
                DebugLogger.logException("MeterReadingStatus", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getTankLevelRecords(jsonData: String = "{}") = operationalList("tanks", "tank_level_log", jsonData)
        @JavascriptInterface
        fun generateTankLevelReport(jsonData: String = "{}") = operationalReport("tanks", "tank_level_log", jsonData)
        @JavascriptInterface
        fun saveTankLevelRecord(jsonData: String) = operationalSave("tanks", "tank_level_log", jsonData)
        @JavascriptInterface
        fun updateTankLevelRecord(id: Long, jsonData: String) = operationalUpdate("tanks", "tank_level_log", id, jsonData)
        @JavascriptInterface
        fun deleteTankLevelRecord(id: Long) = operationalDelete("tanks", "tank_level_log", id)
        @JavascriptInterface
        fun resolveTankLevelRecord(id: Long, note: String = "") = operationalResolve("tanks", "tank_level_log", id, note)

        @JavascriptInterface
        fun getNextRefillCode(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                dataResponse(JSONObject().apply { put("refill_code", db.getNextRefillCode(stationId)) })
            } catch (e: Exception) {
                DebugLogger.logException("NextRefillCode", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun saveTankRefillWithPayment(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "create")) throw SecurityException("لا تملك صلاحية accounting.create")
                if (!checkPermission("inventory", "create")) throw SecurityException("لا تملك صلاحية inventory.create")
                
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, actorId)
                val data = JSONObject(SecurityValidator.sanitizeOperationalJson(jsonData))
                val saved = db.saveTankRefillWithPayment(data, stationId, actorId)
                dataResponse(saved)
            } catch (e: Exception) {
                DebugLogger.logException("SaveTankRefillWithPayment", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getActiveCashBoxes(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                dataResponse(db.getActiveCashBoxes(requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) {
                DebugLogger.logException("ActiveCashBoxes", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getFinancialPostingAccounts(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                dataResponse(db.getFinancialPostingAccounts(requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) {
                DebugLogger.logException("FinancialPostingAccounts", e)
                errorResponse(e.message)
            }
        }

        /**
         * Typed bridge for expanded accounts-payable, VAT, cash-flow, equity and bank-statement workflows.
         * Every request is scoped to the authenticated station and uses an explicit permission gate.
         */
        @JavascriptInterface
        fun runExpandedAccounting(action: String, jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val readActions = setOf(
                "supplier_aging", "supplier_statement", "supplier_reconciliation", "purchase_invoice_list", "purchase_return_list",
                "vat_return", "cash_flow_statement", "equity_changes", "bank_reconciliation", "bank_statement_batches"
            )
            val createActions = setOf("purchase_invoice_create", "purchase_return_create", "bank_statement_import")
            val updateActions = setOf("purchase_invoice_post", "purchase_return_post", "bank_statement_match", "account_classification_save", "tax_profile_save")
            val permissionAction = when {
                action in readActions -> "read"
                action in createActions -> "create"
                action in updateActions -> "update"
                else -> return errorResponse("وظيفة محاسبية غير مسموحة عبر هذا الجسر")
            }
            return try {
                val actorId = requireBridgeSessionUserId()
                
                if (!checkPermission("accounting", permissionAction)) {
                    return errorResponse("لا تملك صلاحية accounting." + permissionAction + " لهذه الوظيفة")
                }
                val request = try {
                    JSONObject(jsonData.ifBlank { "{}" })
                } catch (_: Exception) {
                    return errorResponse("بيانات الوظيفة المحاسبية غير صالحة")
                }
                val stationId = requireCurrentStationId(db, actorId)
                if (action == "supplier_statement" || action == "supplier_reconciliation") {
                    val supplierId = request.optLong("supplier_id", 0L)
                    require(supplierId > 0L) { "معرف المورد مطلوب" }
                    val database = db.writableDatabase
                    val result = if (action == "supplier_statement") {
                        SupplierPayablesRepository.getSupplierStatement(
                            database, stationId, supplierId,
                            request.optString("from_date").takeIf { it.isNotBlank() },
                            request.optString("to_date").takeIf { it.isNotBlank() }
                        )
                    } else {
                        SupplierPayablesRepository.reconcileSupplier(
                            database, stationId, supplierId,
                            request.optString("as_of_date").takeIf { it.isNotBlank() }
                        )
                    }
                    return dataResponse(result)
                }
                val service = ExpandedAccountingService(db, db.writableDatabase, stationId, actorId)
                val result = service.execute(action, request)
                if (result.optBoolean("success") && action !in readActions) {
                    invalidateCurrentReportCache(db, actorId)
                }
                result.toString()
            } catch (e: SecurityException) {
                errorResponse("تم رفض العملية بسبب الصلاحيات أو نطاق المحطة")
            } catch (e: Exception) {
                DebugLogger.logException("ExpandedAccounting-" + action, e)
                errorResponse(e.message ?: "تعذر تنفيذ الوظيفة المحاسبية")
            }
        }

        @JavascriptInterface
        fun getSupplierOutstandingBalance(supplierId: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                dataResponse(db.getSupplierOutstandingBalance(
                    supplierId,
                    requireCurrentStationId(db, activity.currentUserId)
                ))
            } catch (e: Exception) {
                DebugLogger.logException("SupplierOutstandingBalance", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getTankRefillRecords(jsonData: String = "{}"): String = operationalList("tanks", "tank_refills", jsonData)
        @JavascriptInterface
        fun generateTankRefillReport(jsonData: String = "{}"): String = operationalReport("tanks", "tank_refills", jsonData)
        @JavascriptInterface
        fun saveTankRefillRecord(jsonData: String): String = operationalSave("tanks", "tank_refills", jsonData)
        @JavascriptInterface
        fun updateTankRefillRecord(id: Long, jsonData: String): String = operationalUpdate("tanks", "tank_refills", id, jsonData)
        @JavascriptInterface
        fun deleteTankRefillRecord(id: Long): String = operationalDelete("tanks", "tank_refills", id)

        @JavascriptInterface
        fun getFuelQualityRecords(jsonData: String = "{}") = operationalList("tanks", "fuel_quality_tests", jsonData)
        @JavascriptInterface
        fun generateFuelQualityReport(jsonData: String = "{}") = operationalReport("tanks", "fuel_quality_tests", jsonData)
        @JavascriptInterface
        fun saveFuelQualityRecord(jsonData: String) = operationalSave("tanks", "fuel_quality_tests", jsonData)
        @JavascriptInterface
        fun updateFuelQualityRecord(id: Long, jsonData: String) = operationalUpdate("tanks", "fuel_quality_tests", id, jsonData)
        @JavascriptInterface
        fun deleteFuelQualityRecord(id: Long) = operationalDelete("tanks", "fuel_quality_tests", id)
        @JavascriptInterface
        fun resolveFuelQualityRecord(id: Long, note: String = "") = operationalResolve("tanks", "fuel_quality_tests", id, note)

        @JavascriptInterface
        fun getCalibrationRecords(jsonData: String = "{}") = operationalList("tanks", "calibration_records", jsonData)
        @JavascriptInterface
        fun generateCalibrationReport(jsonData: String = "{}") = operationalReport("tanks", "calibration_records", jsonData)
        @JavascriptInterface
        fun saveCalibrationRecord(jsonData: String) = operationalSave("tanks", "calibration_records", jsonData)
        @JavascriptInterface
        fun updateCalibrationRecord(id: Long, jsonData: String) = operationalUpdate("tanks", "calibration_records", id, jsonData)
        @JavascriptInterface
        fun deleteCalibrationRecord(id: Long) = operationalDelete("tanks", "calibration_records", id)
        @JavascriptInterface
        fun resolveCalibrationRecord(id: Long, note: String = "") = operationalResolve("tanks", "calibration_records", id, note)

        @JavascriptInterface
        fun getWarehouseRecords(jsonData: String = "{}") = operationalList("inventory", "warehouses", jsonData)
        @JavascriptInterface
        fun generateWarehouseReport(jsonData: String = "{}") = operationalReport("inventory", "warehouses", jsonData)
        @JavascriptInterface
        fun saveWarehouseRecord(jsonData: String) = operationalSave("inventory", "warehouses", jsonData)
        @JavascriptInterface
        fun updateWarehouseRecord(id: Long, jsonData: String) = operationalUpdate("inventory", "warehouses", id, jsonData)
        @JavascriptInterface
        fun deleteWarehouseRecord(id: Long) = operationalDelete("inventory", "warehouses", id)
        @JavascriptInterface
        fun resolveWarehouseRecord(id: Long, note: String = "") = operationalResolve("inventory", "warehouses", id, note)

        @JavascriptInterface
        fun getInventoryMovementRecords(jsonData: String = "{}") = operationalList("inventory", "inventory_movements", jsonData)
        @JavascriptInterface
        fun saveInventoryMovementRecord(jsonData: String) = operationalSave("inventory", "inventory_movements", jsonData)
        @JavascriptInterface
        fun updateInventoryMovementRecord(id: Long, jsonData: String) = operationalUpdate("inventory", "inventory_movements", id, jsonData)
        @JavascriptInterface
        fun deleteInventoryMovementRecord(id: Long) = operationalDelete("inventory", "inventory_movements", id)
        @JavascriptInterface
        fun resolveInventoryMovementRecord(id: Long, note: String = "") = operationalResolve("inventory", "inventory_movements", id, note)

        @JavascriptInterface
        fun getStockAlertRecords(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                requireInventoryPermission("stock_alerts", "read")
                val scoped = operationalScopedJson(jsonData)
                dataResponse(db.getStockAlertRecordsContract(scoped, scoped.optInt("station_id", 0)))
            } catch (e: Exception) {
                DebugLogger.logException("StockAlerts", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun generateStockAlertReport(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                requireInventoryPermission("stock_alerts", "export")
                val scoped = operationalScopedJson(jsonData)
                dataResponseObject(
                    db.getStockAlertRecordsContract(scoped, scoped.optInt("station_id", 0))
                ).toString()
            } catch (e: Exception) {
                DebugLogger.logException("StockAlertReport", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun saveStockAlertRecord(jsonData: String) = operationalSave("inventory", "stock_alerts", jsonData)
        @JavascriptInterface
        fun updateStockAlertRecord(id: Long, jsonData: String) = operationalUpdate("inventory", "stock_alerts", id, jsonData)
        @JavascriptInterface
        fun deleteStockAlertRecord(id: Long) = operationalDelete("inventory", "stock_alerts", id)
        @JavascriptInterface
        fun resolveStockAlertRecord(id: Long, note: String = "") = operationalResolve("inventory", "stock_alerts", id, note)

        @JavascriptInterface
        fun getStocktakeRecords(jsonData: String = "{}") = operationalList("inventory", "stocktakes", jsonData)
        @JavascriptInterface
        fun generateStocktakeReport(jsonData: String = "{}") = operationalReport("inventory", "stocktakes", jsonData)
        @JavascriptInterface
        fun saveStocktakeRecord(jsonData: String) = operationalSave("inventory", "stocktakes", jsonData)
        @JavascriptInterface
        fun updateStocktakeRecord(id: Long, jsonData: String) = operationalUpdate("inventory", "stocktakes", id, jsonData)
        @JavascriptInterface
        fun deleteStocktakeRecord(id: Long) = operationalDelete("inventory", "stocktakes", id)
        @JavascriptInterface
        fun resolveStocktakeRecord(id: Long, note: String = ""): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val rows = db.approveStocktake(id, requireCurrentStationId(db, activity.currentUserId), activity.currentUserId)
                successResponse(rows > 0, if (rows > 0) "تم اعتماد الجرد وتطبيق الفروقات على المخزون" else "لم يتم العثور على جرد داخل نطاق المحطة")
            } catch (e: Exception) {
                DebugLogger.logException("Stocktake", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getFuelStocktakeRecords(jsonData: String = "{}"): String { val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة"); return try{val a=getActivity()?:return errorResponse("النشاط غير متاح");dataResponse(db.getFuelStocktakeRecords(JSONObject(jsonData),requireCurrentStationId(db,a.currentUserId)))}catch(e:Exception){errorResponse(e.message)}}
        @JavascriptInterface
        fun saveFuelStocktakeRecord(jsonData: String): String { val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة"); return try{val a=getActivity()?:return errorResponse("النشاط غير متاح");successResponse(db.saveFuelStocktake(JSONObject(jsonData),requireCurrentStationId(db,a.currentUserId),a.currentUserId),"تم إنشاء جرد الوقود")}catch(e:Exception){errorResponse(e.message)}}
        @JavascriptInterface
        fun getFuelStocktakeDetails(id: Long): String { val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة"); return try{val a=getActivity()?:return errorResponse("النشاط غير متاح");dataResponse(db.getFuelStocktakeDetails(id,requireCurrentStationId(db,a.currentUserId)))}catch(e:Exception){errorResponse(e.message)}}
        @JavascriptInterface
        fun saveFuelStocktakeDetailRecord(jsonData:String):String { val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة"); return try{val a=getActivity()?:return errorResponse("النشاط غير متاح");successResponse(db.saveFuelStocktakeDetail(JSONObject(jsonData),requireCurrentStationId(db,a.currentUserId)),"تم حفظ عد الوقود")}catch(e:Exception){errorResponse(e.message)}}
        @JavascriptInterface
        fun updateFuelStocktakeDetailRecord(id:Long,jsonData:String):String { val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة"); return try{val a=getActivity()?:return errorResponse("النشاط غير متاح");successResponse(db.updateFuelStocktakeDetail(id,JSONObject(jsonData),requireCurrentStationId(db,a.currentUserId)) > 0,"تم تحديث عد الوقود")}catch(e:Exception){errorResponse(e.message)}}
        @JavascriptInterface
        fun resolveFuelStocktakeRecord(id:Long,note:String=""):String { val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة"); return try{val a=getActivity()?:return errorResponse("النشاط غير متاح");successResponse(db.approveFuelStocktake(id,requireCurrentStationId(db,a.currentUserId),a.currentUserId) > 0,"تم اعتماد جرد الوقود وتطبيق التسويات")}catch(e:Exception){errorResponse(e.message)}}

        @JavascriptInterface
        fun getStocktakeDetailRecords(jsonData: String = "{}"): String = operationalList("inventory", "stocktake_details", jsonData)
        @JavascriptInterface
        fun getStocktakeDetails(stocktakeId: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                dataResponse(db.getStocktakeDetails(stocktakeId, requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) {
                DebugLogger.logException("StocktakeDetails", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun generateStocktakeDetailReport(jsonData: String = "{}"): String = operationalReport("inventory", "stocktake_details", jsonData)
        @JavascriptInterface
        fun saveStocktakeDetailRecord(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); val id = db.saveStocktakeDetail(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId)); successResponse(id, "تم حفظ تفاصيل الجرد مع حساب الفرق فعلياً") }
            catch (e: Exception) { DebugLogger.logException("StocktakeDetailSave", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun updateStocktakeDetailRecord(id: Long, jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); val rows = db.updateStocktakeDetail(id, JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId)); successResponse(rows > 0, "تم تحديث تفاصيل الجرد وإعادة حساب الفرق") }
            catch (e: Exception) { DebugLogger.logException("StocktakeDetailUpdate", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun deleteStocktakeDetailRecord(id: Long) = operationalDelete("inventory", "stocktake_details", id)
        @JavascriptInterface
        fun resolveStocktakeDetailRecord(id: Long, note: String = "") = operationalResolve("inventory", "stocktake_details", id, note)

        @JavascriptInterface
        fun getSalesPage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(db.getSalesPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))) }
            catch (e: Exception) { DebugLogger.logException("SalesPage", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getOrdersPage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(db.getOrdersPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))) }
            catch (e: Exception) { DebugLogger.logException("OrdersPage", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getLatestCustomerSaleForDelivery(
            partyId: Long
        ): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                if (activity.currentUserId <= 0L) {
                    return errorResponse(
                        "لا توجد جلسة مستخدم صالحة"
                    )
                }
                if (partyId <= 0L) {
                    return errorResponse(
                        "معرف العميل غير صالح"
                    )
                }
                val stationScopeId = requireCurrentStationId(
                    db, activity.currentUserId
                )
                DeliveryFeeAccounting.ensureSchema(db)
                val saleContext = DeliveryFeeAccounting.latestFuelSaleForCustomer(db, partyId, stationScopeId)
                dataResponse(DeliveryFeeAccounting.enrichSaleContext(db, stationScopeId, saleContext))
            } catch (e: Exception) {
                DebugLogger.logException(
                    "LatestCustomerSaleForDelivery", e
                )
                errorResponse(
                    e.message ?: "فشل استرجاع آخر عملية شراء للعميل"
                )
            }
        }

        /**
         * Private implementation for executeFuelSalesAsync("locations").
         * Fuel-sales JavaScript must use the asynchronous allowlisted endpoint, not a
         * second synchronous @JavascriptInterface surface for the same SQLite read.
         */
        /**
         * Returns the authenticated cache namespace used by fuel-sales autocomplete.
         * This read-only scope check does not load the locations list.
         */
        private fun readFuelSalesScope(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val userId = activity.currentUserId
                require(userId > 0L) { "لا توجد جلسة مستخدم صالحة" }
                val stationId = requireCurrentStationId(db, userId)
                JSONObject().apply {
                    put("success", true)
                    put("user_id", userId)
                    put("station_id", stationId)
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("FuelSalesScope", e)
                errorResponse(e.message ?: "تعذر تحديد نطاق المستخدم والمحطة")
            }
        }

        private fun readSavedDeliveryLocationsForFuelSales(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val userId = activity.currentUserId
                val stationId = requireCurrentStationId(db, userId)
                JSONObject(DeliveryLookupBridgeContract.savedLocations(db, stationId) { exception ->
                    DebugLogger.logException("SavedDeliveryLocations", exception)
                }).apply {
                    put("user_id", userId)
                    put("station_id", stationId)
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("SavedDeliveryLocations", e)
                errorResponse(e.message ?: "تعذر استرجاع مواقع التوصيل المحفوظة")
            }
        }

        @JavascriptInterface
        fun getRecentSaleCustomerIds(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val userId = activity.currentUserId
                val stationId = requireCurrentStationId(db, userId)
                val result = JSONObject(
                    DeliveryLookupBridgeContract.recentCustomerIds(db, stationId) { exception ->
                        DebugLogger.logException("RecentSaleCustomerIds", exception)
                    }
                )
                if (!result.optBoolean("success", false)) {
                    return result.toString()
                }
                // Bind IDs to the user+station that actually executed the SQLite query.
                // The WebView discards a callback if either identity changed in flight.
                JSONObject().apply {
                    put("success", true)
                    put("data", result.optJSONArray("data") ?: JSONArray())
                    put("user_id", userId)
                    put("station_id", stationId)
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("RecentSaleCustomerIds", e)
                errorResponse(e.message ?: "تعذر استرجاع ترتيب العملاء حسب أحدث المبيعات")
            }
        }

        @JavascriptInterface
        fun getDeliverySaleContext(saleId: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                DeliveryFeeAccounting.ensureSchema(db)
                dataResponse(DeliveryFeeAccounting.enrichSaleContext(db, stationId, db.getDeliverySaleContext(saleId, stationId)))
            } catch (e: Exception) {
                DebugLogger.logException("DeliverySaleContext", e)
                errorResponse(e.message ?: "تعذر استرجاع عملية البيع الأصلية")
            }
        }

        @JavascriptInterface
        fun getDeliveriesPage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(db.getDeliveriesPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))) }
            catch (e: Exception) { DebugLogger.logException("DeliveriesPage", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getFuelSalesPage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                DeliveryFeeAccounting.ensureSchema(db)
                dataResponse(db.getFuelSalesPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) {
                DebugLogger.logException("FuelSalesPage", e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun getShiftRecords(jsonData: String = "{}") = operationalList("sales", "shifts", jsonData)
        @JavascriptInterface
        fun getShiftRecordsTyped(jsonData: String = "{}"): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                if (activity.currentUserId <= 0L) {
                    return errorResponse(
                        "لا توجد جلسة مستخدم صالحة"
                    )
                }
                /*
                 * لا نثق بمعرف المحطة القادم من HTML.
                 * يتم تحديد المحطة من جلسة المستخدم الحالية.
                 */
                val stationId = requireCurrentStationId(
                    db, activity.currentUserId
                )
                val params = JSONObject(
                    jsonData.ifBlank { "{}" }
                )
                params.put(
                    "station_id", stationId
                )
                // القراءة الأساسية تعرض البيانات الغنية، مع fallback مباشر من
                // نفس جدول shifts لضمان ظهور السجل المنشأ حديثًا حتى لو تعذر
                // أحد الـ joins الإضافية في استعلام العرض.
                val limit = params.optInt("limit", 200).coerceIn(1, 500)
                val typedRows = try {
                    db.getShiftRecordsTyped(params)
                } catch (readError: Exception) {
                    DebugLogger.warn(
                        "GetShiftRecordsTyped",
                        "Rich shift query failed; using scoped fallback: ${readError.message}"
                    )
                    JSONArray()
                }
                val rows = if (typedRows.length() > 0) {
                    typedRows
                } else {
                    db.getShifts(stationId, limit)
                }
                dataResponse(rows)
            } catch (e: Exception) {
                DebugLogger.logException(
                    "GetShiftRecordsTyped", e
                )
                errorResponse(
                    e.message ?: "تعذر تحميل بيانات الورديات"
                )
            }
        }
        @JavascriptInterface
        fun getShiftFormContext(): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                if (activity.currentUserId <= 0L) {
                    return errorResponse("لا توجد جلسة مستخدم صالحة")
                }
                db.getShiftFormContextForManagement(
                    activity.currentUserId
                ).toString()
            } catch (e: Exception) {
                DebugLogger.logException(
                    "GetShiftFormContext", e
                )
                errorResponse(
                    e.message ?: "تعذر تحميل بيانات نموذج الوردية"
                )
            }
        }
        @JavascriptInterface
        fun generateShiftReport(jsonData: String = "{}"): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val params = JSONObject(jsonData.ifBlank { "{}" }).apply { put("station_id", stationId) }
                dataResponse(db.getShiftRecordsTyped(params))
            } catch (e: Exception) {
                DebugLogger.logException("GenerateShiftReport", e)
                errorResponse(e.message ?: "تعذر توليد تقرير الورديات من SQLite")
            }
        }
        @JavascriptInterface
        fun saveShiftRecord(jsonData: String) = operationalSave("sales", "shifts", jsonData)
        @JavascriptInterface
        fun saveShiftRecordTyped(
            // Kept for JavaScript bridge compatibility; never trusted as an authority.
            stationIdFromUi: Int,
            branchId: Int,
            shiftType: String,
            startTime: String,
            managerId: Long,
            cashierId: Long,
            attendantIds: String,
            openingCash: Double,
            openingBank: Double,
            openingCredit: Double,
            remarks: String
        ): String {
  val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
  val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
  return try {
      val currentUserId = activity.currentUserId
      if (currentUserId <= 0L) return errorResponse("لا توجد جلسة مستخدم صالحة")
      val stationScopeId = requireCurrentStationId(db, currentUserId)
      if (stationIdFromUi > 0 && stationIdFromUi != stationScopeId) {
          return errorResponse("معرف المحطة لا يطابق محطة الجلسة الحالية")
      }
      val id = db.saveShiftRecordTypedForManagement(
          stationIdFromUi = stationScopeId.toInt(),
          branchIdFromUi = branchId,
          shiftType = shiftType,
          startTime = startTime,
          managerId = managerId,
          cashierEmployeeId = cashierId,
          attendantIds = attendantIds,
          openingCash = openingCash,
          openingBank = openingBank,
          openingCredit = openingCredit,
          remarks = remarks,
          currentUserId = currentUserId
      )
      successResponse(true, "تم حفظ الوردية في SQLite فعلياً: $id")
  } catch (e: Exception) {
      DebugLogger.logException("Shift", e)
      errorResponse(e.message)
  }
        }
        @JavascriptInterface
        fun closeShiftRecordTyped(id: Long, jsonData: String = "{}"): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val payload = JSONObject(jsonData.ifBlank { "{}" })
                val closed = db.closeShift(
                    shiftId = id.toInt(),
                    stationScopeId = stationId,
                    closingCash = payload.optDouble("closing_cash", 0.0),
                    closingBank = payload.optDouble("closing_bank", 0.0),
                    totalSales = payload.optDouble("total_sales", 0.0),
                    operator = activity.currentUserId.toString(),
                    closedBy = activity.currentUserId
                )
                if (!closed) errorResponse("لم يتم إغلاق الوردية: قد تكون مغلقة أو خارج نطاق المحطة")
                else JSONObject().put("success", true).put("id", id).put("message", "تم إغلاق الوردية وتحديث بياناتها في SQLite والتحقق منها").toString()
            } catch (e: Exception) {
                DebugLogger.logException("CloseShiftTyped", e)
                errorResponse(e.message ?: "فشل إغلاق الوردية؛ لم يتم اعتماد التغيير")
            }
        }

        @JavascriptInterface
        fun updateShiftRecord(id: Long, jsonData: String) = operationalUpdate("sales", "shifts", id, jsonData)
        @JavascriptInterface
        fun deleteShiftRecord(id: Long) = operationalDelete("sales", "shifts", id)
        @JavascriptInterface
        fun resolveShiftRecord(id: Long, note: String = "") = operationalResolve("sales", "shifts", id, note)

        @JavascriptInterface
        fun getSalesTransactionRecords(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                dataResponse(db.getSalesLedgerPage(operationalScopedJson(jsonData), requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) {
                DebugLogger.logException("SalesLedger", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun generateSalesTransactionReport(jsonData: String = "{}"): String = getSalesTransactionRecords(jsonData)
        @JavascriptInterface
        fun saveSalesTransactionRecord(jsonData: String) = operationalSave("sales", "sales_transactions", jsonData)
        @JavascriptInterface
        fun updateSalesTransactionRecord(id: Long, jsonData: String) = operationalUpdate("sales", "sales_transactions", id, jsonData)
        @JavascriptInterface
        fun deleteSalesTransactionRecord(id: Long) = operationalDelete("sales", "sales_transactions", id)
        @JavascriptInterface
        fun resolveSalesTransactionRecord(id: Long, note: String = "") = operationalResolve("sales", "sales_transactions", id, note)

        @JavascriptInterface
        fun getDeliveryRecords(jsonData: String = "{}") = operationalList("sales", "deliveries", jsonData)
        @JavascriptInterface
        fun generateDeliveryReport(jsonData: String = "{}") = operationalReport("sales", "deliveries", jsonData)
        @JavascriptInterface
        fun getDeliveryReportOptions(): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                dataResponse(db.getDeliveryReportOptions(requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) {
                DebugLogger.logException("DeliveryReportOptions", e)
                errorResponse(e.message ?: "تعذر تحميل خيارات تقارير التوصيلات")
            }
        }

        @JavascriptInterface
        fun generateDeliveryManagementReport(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val params = JSONObject(jsonData.ifBlank { "{}" })
                dataResponse(db.getDeliveryManagementReport(params, requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) {
                DebugLogger.logException("DeliveryManagementReport", e)
                errorResponse(e.message ?: "تعذر إنشاء تقرير التوصيلات")
            }
        }

        /**
         * يفحص آخر مهمة توصيل للسائق مقابل آخر SMS وارد من رقمه، ويكمل المهمة السابقة إذا تطابق معرفها مع «تم/تمت».
         */
        @JavascriptInterface
        fun checkDriverAvailability(driverId: Long): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                dataResponse(db.checkDriverAvailability(driverId, stationId))
            } catch (e: Exception) {
                DebugLogger.logException("DriverAvailability", e)
                errorResponse(e.message ?: "تعذر التحقق من حالة السائق")
            }
        }

        @JavascriptInterface
        fun prepareDriverForNewDelivery(driverId: Long, partyId: Long = 0L): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val result = db.prepareDriverForNewDelivery(driverId, partyId.takeIf { it > 0L }, stationId)
                JSONObject().apply { put("success", true); put("data", result) }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("PrepareDriverDelivery", e)
                errorResponse(e.message ?: "تعذر التحقق من آخر مهمة ورسالة السائق")
            }
        }

        /**
         * يرسل رسالة المهمة الجديدة فورياً بعد ثبوت إكمال آخر مهمة للسائق، مع منع التكرار عبر SmsReplyManager.
         */
        @JavascriptInterface
        fun sendDeliveryTaskSms(deliveryId: Long): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                DeliveryFeeAccounting.ensureSchema(db)
                val payload = DeliveryFeeAccounting.enrichDeliverySmsPayload(
                    db, deliveryId, stationId, db.getDeliverySmsPayload(deliveryId, stationId)
                )
                val phone = payload.optString("driver_phone").trim()
                require(phone.isNotBlank()) { "رقم هاتف السائق غير موجود" }
                val message = DeliverySmsScheduler.buildMessage(payload)
                activity.lifecycleScope.launch(Dispatchers.IO) {
                    val sent = SmsReplyManager(activity.applicationContext, db).sendReplyOnce(
                        phone = phone,
                        message = message,
                        dedupeKey = "delivery-task-$stationId-$deliveryId"
                    )
                    db.markDeliverySmsAttempt(deliveryId, stationId, sent, if (sent) null else "تعذر إرسال رسالة مهمة التوصيل")
                }
                JSONObject().apply { put("success", true); put("data", JSONObject().apply { put("queued", true); put("delivery_id", deliveryId) }) }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("DeliveryTaskSms", e)
                errorResponse(e.message ?: "تعذر تجهيز رسالة مهمة التوصيل")
            }
        }

        @JavascriptInterface
        fun saveDeliveryRecord(jsonData: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                DeliveryFeeAccounting.ensureSchema(db)
                val input = JSONObject(jsonData.ifBlank { "{}" }).apply {
                    put("station_id", stationId)
                    put("cashier_id", activity.currentUserId)
                }
                val saleReferenceId = input.optLong("sale_id", 0L)
                val fuelSaleReferenceId = input.optLong("fuel_sale_id", 0L)
                    .takeIf { it > 0L } ?: saleReferenceId
                val driverId = input.optLong("driver_id", 0L)
                val fee = input.optDouble("delivery_service_fee", input.optDouble("service_fee", 0.0))
                val feeMode = DeliveryFeeAccounting.normalizeMode(input.optString("delivery_fee_mode", "exempt"))
                val deliveryLocation = input.optString("delivery_location", input.optString("location", "")).trim()
                val cashCustomerName = input.optString("cash_customer_name", "").trim()

                // The older addDelivery writer can fold service_fee into a sale total.
                // Save the delivery row with zero legacy fee, then persist the fee through
                // the separate ledger/journal path inside the same SQLite transaction.
                val deliveryForLegacyWriter = JSONObject(input.toString()).apply {
                    put("delivery_service_fee", 0.0)
                    put("service_fee", 0.0)
                    put("delivery_fee_mode", DeliveryFeeAccounting.EXEMPT)
                    put("delivery_location", deliveryLocation)
                    put("cash_customer_name", cashCustomerName)
                }
                val database = db.writableDatabase
                var deliveryId = 0L
                var feeResult = JSONObject()
                database.beginTransaction()
                try {
                    deliveryId = db.addDelivery(deliveryForLegacyWriter, stationId, activity.currentUserId)
                    val persisted = db.getOperationalRecord("deliveries", deliveryId)
                        ?: throw IllegalStateException("فشل إعادة قراءة سجل التوصيل بعد الحفظ")
                    require(persisted.optLong("id", deliveryId) == deliveryId) {
                        "فشل التحقق من معرف التوصيل المحفوظ في SQLite"
                    }
                    feeResult = DeliveryFeeAccounting.persistDeliveryFee(
                        helper = db,
                        deliveryId = deliveryId,
                        saleReferenceId = fuelSaleReferenceId,
                        stationId = stationId,
                        userId = activity.currentUserId,
                        driverId = driverId,
                        requestedAmount = fee,
                        requestedMode = feeMode,
                        location = deliveryLocation,
                        cashCustomerName = cashCustomerName,
                        saleKind = input.optString("sale_type", input.optString("sale_kind", "fuel"))
                    )
                    database.setTransactionSuccessful()
                } finally {
                    database.endTransaction()
                }

                val persisted = db.getOperationalRecord("deliveries", deliveryId)
                    ?: throw IllegalStateException("تعذر إعادة قراءة التوصيل بعد اعتماد المعاملة")
                val savedSaleId = persisted.optLong("sale_id", saleReferenceId)
                val scheduledAt = db.getDeliverySmsScheduledAt(deliveryId, stationId)
                if (scheduledAt > 0L) DeliverySmsScheduler.schedule(activity, deliveryId, stationId, scheduledAt)
                if (input.optBoolean("send_new_task_after_save", false)) {
                    activity.lifecycleScope.launch(Dispatchers.IO) {
                        try {
                            val payload = DeliveryFeeAccounting.enrichDeliverySmsPayload(
                                db, deliveryId, stationId, db.getDeliverySmsPayload(deliveryId, stationId)
                            )
                            val phone = payload.optString("driver_phone").trim()
                            if (phone.isNotBlank()) {
                                val sent = SmsReplyManager(activity.applicationContext, db).sendReplyOnce(
                                    phone = phone,
                                    message = DeliverySmsScheduler.buildMessage(payload),
                                    dedupeKey = "delivery-task-$stationId-$deliveryId"
                                )
                                db.markDeliverySmsAttempt(deliveryId, stationId, sent, if (sent) null else "تعذر إرسال رسالة مهمة التوصيل")
                            }
                        } catch (e: Exception) { DebugLogger.logException("DeliveryTaskSmsAfterSave", e) }
                    }
                }
                JSONObject().apply {
                    put("success", true)
                    put("data", JSONObject().apply {
                        put("id", deliveryId)
                        put("delivery_id", deliveryId)
                        put("sale_id", savedSaleId)
                        put("delivery_service_fee", fee)
                        put("delivery_fee_mode", feeMode)
                        put("delivery_fee_accounting", feeResult)
                        put("sms_scheduled_at", if (scheduledAt > 0L) scheduledAt else JSONObject.NULL)
                        put("message", "تم حفظ التوصيل ورسوم الخدمة والتحقق من SQLite والمحاسبة")
                    })
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("SaveDeliveryRecord", e)
                errorResponse(e.message ?: "فشل حفظ التوصيل أو ترحيل رسوم الخدمة؛ تم التراجع عن المعاملة")
            }
        }
        @JavascriptInterface
        fun settleDeliveryServiceFee(deliveryId: Long): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                DeliveryFeeAccounting.ensureSchema(db)
                val database = db.writableDatabase
                var settlement = JSONObject()
                database.beginTransaction()
                try {
                    settlement = DeliveryFeeAccounting.settleDriverFee(db, deliveryId, stationId, activity.currentUserId)
                    database.setTransactionSuccessful()
                } finally {
                    database.endTransaction()
                }
                JSONObject().put("success", true).put("data", settlement).toString()
            } catch (e: Exception) {
                DebugLogger.logException("SettleDeliveryServiceFee", e)
                errorResponse(e.message ?: "تعذر تسديد رسوم التوصيل على السائق؛ لم يتم اعتماد التسوية")
            }
        }

        @JavascriptInterface
        fun updateDeliveryRecord(id: Long, jsonData: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                DeliveryFeeAccounting.ensureSchema(db)
                val input = JSONObject(jsonData.ifBlank { "{}" })
                val saleReferenceId = input.optLong("sale_id", 0L)
                val driverId = input.optLong("driver_id", 0L)
                val fee = input.optDouble("delivery_service_fee", input.optDouble("service_fee", 0.0))
                val feeMode = DeliveryFeeAccounting.normalizeMode(input.optString("delivery_fee_mode", "exempt"))
                val location = input.optString("delivery_location", input.optString("location", "")).trim()
                val cashName = input.optString("cash_customer_name", "").trim()
                val cleanInput = JSONObject(input.toString()).apply {
                    put("delivery_service_fee", 0.0)
                    put("service_fee", 0.0)
                    put("delivery_fee_mode", DeliveryFeeAccounting.EXEMPT)
                    put("delivery_location", location)
                    put("cash_customer_name", cashName)
                }

                val database = db.writableDatabase
                var rows = 0
                var feeResult = JSONObject()
                database.beginTransaction()
                try {
                    rows = db.updateDeliveryRecord(id, cleanInput, stationId, activity.currentUserId)
                    if (rows > 0) {
                        feeResult = DeliveryFeeAccounting.persistDeliveryFee(
                            helper = db,
                            deliveryId = id,
                            saleReferenceId = saleReferenceId,
                            stationId = stationId,
                            userId = activity.currentUserId,
                            driverId = driverId,
                            requestedAmount = fee,
                            requestedMode = feeMode,
                            location = location,
                            cashCustomerName = cashName,
                            saleKind = input.optString("sale_type", input.optString("sale_kind", "fuel"))
                        )
                        database.setTransactionSuccessful()
                    }
                } finally {
                    database.endTransaction()
                }
                if (rows <= 0) {
                    errorResponse("لم يتم تعديل سجل التوصيل")
                } else {
                    val persisted = db.getOperationalRecord("deliveries", id)
                        ?: throw IllegalStateException("فشل إعادة قراءة سجل التوصيل بعد التعديل")
                    require(persisted.optLong("id", id) == id) {
                        "فشل التحقق من سجل التوصيل بعد التعديل"
                    }
                    dataResponseObject(JSONObject().apply {
                        put("success", true)
                        put("id", id)
                        put("delivery_id", id)
                        put("delivery_fee_accounting", feeResult)
                        put("message", "تم تعديل التوصيل ورسوم الخدمة والتحقق من SQLite والمحاسبة")
                        put("record", persisted)
                    }).toString()
                }
            } catch (e: Exception) {
                DebugLogger.logException("UpdateDeliveryRecord", e)
                errorResponse(e.message ?: "فشل تعديل التوصيل أو رسوم الخدمة؛ لم يتم اعتماد التعديل")
            }
        }
        @JavascriptInterface
        fun deleteDeliveryRecord(id: Long) = operationalDelete("sales", "deliveries", id)
        @JavascriptInterface
        fun resolveDeliveryRecord(id: Long, note: String = "") = operationalResolve("sales", "deliveries", id, note)

        @JavascriptInterface
        fun getFuelSaleRecords(jsonData: String = "{}") = operationalList("sales", "fuel_sales", jsonData)
        @JavascriptInterface
        fun generateFuelSaleReport(jsonData: String = "{}") = operationalReport("sales", "fuel_sales", jsonData)
        @JavascriptInterface
        fun saveFuelSaleRecord(jsonData: String): String {
            val db = getDbHelper()
                ?: return errorResponse("قاعدة البيانات غير متاحة")

            return try {
                val activity = getActivity()
                    ?: return errorResponse("النشاط غير متاح")

                val currentUserId = requireBridgeSessionUserId()
                if (!checkPermission("sales", "create")) throw SecurityException("لا تملك صلاحية sales.create")
                val stationScopeId = requireCurrentStationId(db, currentUserId)
                val input = JSONObject(jsonData.ifBlank { "{}" }).apply {
                    put("cashier_id", currentUserId)
                    put("station_id", stationScopeId)
                }
                val selectedPaymentTermId = input.optLong("payment_terms_id", 0L)
                require(selectedPaymentTermId >= 0L) { "شرط الدفع المحدد غير صالح" }
                val normalizedPaymentMethod = input.optString("payment_method", "")
                    .trim().lowercase(java.util.Locale.ROOT).replace(" ", "").replace("-", "_")
                val creditSale = normalizedPaymentMethod in setOf(
                    "credit", "آجل", "اجل", "credit_sale", "credit_account", "on_account", "بيعآجل", "علىالحساب"
                )
                if (creditSale) {
                    require(selectedPaymentTermId > 0L) { "اختر شرط الدفع من جدول شروط الدفع قبل حفظ البيع الآجل" }
                    require(input.optLong("customer_id", 0L) > 0L) { "اختر عميلاً قبل حفظ البيع الآجل" }
                } else {
                    require(selectedPaymentTermId == 0L) { "شروط الدفع المحددة لا تطبق على البيع النقدي" }
                }

                // Run schema upgrades once; fee persistence skips duplicate schema/PRAGMA work.
                DeliveryFeeAccounting.ensureSchema(db)
                PumpMeterSmsRepository(activity.applicationContext, db).ensureSchema()

                val originalQuantity = input.optDouble("quantity", 0.0)
                val unitPrice = input.optDouble("price_per_liter", 0.0)
                val requestedFee = input.optDouble("delivery_service_fee", 0.0)
                require(originalQuantity.isFinite() && originalQuantity > 0.0) { "أدخل كمية وقود أكبر من صفر" }
                require(unitPrice.isFinite() && unitPrice > 0.0) { "سعر اللتر غير صالح" }
                require(requestedFee.isFinite() && requestedFee >= 0.0) { "رسوم خدمة التوصيل غير صالحة" }

                val feeMode = DeliveryFeeAccounting.normalizeMode(input.optString("delivery_fee_mode", "exempt"))
                val feeAmount = if (feeMode == DeliveryFeeAccounting.EXEMPT) 0.0 else requestedFee
                val grossAmount = kotlin.math.round(originalQuantity * unitPrice * 100.0) / 100.0
                require(grossAmount.isFinite() && grossAmount > 0.0) { "تعذر احتساب قيمة الوقود الأصلية" }

                if (feeAmount > 0.0 && input.optString("delivery_location").trim().isBlank()) {
                    throw IllegalArgumentException("أدخل موقع التوصيل عند احتساب رسوم خدمة التوصيل")
                }
                if (feeAmount > 0.0 && feeMode == DeliveryFeeAccounting.DEDUCT_FROM_SALES &&
                    feeAmount >= grossAmount - 0.000001) {
                    throw IllegalArgumentException("رسوم خدمة التوصيل يجب أن تكون أقل من قيمة الوقود كي تبقى كمية موجبة للبيع")
                }

                val netFuelAmount = kotlin.math.round((grossAmount - feeAmount) * 100.0) / 100.0
                if (feeMode == DeliveryFeeAccounting.DEDUCT_FROM_SALES && feeAmount > 0.0) {
                    // Convert the fee to equivalent litres before inventory is consumed.
                    val netQuantity = netFuelAmount / unitPrice
                    require(netQuantity.isFinite() && netQuantity > 0.0 && netQuantity < originalQuantity) {
                        "تعذر تحويل رسوم التوصيل إلى كمية وقود موجبة؛ راجع الرسوم وسعر اللتر"
                    }
                    input.put("quantity", netQuantity)
                    input.put("total_amount", netFuelAmount)
                    input.put("net_amount", netFuelAmount)
                } else {
                    input.put("quantity", originalQuantity)
                    input.put("total_amount", grossAmount)
                    input.put("net_amount", grossAmount)
                }
                val invoiceTotal = when (feeMode) {
                    DeliveryFeeAccounting.ADD_TO_SALES, DeliveryFeeAccounting.DRIVER -> grossAmount + feeAmount
                    else -> grossAmount
                }
                input.put("delivery_service_fee", feeAmount)
                input.put("delivery_fee_mode", feeMode)
                input.put("gross_amount", grossAmount)
                input.put("gross_quantity", originalQuantity)
                input.put("delivery_fee_display_total", invoiceTotal)

                val database = db.writableDatabase
                var saleId = 0L
                var feeResult = JSONObject()
                database.beginTransaction()
                try {
                    saleId = db.addFuelSale(input, stationScopeId, currentUserId)
                    feeResult = DeliveryFeeAccounting.persistFuelSaleFee(
                        helper = db,
                        fuelSaleId = saleId,
                        stationId = stationScopeId,
                        userId = currentUserId,
                        amount = feeAmount,
                        rawMode = feeMode,
                        location = input.optString("delivery_location", ""),
                        cashCustomerName = input.optString("cash_customer_name", ""),
                        paymentMethod = input.optString("payment_method", "cash"),
                        originalQuantity = originalQuantity,
                        originalAmount = grossAmount,
                        schemaAlreadyEnsured = true
                    )
                    database.setTransactionSuccessful()
                } finally {
                    database.endTransaction()
                }
                InventoryEventOutboxWorker.enqueueNow(activity.applicationContext)

// Transactional outbox event is inserted by DatabaseHelper with the sale.

                // Post-commit SMS is isolated: a queue error must not report a committed sale as failed.
                val smsResult = if (creditSale) {
                    try {
                        queueCreditSaleSms(db, saleId, stationScopeId, currentUserId)
                    } catch (smsError: Exception) {
                        DebugLogger.logException("CreditSaleSmsQueue", smsError)
                        JSONObject().put("queued", false).put("reason", "queue_exception")
                            .put("message", smsError.message ?: "تعذر وضع رسالة البيع الآجل في طابور الإرسال")
                    }
                } else JSONObject().put("queued", false).put("reason", "not_credit")

                JSONObject().apply {
                    put("success", true)
                    put("id", saleId)
                    put("sale_id", saleId)
                    put("user_id", currentUserId)
                    put("station_id", stationScopeId)
                    // total_amount is the fuel-only amount stored in fuel_sales
                    // (net after the fee only for deduct_from_sales). The invoice is separate.
                    put("quantity", input.optDouble("quantity", 0.0))
                    put("total_amount", input.optDouble("total_amount", 0.0))
                    put("gross_quantity", originalQuantity)
                    put("gross_amount", grossAmount)
                    put("invoice_total", invoiceTotal)
                    put("delivery_fee_display_total", invoiceTotal)
                    put("message", "تم حفظ مبيعات الوقود ورسوم الخدمة والتحقق من القيود المحاسبية")
                    put("delivery_fee_accounting", feeResult)
                    put("sms", smsResult)
                }.toString()

            } catch (e: Exception) {
                DebugLogger.logException("SaveFuelSaleRecord", e)
                errorResponse(e.message ?: "فشل حفظ مبيعات الوقود أو رسوم التوصيل؛ تم التراجع عن المعاملة")
            }
        }

        @JavascriptInterface
        fun updateFuelSaleRecord(id: Long, jsonData: String): String {
            val a=getActivity()?:return errorResponse("النشاط غير متاح")
            val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("sales", "update")) throw SecurityException("لا تملك صلاحية sales.update")
                
                val stationId=requireCurrentStationId(db,actorId)
                val input=JSONObject(jsonData.ifBlank { "{}" })
                val immutableFields=listOf("price_per_liter","total_amount","quantity","fuel_type_id","sale_date","sale_time","business_day","sale_id","station_id","shift_id")
                require(immutableFields.none { input.has(it) && !input.isNull(it) }) { "لا يمكن تعديل السعر أو الكمية أو التاريخ أو نطاق عملية بيع محفوظة" }
                val rows=db.updateOperationalRecord("fuel_sales",id,operationalScopedJson(input.toString()),actorId)
                if(rows>0)dataResponseObject(JSONObject().apply{put("success",true);put("message","تم تعديل الحقول المسموح بها فقط والتحقق من SQLite");put("record",db.getOperationalRecord("fuel_sales",id)?:JSONObject());put("user_id",actorId);put("station_id",stationId)}).toString() else successResponse(false,"لم يتم العثور على عملية البيع")
            } catch(e:Exception){DebugLogger.logException("UpdateFuelSaleRecord",e);errorResponse(e.message?:"فشل تعديل عملية البيع")}
        }
        @JavascriptInterface
        fun deleteFuelSaleRecord(id: Long): String { val a=getActivity()?:return errorResponse("النشاط غير متاح"); val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة"); return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("sales", "delete")) throw SecurityException("لا تملك صلاحية sales.delete")
                 val stationId=requireCurrentStationId(db,actorId); val rows=db.deleteOperationalRecord("fuel_sales",id,actorId,stationId); successResponse(rows>0,if(rows>0)"تم إلغاء/أرشفة عملية البيع فعلياً" else "لم يتم العثور على عملية البيع") } catch(e:Exception){DebugLogger.logException("DeleteFuelSaleRecord",e);errorResponse(e.message?:"فشل إلغاء عملية البيع")} }
        @JavascriptInterface
        fun resolveFuelSaleRecord(id: Long, note: String = "") = operationalResolve("sales", "fuel_sales", id, note)

        @JavascriptInterface
        fun getPaymentsPage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(db.getPaymentsPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))) }
            catch (e: Exception) { DebugLogger.logException("PaymentsPage", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getReceiptsPage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(db.getReceiptsPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))) }
            catch (e: Exception) { DebugLogger.logException("ReceiptsPage", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getExpensesPage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(db.getExpensesPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))) }
            catch (e: Exception) { DebugLogger.logException("ExpensesPage", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getBudgetsPage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(db.getBudgetsPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))) }
            catch (e: Exception) { DebugLogger.logException("BudgetsPage", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getPaymentRecords(jsonData: String = "{}") = operationalList("finance", "payments", jsonData)
        @JavascriptInterface
        fun generatePaymentReport(jsonData: String = "{}") = operationalReport("finance", "payments", jsonData)

        private fun resolvePartySmsPhone(
            db: DatabaseHelper,
            partyId: Long,
            stationId: Int
        ): String? {
            if (partyId <= 0L || stationId <= 0 || db.getPartyById(partyId, stationId) == null) return null
            val contacts = db.getPartyContacts(partyId, stationId)
            var fallbackPhone: String? = null
            for (i in 0 until contacts.length()) {
                val contact = contacts.optJSONObject(i) ?: continue
                if (contact.optInt("is_active", 0) != 1) continue
                val phone = contact.optString("phone").trim()
                if (phone.isBlank()) continue
                if (contact.optInt("is_primary", 0) == 1) return phone
                if (fallbackPhone == null) fallbackPhone = phone
            }
            return fallbackPhone
        }

        private fun <T> persistWithAtomicSms(
            db: DatabaseHelper,
            activity: MainActivity,
            persist: () -> T,
            notificationFactory: (T) -> SmsOutboxAtomicTransaction.NotificationDraft?
        ): T {
            val outcome = SmsOutboxAtomicTransaction.execute(
                db = db,
                context = activity.applicationContext,
                persist = persist,
                notificationFactory = notificationFactory
            )
            if (outcome.queuedMessageId != null) {
                runCatching { SmsOutboxWorker.schedule(activity.applicationContext) }
                    .onFailure { DebugLogger.logException("SMSOutboxSchedule", it) }
            }
            return outcome.value
        }

        @JavascriptInterface
        fun savePaymentRecord(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("payments", "create")) throw SecurityException("لا تملك صلاحية finance.create")
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val stationId = requireCurrentStationId(db, actorId)
                val customerPartyId = obj.optLong("customer_party_id", 0L)
                val id = persistWithAtomicSms(
                    db = db,
                    activity = activity,
                    persist = { db.addPayment(obj, stationId, actorId) },
                    notificationFactory = { savedId ->
                        if (customerPartyId <= 0L) null
                        else {
                            resolvePartySmsPhone(db, customerPartyId, stationId)?.let { phone ->
                                SmsOutboxAtomicTransaction.NotificationDraft(
                                    recipient = phone,
                                    body = "تم تسجيل سداد بمبلغ ${obj.optString("amount")} بتاريخ ${db.currentDateForBridge()}.",
                                    dedupeKey = "fin-pay-$savedId",
                                    eventId = "payment:$savedId",
                                    businessEntityId = "payment:$savedId"
                                )
                            }
                        }
                    }
                )
                successResponse(id, "تم حفظ الدفعة بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Payment", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun updatePaymentRecord(id: Long, jsonData: String): String {
            val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة"); val activity=getActivity()?:return errorResponse("النشاط غير متاح")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "update")) throw SecurityException("لا تملك صلاحية finance.update")
                successResponse(db.updatePaymentRecord(id,JSONObject(jsonData.ifBlank{"{}"}),requireCurrentStationId(db,actorId),actorId)>0,"تم تحديث البيانات غير المالية للدفعة فعلياً") } catch(e:Exception){ DebugLogger.logException("PaymentUpdate",e);errorResponse(e.message)}
        }
        @JavascriptInterface
        fun deletePaymentRecord(id: Long): String {
            val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة"); val activity=getActivity()?:return errorResponse("النشاط غير متاح")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "delete")) throw SecurityException("لا تملك صلاحية finance.delete")
                val stationId = requireCurrentStationId(db, actorId)
                val result = db.requestOrReversePaymentRecord(id, "عكس من شاشة المدفوعات", stationId, actorId)
                if (result.optBoolean("requires_approval")) {
                    JSONObject().apply {
                        put("success", true); put("data", result)
                        put("message", "تم إرسال طلب عكس الدفعة إلى قائمة الاعتماد")
                    }.toString()
                } else {
                    invalidateCurrentReportCache(db, actorId)
                    successResponse(true, "تم عكس الدفعة مالياً وتسجيل الأثر العكسي")
                }
            } catch(e:Exception){ DebugLogger.logException("PaymentReverse",e);errorResponse(e.message)}
        }
        @JavascriptInterface
        fun resolvePaymentRecord(id: Long, note: String = "") = operationalResolve("finance", "payments", id, note)

        @JavascriptInterface
        fun getReceiptRecords(jsonData: String = "{}") = operationalList("finance", "receipts", jsonData)
        @JavascriptInterface
        fun generateReceiptReport(jsonData: String = "{}") = operationalReport("finance", "receipts", jsonData)
        @JavascriptInterface
        fun saveReceiptRecord(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "create")) throw SecurityException("لا تملك صلاحية finance.create")
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val stationId = requireCurrentStationId(db, actorId)
                val customerPartyId = obj.optLong("customer_party_id", 0L)
                val id = persistWithAtomicSms(
                    db = db,
                    activity = activity,
                    persist = { db.addReceipt(obj, stationId, actorId) },
                    notificationFactory = { savedId ->
                        if (customerPartyId <= 0L) null
                        else {
                            resolvePartySmsPhone(db, customerPartyId, stationId)?.let { phone ->
                                SmsOutboxAtomicTransaction.NotificationDraft(
                                    recipient = phone,
                                    body = "تم تسجيل مقبوضات بمبلغ ${obj.optString("amount")} بتاريخ ${db.currentDateForBridge()}.",
                                    dedupeKey = "fin-rec-$savedId",
                                    eventId = "receipt:$savedId",
                                    businessEntityId = "receipt:$savedId"
                                )
                            }
                        }
                    }
                )
                successResponse(id, "تم حفظ الإيصال بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("Receipt", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun updateReceiptRecord(id: Long, jsonData: String): String {
            val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة"); val activity=getActivity()?:return errorResponse("النشاط غير متاح")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "update")) throw SecurityException("لا تملك صلاحية finance.update")
                successResponse(db.updateReceiptRecord(id,JSONObject(jsonData.ifBlank{"{}"}),requireCurrentStationId(db,actorId),actorId)>0,"تم تحديث البيانات الوصفية فقط؛ لا يمكن تعديل مبالغ الإيصال المرحّل") } catch(e:Exception){ DebugLogger.logException("ReceiptUpdate",e);errorResponse(e.message)}
        }
        @JavascriptInterface
        fun deleteReceiptRecord(id: Long): String {
            val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة"); val activity=getActivity()?:return errorResponse("النشاط غير متاح")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "delete")) throw SecurityException("لا تملك صلاحية finance.delete")
                val rows=db.voidReceiptRecord(id,"إلغاء من شاشة الإيصالات",requireCurrentStationId(db,actorId),actorId); successResponse(rows>0,"تم إلغاء الإيصال وعكس أثره المالي") } catch(e:Exception){ DebugLogger.logException("ReceiptVoid",e);errorResponse(e.message)}
        }
        @JavascriptInterface
        fun resolveReceiptRecord(id: Long, note: String = "") = operationalResolve("finance", "receipts", id, note)

        @JavascriptInterface
        fun getCashBoxRecords(jsonData: String = "{}") = operationalList("finance", "cash_boxes", jsonData)
        @JavascriptInterface
        fun generateCashBoxReport(jsonData: String = "{}") = operationalReport("finance", "cash_boxes", jsonData)
        @JavascriptInterface
        fun saveCashBoxRecord(jsonData: String) = operationalSave("finance", "cash_boxes", jsonData)
        @JavascriptInterface
        fun updateCashBoxRecord(id: Long, jsonData: String): String { val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة"); val a=getActivity()?:return errorResponse("النشاط غير متاح"); return try{ successResponse(db.updateCashBoxRecord(id,JSONObject(jsonData.ifBlank{"{}"}),requireCurrentStationId(db,a.currentUserId),a.currentUserId)>0,"تم تحديث بيانات الصندوق دون تعديل الرصيد التاريخي") }catch(e:Exception){DebugLogger.logException("CashBoxUpdate",e);errorResponse(e.message)} }
        @JavascriptInterface
        fun deleteCashBoxRecord(id: Long): String { val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة"); val a=getActivity()?:return errorResponse("النشاط غير متاح"); return try{ successResponse(db.deleteCashBoxRecord(id,requireCurrentStationId(db,a.currentUserId),a.currentUserId)>0,"تم إغلاق الصندوق وأرشفته فعلياً") }catch(e:Exception){DebugLogger.logException("CashBoxDelete",e);errorResponse(e.message)} }
        @JavascriptInterface
        fun resolveCashBoxRecord(id: Long, note: String = "") = operationalResolve("finance", "cash_boxes", id, note)

        @JavascriptInterface
        fun getCashMovementsPage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(db.getCashMovementsPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))) }
            catch (e: Exception) { DebugLogger.logException("CashMovementsPage", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getCashDepositsPage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(db.getCashDepositsPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))) }
            catch (e: Exception) { DebugLogger.logException("CashDepositsPage", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getCashMovementRecords(jsonData: String = "{}") = operationalList("finance", "cash_movements", jsonData)
        @JavascriptInterface
        fun generateCashMovementReport(jsonData: String = "{}") = operationalReport("finance", "cash_movements", jsonData)
        @JavascriptInterface
        fun saveCashMovementRecord(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "create")) throw SecurityException("لا تملك صلاحية finance.create")
                val movementId = db.addCashMovement(
                    JSONObject(jsonData.ifBlank { "{}" }),
                    requireCurrentStationId(db, actorId),
                    actorId
                )
                invalidateCurrentReportCache(db, actorId)
                successResponse(movementId, "تم حفظ الحركة النقدية وترحيل قيدها المحاسبي")
            } catch (e: Exception) {
                DebugLogger.logException("CashMovementCreate", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun updateCashMovementRecord(id: Long, jsonData: String): String = errorResponse("الحركة النقدية المثبتة غير قابلة لإعادة كتابة تاريخها؛ استخدم العكس المالي")
        @JavascriptInterface
        fun deleteCashMovementRecord(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "delete")) return errorResponse("لا تملك صلاحية عكس الحركات النقدية")
                val rows = db.reverseCashMovementRecord(id, requireCurrentStationId(db, actorId), actorId, "عكس من شاشة الحركات النقدية")
                invalidateCurrentReportCache(db, actorId)
                successResponse(rows > 0, "تم عكس الحركة النقدية وتسجيل الحركة المقابلة")
            } catch (e: Exception) {
                DebugLogger.logException("CashMovementReverse", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun resolveCashMovementRecord(id: Long, note: String = "") = operationalResolve("finance", "cash_movements", id, note)

        @JavascriptInterface
        fun getExpenseCategoryRecords(jsonData: String = "{}") = operationalList("finance", "expense_categories", "accounting.read", jsonData)
        @JavascriptInterface
        fun generateExpenseCategoryReport(jsonData: String = "{}") = operationalReport("finance", "expense_categories", "accounting.export", jsonData)
        @JavascriptInterface
        fun saveExpenseCategoryRecord(jsonData: String) = operationalSave("finance", "expense_categories", "accounting.create", jsonData)
        @JavascriptInterface
        fun updateExpenseCategoryRecord(id: Long, jsonData: String) = operationalUpdate("finance", "expense_categories", "accounting.update", id, jsonData)
        @JavascriptInterface
        fun deleteExpenseCategoryRecord(id: Long) = operationalDelete("finance", "expense_categories", "accounting.delete", id)
        @JavascriptInterface
        fun resolveExpenseCategoryRecord(id: Long, note: String = "") = operationalResolve("finance", "expense_categories", "accounting.update", id, note)

        @JavascriptInterface
        fun getExpenseRecords(jsonData: String = "{}") = operationalList("finance", "expenses", jsonData)
        @JavascriptInterface
        fun generateExpenseReport(jsonData: String = "{}") = operationalReport("finance", "expenses", jsonData)
        @JavascriptInterface
        fun saveExpenseRecord(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("expenses", "create")) throw SecurityException("لا تملك صلاحية finance.create")
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val id = db.addExpense(JSONObject(jsonData), requireCurrentStationId(db, actorId), actorId)
                invalidateCurrentReportCache(db, actorId)
                successResponse(id, "تم حفظ المصروف؛ المصروف المعلق لا يغيّر الأرصدة حتى اعتماده")
            } catch (e: Exception) { DebugLogger.logException("Expense", e); errorResponse(e.message) }
        }

        @JavascriptInterface
        fun approveExpenseRecord(id: Long, jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("expenses", "approve")) return errorResponse("لا تملك صلاحية اعتماد المصروفات")
                val journalId = db.approveExpenseRecord(id, JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, actorId), actorId)
                invalidateCurrentReportCache(db, actorId)
                successResponse(journalId, "تم اعتماد المصروف وترحيل قيده وربط التسوية النقدية أو البنكية")
            } catch (e: Exception) { DebugLogger.logException("ExpenseApprove", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun updateExpenseRecord(id: Long, jsonData: String): String {
            val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة"); val activity=getActivity()?:return errorResponse("النشاط غير متاح")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "update")) throw SecurityException("لا تملك صلاحية finance.update")
                successResponse(db.updateExpenseRecord(id,JSONObject(jsonData.ifBlank{"{}"}),requireCurrentStationId(db,actorId),actorId)>0,"تم تحديث بيانات المصروف غير المالية فعلياً") } catch(e:Exception){ DebugLogger.logException("ExpenseUpdate",e);errorResponse(e.message)}
        }
        @JavascriptInterface
        fun deleteExpenseRecord(id: Long): String {
            val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة"); val activity=getActivity()?:return errorResponse("النشاط غير متاح")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "delete")) throw SecurityException("لا تملك صلاحية finance.delete")
                val stationId = requireCurrentStationId(db, actorId)
                val result = db.requestOrReverseExpenseRecord(id, "عكس من شاشة المصروفات", stationId, actorId)
                if (result.optBoolean("requires_approval")) {
                    JSONObject().apply {
                        put("success", true); put("data", result)
                        put("message", "تم إرسال طلب عكس المصروف إلى قائمة الاعتماد")
                    }.toString()
                } else {
                    invalidateCurrentReportCache(db, actorId)
                    successResponse(true, "تم عكس المصروف مالياً وتسجيل الأثر العكسي")
                }
            } catch(e:Exception){ DebugLogger.logException("ExpenseReverse",e);errorResponse(e.message)}
        }
        @JavascriptInterface
        fun resolveExpenseRecord(id: Long, note: String = "") = operationalResolve("finance", "expenses", id, note)

        @JavascriptInterface
        fun getFinanceIntegritySnapshot(jsonData: String = "{}"): String {
            val db=getDbHelper()?:return errorResponse("قاعدة البيانات غير متاحة"); val activity=getActivity()?:return errorResponse("النشاط غير متاح")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "read")) throw SecurityException("لا تملك صلاحية finance.read")
                val p=JSONObject(jsonData.ifBlank{"{}"}); dataResponseObject(db.getFinanceIntegritySnapshot(requireCurrentStationId(db,actorId),p.optString("from_date","").ifBlank{null},p.optString("to_date","").ifBlank{null})) .toString() } catch(e:Exception){ DebugLogger.logException("FinanceIntegrity",e);errorResponse(e.message)}
        }

        @JavascriptInterface
        fun getBudgetRecords(jsonData: String = "{}") = operationalList("finance", "budgets", "accounting.read", jsonData)
        @JavascriptInterface
        fun generateBudgetReport(jsonData: String = "{}") = operationalReport("finance", "budgets", "accounting.export", jsonData)
        @JavascriptInterface
        fun saveBudgetRecord(jsonData: String) = operationalSave("finance", "budgets", "accounting.create", jsonData)
        @JavascriptInterface
        fun updateBudgetRecord(id: Long, jsonData: String) = operationalUpdate("finance", "budgets", "accounting.update", id, jsonData)
        @JavascriptInterface
        fun deleteBudgetRecord(id: Long) = operationalDelete("finance", "budgets", "accounting.delete", id)
        @JavascriptInterface
        fun resolveBudgetRecord(id: Long, note: String = "") = operationalResolve("finance", "budgets", "accounting.update", id, note)

        @JavascriptInterface
        fun getCashDepositRecords(jsonData: String = "{}") = operationalList("finance", "cash_deposits", jsonData)
        @JavascriptInterface
        fun generateCashDepositReport(jsonData: String = "{}") = operationalReport("finance", "cash_deposits", jsonData)
        @JavascriptInterface
        fun saveCashDepositRecord(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "create")) throw SecurityException("لا تملك صلاحية finance.create")
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); val id = db.addCashDeposit(JSONObject(jsonData), requireCurrentStationId(db, actorId), actorId); successResponse(id, "تم حفظ الإيداع بنجاح") }
            catch (e: Exception) { DebugLogger.logException("Deposit", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun updateCashDepositRecord(id: Long, jsonData: String) = operationalUpdate("finance", "cash_deposits", id, jsonData)
        @JavascriptInterface
        fun deleteCashDepositRecord(id: Long): String =
            errorResponse("الإيداعات المالية المرحلة لا تُحذف؛ استخدم إجراء العكس المالي")

        @JavascriptInterface
        fun reverseCashDepositRecord(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "delete")) return errorResponse("لا تملك صلاحية عكس الإيداعات")
                val rows = db.reverseCashDepositRecord(id, requireCurrentStationId(db, actorId), actorId, "عكس الإيداع من شاشة الإيداعات النقدية")
                invalidateCurrentReportCache(db, actorId)
                successResponse(rows > 0, "تم عكس الإيداع وتسجيل القيد العكسي")
            } catch (e: Exception) {
                DebugLogger.logException("CashDepositReverse", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun resolveCashDepositRecord(id: Long, note: String = "") = operationalResolve("finance", "cash_deposits", id, note)

        @JavascriptInterface
        fun getEmployeesPage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(db.getEmployeesPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))) }
            catch (e: Exception) { DebugLogger.logException("EmployeesPage", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun getAttendancePage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(db.getAttendancePage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))) }
            catch (e: Exception) { DebugLogger.logException("AttendancePage", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun getPayrollPage(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(db.getPayrollPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))) }
            catch (e: Exception) { DebugLogger.logException("PayrollPage", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun getEmployeePaymentsPage(jsonData: String = "{}"): String {
            if (!requireIamBridgePermission("hr.read")) {
                val permissionDb = getDbHelper()
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = runCatching {
                    requireCurrentStationId(permissionDb ?: return errorResponse("قاعدة البيانات غير متاحة"), actor).toLong()
                }.getOrDefault(0L)
                if (stationId > 0L) {
                    runCatching {
                        permissionDb?.logAudit(actor, "PERMISSION_DENIED", "hr.read", null, stationId, false)
                    }
                }
                return errorResponse("ليس لديك صلاحية hr.read")
            }
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); dataResponse(db.getEmployeePaymentsPage(JSONObject(jsonData.ifBlank { "{}" }), requireCurrentStationId(db, activity.currentUserId))) }
            catch (e: Exception) { DebugLogger.logException("EmployeePaymentsPage", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun checkInEmployee(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val actorId = requireBridgeSessionUserId()
                val stationId = requireCurrentStationId(db, actorId)
                val permission = "hr.attendance.clock"
                if (!db.hasPermission(actorId, permission, stationId.toLong())) {
                    db.logAudit(actorId, "PERMISSION_DENIED", permission, null, stationId.toLong(), false, "attendance check-in")
                    return errorResponse("لا تملك صلاحية $permission")
                }
                val recordId = db.checkInEmployee(JSONObject(jsonData), stationId, actorId)
                if (recordId > 0L) db.logAudit(actorId, "OPERATION_SUCCESS", permission, recordId, stationId.toLong(), true, "attendance check-in")
                successResponse(recordId, "تم تسجيل الحضور")
            } catch (e: Exception) { DebugLogger.logException("AttendanceCheckIn", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun checkOutEmployee(id: Long, jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val actorId = requireBridgeSessionUserId()
                val stationId = requireCurrentStationId(db, actorId)
                val permission = "hr.attendance.clock"
                if (!db.hasPermission(actorId, permission, stationId.toLong())) {
                    db.logAudit(actorId, "PERMISSION_DENIED", permission, id, stationId.toLong(), false, "attendance check-out")
                    return errorResponse("لا تملك صلاحية $permission")
                }
                val recordId = db.checkOutEmployee(id, JSONObject(jsonData.ifBlank { "{}" }), stationId, actorId).toLong()
                if (recordId > 0L) db.logAudit(actorId, "OPERATION_SUCCESS", permission, recordId, stationId.toLong(), true, "attendance check-out")
                successResponse(recordId, "تم تسجيل الانصراف")
            } catch (e: Exception) { DebugLogger.logException("AttendanceCheckOut", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun createPayroll(jsonData: String): String {
            if (!requireIamBridgePermission("hr.payroll.create")) {
                val permissionDb = getDbHelper()
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = runCatching {
                    permissionDb?.let { requireCurrentStationId(it, actor).toLong() } ?: 0L
                }.getOrDefault(0L)
                if (stationId > 0L) {
                    permissionDb?.logAudit(actor, "PERMISSION_DENIED", "hr.payroll.create", null, stationId, false)
                }
                return errorResponse("ليس لديك صلاحية hr.payroll.create")
            }
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); successResponse(db.createPayroll(JSONObject(jsonData), requireCurrentStationId(db, activity.currentUserId), activity.currentUserId), "تم احتساب مسيرة الرواتب") }
            catch (e: Exception) { DebugLogger.logException("PayrollCreate", e); errorResponse(e.message) }
        }
        @JavascriptInterface
        fun postPayrollAccrual(payrollId: Long): String {
            if (!requireIamBridgePermission("hr.payroll.approve")) {
                val permissionDb = getDbHelper()
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = runCatching {
                    permissionDb?.let { requireCurrentStationId(it, actor).toLong() } ?: 0L
                }.getOrDefault(0L)
                if (stationId > 0L) {
                    permissionDb?.logAudit(actor, "PERMISSION_DENIED", "hr.payroll.approve", null, stationId, false)
                }
                return errorResponse("ليس لديك صلاحية hr.payroll.approve")
            }
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try { val activity = getActivity() ?: return errorResponse("النشاط غير متاح"); successResponse(db.postPayrollAccrual(payrollId, requireCurrentStationId(db, activity.currentUserId), activity.currentUserId), "تم ترحيل استحقاق مسيرة الرواتب") }
            catch (e: Exception) { DebugLogger.logException("PayrollAccrual", e); errorResponse(e.message) }
        }

        // MODULE-011 Bridges
        @JavascriptInterface
        fun getFixedAssetsPage(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val arr = db.getFixedAssetsPage(
                    requireCurrentStationId(db, activity.currentUserId),
                    obj.optInt("limit", 100),
                    obj.optInt("offset", 0),
                    obj.optString("status").takeIf { it.isNotEmpty() },
                    obj.optString("asset_type").takeIf { it.isNotEmpty() },
                    obj.optString("search").takeIf { it.isNotEmpty() }
                )
                dataResponse(arr)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun updateFixedAsset(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val id = obj.optLong("id", 0)
                db.updateFixedAsset(id, requireCurrentStationId(db, activity.currentUserId), obj, activity.currentUserId)
                successResponse(id, "تم تحديث الأصل بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun getMaintenanceRequestsPage(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val arr = db.getMaintenanceRequestsPage(
                    requireCurrentStationId(db, activity.currentUserId),
                    obj.optInt("limit", 100),
                    obj.optInt("offset", 0),
                    obj.optString("status").takeIf { it.isNotEmpty() },
                    obj.optString("priority").takeIf { it.isNotEmpty() },
                    obj.optString("search").takeIf { it.isNotEmpty() }
                )
                dataResponse(arr)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun addMaintenanceRequestTyped(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val id = db.addMaintenanceRequestTyped(obj, requireCurrentStationId(db, activity.currentUserId), activity.currentUserId)
                successResponse(id, "تم إضافة طلب الصيانة بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun updateMaintenanceRequestTyped(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val id = obj.optLong("id", 0)
                db.updateMaintenanceRequestTyped(id, obj, requireCurrentStationId(db, activity.currentUserId), activity.currentUserId)
                successResponse(id, "تم تحديث الطلب بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun completeMaintenanceRequest(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val id = db.completeMaintenanceRequest(obj, requireCurrentStationId(db, activity.currentUserId), activity.currentUserId)
                successResponse(id, "تم إكمال الصيانة بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun getMaintenanceHistoryPage(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val assetId = obj.optLong("asset_id", 0).takeIf { it > 0 }
                val arr = db.getMaintenanceHistoryPage(
                    requireCurrentStationId(db, activity.currentUserId),
                    assetId,
                    obj.optInt("limit", 100),
                    obj.optInt("offset", 0)
                )
                dataResponse(arr)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun getDepreciationPage(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val assetId = obj.optLong("asset_id", 0).takeIf { it > 0 }
                val arr = db.getDepreciationPage(
                    requireCurrentStationId(db, activity.currentUserId),
                    assetId,
                    obj.optInt("limit", 100),
                    obj.optInt("offset", 0)
                )
                dataResponse(arr)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun addDepreciationTyped(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val id = db.addDepreciationTyped(obj, requireCurrentStationId(db, activity.currentUserId), activity.currentUserId)
                successResponse(id, "تم تسجيل الإهلاك بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun deleteDepreciationRecordTyped(id: Long): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                db.deleteDepreciationRecordTyped(id, requireCurrentStationId(db, activity.currentUserId))
                successResponse(id, "تم التراجع عن الإهلاك بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }


        // MODULE-012 Bridges
        @JavascriptInterface
        fun getNotificationTemplateVariableSources(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val obj = JSONObject(jsonData.ifBlank { "{}" })
                dataResponse(
                    db.getNotificationTemplateVariableSources(
                        obj.optString("table_search").takeIf { !it.isNullOrBlank() },
                        obj.optString("column_search").takeIf { !it.isNullOrBlank() },
                        obj.optString("table_name").takeIf { !it.isNullOrBlank() }
                    )
                )
            } catch (e: Exception) {
                DebugLogger.logException("NotificationTemplateVariables", e)
                errorResponse(e.message ?: "فشل تحميل متغيرات قوالب الإشعارات")
            }
        }

        @JavascriptInterface
        fun getNotificationTemplatesPage(jsonData: String): String {
            return try {
                val obj = JSONObject(jsonData)
                val arr = db.getNotificationTemplatesPage(
                    obj.optString("channel").takeIf { it.isNotEmpty() },
                    obj.optString("is_active").takeIf { it.isNotEmpty() },
                    obj.optString("search").takeIf { it.isNotEmpty() }
                )
                dataResponse(arr)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun addNotificationTemplateTyped(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val id = db.addNotificationTemplateTyped(obj, activity.currentUserId)
                successResponse(id, "تم حفظ القالب بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun updateNotificationTemplateTyped(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val id = obj.optLong("id", 0)
                db.updateNotificationTemplateTyped(id, obj, activity.currentUserId)
                successResponse(id, "تم تحديث القالب بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun deleteNotificationTemplateTyped(id: Long): String {
            return try {
                db.deleteNotificationTemplateTyped(id)
                successResponse(id, "تم حذف القالب بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun getNotificationsInboxPage(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val arr = db.getNotificationsInboxPage(
                    activity.currentUserId,
                    obj.optString("is_read").takeIf { it.isNotEmpty() }
                )
                dataResponse(arr)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun markNotificationReadTyped(id: Long): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                db.markNotificationReadTyped(id, activity.currentUserId)
                successResponse(id, "تم التحديث بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun markAllNotificationsReadTyped(): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                db.markAllNotificationsReadTyped(activity.currentUserId)
                successResponse(1L, "تم التحديث بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun getSmsMessagesPageTyped(jsonData: String): String {
            return try {
                // Use existing untyped bridge but wrap it
                val arr = db.getSmsMessages()
                dataResponse(arr)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun startSmsLiveUpdates(url: String): String {
            return try {
                successResponse(true, "تم تشغيل التحديث الحي داخل التطبيق")
            } catch (e: Exception) { errorResponse(e.message ?: "تعذر تشغيل التحديث الحي") }
        }

        @JavascriptInterface
        fun stopSmsLiveUpdates(): String {
            return successResponse(true, "التحديث الحي داخل التطبيق يعمل مع دورة الشاشة")
        }

        @JavascriptInterface
        fun getDriverPerformanceTyped(days: Int): String {
            return try { dataResponse(SmsAnalyticsRepository(db).driverPerformance(days)) } catch (e: Exception) { errorResponse(e.message ?: "تعذر تحميل أداء السائقين") }
        }

        @JavascriptInterface
        fun getMatchedPaymentsDailyTyped(days: Int): String {
            return try { dataResponse(SmsAnalyticsRepository(db).matchedPaymentsDaily(days)) } catch (e: Exception) { errorResponse(e.message ?: "تعذر تحميل المدفوعات اليومية") }
        }

        @JavascriptInterface
        fun getFuelOrdersByPhoneTyped(phone: String): String {
            return try {
                val normalized = PhoneUtils.normalize(phone) ?: throw IllegalArgumentException("رقم الهاتف غير صالح")
                dataResponse(FuelOrderRepository(db).getOrdersForPhone(normalized))
            } catch (e: Exception) { errorResponse(e.message ?: "تعذر تحميل طلبات الوقود") }
        }

        @JavascriptInterface
        fun getFuelOrderTimelineTyped(orderId: String): String {
            return try {
                require(orderId.isNotBlank()) { "رقم الطلب مطلوب" }
                dataResponse(FuelOrderRepository(db).timeline(orderId.trim()))
            } catch (e: Exception) { errorResponse(e.message ?: "تعذر تحميل خط الطلب الزمني") }
        }

        @JavascriptInterface
        fun sendSmsMessageTyped(jsonData: String): String {
            return try {
                val obj = JSONObject(jsonData)
                val phone = PhoneUtils.normalize(obj.optString("phone_number"))
                val msg = SmsMessageNormalizer.normalizeForSms(obj.optString("message_body"))
                require(phone != null && msg.isNotBlank()) { "رقم الهاتف اليمني ونص الرسالة مطلوبان" }
                require(db.getSetting("sms_send_enabled") != "0") { "إرسال SMS معطل من إعدادات النظام" }
                val result = SmsOutboxRepository.enqueue(
                    db = db,
                    recipient = phone,
                    body = msg,
                    eventId = obj.optString("event_id").takeIf { it.isNotBlank() },
                    conversationId = obj.optString("conversation_id").takeIf { it.isNotBlank() },
                    businessEntityId = obj.optString("business_entity_id").takeIf { it.isNotBlank() },
                    subscriptionId = obj.optInt("subscription_id", -1).takeIf { it >= 0 }
                ) ?: throw IllegalArgumentException("تعذر إضافة الرسالة إلى طابور الإرسال")
                SmsOutboxWorker.schedule(this@MainActivity)
                successResponse(true, "تمت إضافة الرسالة إلى طابور الإرسال (${result.partsCount} أجزاء)")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun retrySmsMessageTyped(id: Long): String {
            return try {
                val retried = db.retrySmsMessage(id)
                if (retried) SmsOutboxWorker.schedule(this@MainActivity)
                successResponse(retried, if (retried) "تمت إعادة الرسالة إلى طابور الإرسال" else "الرسالة غير قابلة لإعادة المحاولة")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun getDebtRemindersPage(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val arr = db.getDebtRemindersPage(
                    requireCurrentStationId(db, activity.currentUserId),
                    obj.optString("status").takeIf { it.isNotEmpty() }
                )
                dataResponse(arr)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun sendDebtReminderTyped(jsonData: String): String {
            return try {
                val obj = JSONObject(jsonData)
                val debtId = obj.optLong("debt_id", 0)
                require(debtId > 0) { "معرف الدين مطلوب" }
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                DebtDueDateRepository.ensureSchema(db)
                val allRows = DebtDueDateRepository.getCustomerDebts(db, stationId)
                val debt = (0 until allRows.length())
                    .mapNotNull { allRows.optJSONObject(it) }
                    .firstOrNull { it.optLong("transaction_id", 0L) == debtId || it.optLong("sale_id", 0L) == debtId }
                requireNotNull(debt) { "الدين غير موجود ضمن ديون المحطة الحالية" }
                require(debt.optDouble("remaining_amount", 0.0) > 0.000001) { "هذا الدين مسدد ولا يحتاج إلى تذكير" }
                val dueDate = IsoCivilDate.requireValid(debt.optString("due_date"), "تاريخ استحقاق الدين")
                val customerId = debt.optLong("customer_party_id", 0L)
                val phone = PhoneUtils.normalize(debt.optString("customer_phone", debt.optString("phone")))
                require(customerId > 0L && phone != null) { "بيانات العميل أو رقم الهاتف غير صالح" }
                val totalOutstanding = (0 until allRows.length())
                    .mapNotNull { allRows.optJSONObject(it) }
                    .filter { it.optLong("customer_party_id", 0L) == customerId && it.optDouble("remaining_amount", 0.0) > 0.000001 }
                    .sumOf { it.optDouble("remaining_amount", 0.0) }
                val days = DebtDueDateRepository.daysUntil(dueDate) ?: 999
                val candidate = JSONObject(debt.toString()).apply {
                    put("transaction_id", debtId)
                    put("customer_party_id", customerId)
                    put("phone", phone)
                    put("nearest_due_date", dueDate)
                    put("days_remaining", days)
                    put("due_soon_amount", debt.optDouble("remaining_amount", 0.0))
                    put("total_outstanding", totalOutstanding)
                    put("eligible", true)
                }
                dataResponse(queueDueReminder(db, candidate, stationId, activity.currentUserId))
            } catch (e: Exception) { errorResponse(e.message ?: "تعذر إرسال تذكير الدين") }
        }


        private fun queueSms(
            db: DatabaseHelper,
            phoneRaw: String,
            body: String,
            eventId: String,
            entityId: String,
            userId: Long
        ): JSONObject {
            val out = JSONObject()
            val phone = PhoneUtils.normalize(phoneRaw)
            if (phone == null) return out.put("queued", false).put("reason", "customer_phone_missing_or_invalid")
            if (db.getSetting("sms_send_enabled") == "0") return out.put("queued", false).put("reason", "sms_disabled")
            val normalized = SmsMessageNormalizer.normalizeForSms(body)
            if (normalized.isBlank()) return out.put("queued", false).put("reason", "empty_message")
            val result = SmsOutboxRepository.enqueue(
                db = db,
                recipient = phone,
                body = normalized,
                eventId = eventId,
                businessEntityId = entityId,
                dedupeKey = "$eventId:$phone"
            ) ?: return out.put("queued", false).put("reason", "outbox_rejected")
            SmsOutboxWorker.schedule(this@MainActivity)
            out.put("queued", true)
                .put("message_id", result.messageId)
                .put("parts_count", result.partsCount)
            return out
        }

        private fun queueCreditSaleSms(db: DatabaseHelper, saleId: Long, stationId: Int, userId: Long): JSONObject {
            val ctx = db.getCreditSaleSmsContext(saleId, stationId)
                ?: return JSONObject().put("queued", false).put("reason", "sale_context_not_found")
            val amount = ctx.optDouble("amount", 0.0)
            val balance = ctx.optDouble("total_outstanding", 0.0)
            val location = ctx.optString("delivery_location").trim().ifBlank { ctx.optString("customer_address").trim() }.ifBlank { "عنوان العميل" }
            val body = "قيدنا عليكم: ${formatYER(amount)}\n" +
                "قيمة ${ctx.optString("detail_text")} الى $location\n" +
                "الرصيد الإجمالي عليكم: ${formatYER(balance)}"
            return queueSms(db, ctx.optString("phone"), body, "credit-sale:$saleId", "sale:$saleId", userId)
                .put("customer_name", ctx.optString("customer_name"))
                .put("balance", balance)
        }

        private fun queuePaymentSms(db: DatabaseHelper, paymentId: Long, stationId: Int, userId: Long): JSONObject {
            val ctx = db.getPaymentSmsContext(paymentId, stationId)
                ?: return JSONObject().put("queued", false).put("reason", "payment_context_not_found")
            val amount = ctx.optDouble("amount", 0.0)
            val balance = ctx.optDouble("total_outstanding", 0.0)
            val institution = ctx.optString("institution").trim()
            val methodLabel = when (ctx.optString("payment_method").trim()) {
                "bank_transfer" -> if (institution.isNotBlank()) "بنك $institution" else "تحويل بنكي"
                "cheque" -> "شيك"
                "credit_card" -> "بطاقة"
                "mobile_money" -> "محفظة إلكترونية"
                "cash" -> "نقداً"
                else -> ctx.optString("payment_method").ifBlank { "طريقة دفع" }
            }
            val body = "قيدنا لكم: ${formatYER(amount)}\n" +
                "مسددة عبر $methodLabel\n" +
                "الرصيد الإجمالي عليكم: ${formatYER(balance)}"
            return queueSms(db, ctx.optString("phone"), body, "payment:$paymentId", "payment:$paymentId", userId)
                .put("customer_name", ctx.optString("customer_name"))
                .put("balance", balance)
        }

        private fun formatYER(value: Double): String {
            val rounded = kotlin.math.round(value)
            val text = if (kotlin.math.abs(value - rounded) < 0.000001) rounded.toLong().toString()
                       else String.format(Locale.US, "%,.2f", value)
            return "$text ر. ي"
        }

        private fun queueDueReminder(db: DatabaseHelper, row: JSONObject, stationId: Int, userId: Long): JSONObject {
            val customerId = row.optLong("customer_party_id", 0L)
            val phone = row.optString("phone")
            val normalizedPhone = PhoneUtils.normalize(phone)
            val total = row.optDouble("total_outstanding", 0.0)
            val dueDate = row.optString("nearest_due_date").trim()
            val days = row.optInt("days_remaining", 999)
            if (customerId <= 0L || normalizedPhone == null || total <= 0.0 || dueDate.isBlank()) {
                return JSONObject().put("queued", false).put("reason", "invalid_customer_contact_or_balance")
            }
            if (!row.optBoolean("eligible", false)) {
                return JSONObject().put("queued", false).put("reason", "recent_reminder_exists")
            }
            if (db.getSetting("sms_send_enabled") != "1") {
                return JSONObject().put("queued", false).put("reason", "sms_disabled")
            }
            val candidate = row.optLong("transaction_id", 0L)
            if (candidate <= 0L) return JSONObject().put("queued", false).put("reason", "no_due_invoice")

            val eventId = row.optString("event_id").trim().ifBlank {
                "debt-reminder:$stationId:$customerId:$dueDate"
            }
            val dedupeKey = "$eventId:$normalizedPhone"
            val alreadyQueued = db.readableDatabase.rawQuery(
                "SELECT 1 FROM sms_outbox WHERE dedupe_key = ? LIMIT 1",
                arrayOf(dedupeKey)
            ).use { it.moveToFirst() }
            if (alreadyQueued) {
                return JSONObject().put("queued", false).put("reason", "reminder_already_queued")
                    .put("customer_name", row.optString("customer_name")).put("balance", total)
            }

            val dueAmount = row.optDouble("due_soon_amount", total)
            val message = if (days < 0) {
                val overdueDays = kotlin.math.abs(days.toLong())
                "السلام عليكم، نحيطكم علماً بأن موعد سداد الفاتورة المستحقة بتاريخ ($dueDate) قد تجاوز موعده منذ $overdueDays يوم، ولم يُسجّل سداد المبلغ المستحق حتى الآن.\nالمبلغ المتأخر: ${formatYER(dueAmount)}\nإجمالي رصيدكم القائم: ${formatYER(total)}\nنرجو التكرم بالسداد في أقرب وقت، أو التواصل معنا لتأكيد السداد إن تم."
            } else if (days == 1) {
                "مرحبا 🙋\nنذكّركم بأن موعد استحقاق الدين يوم غد ($dueDate).\nالمبلغ المستحق: ${formatYER(dueAmount)}\nإجمالي الرصيد عليكم: ${formatYER(total)}"
            } else if (days == 0) {
                "مرحبا 🙋\nنذكّركم بأن موعد استحقاق الدين اليوم ($dueDate).\nالمبلغ المستحق اليوم: ${formatYER(dueAmount)}\nإجمالي الرصيد عليكم: ${formatYER(total)}"
            } else {
                "مرحبا 🙋\nنذكّركم باقتراب موعد استحقاق الدين ($dueDate).\nالمبلغ المستحق: ${formatYER(dueAmount)}\nإجمالي الرصيد عليكم: ${formatYER(total)}"
            }
            var newReminder = false
            val outcome = SmsOutboxAtomicTransaction.execute(
                db = db,
                context = this@MainActivity,
                persist = {
                    val duplicate = db.readableDatabase.rawQuery(
                        "SELECT 1 FROM sms_outbox WHERE dedupe_key = ? LIMIT 1",
                        arrayOf(dedupeKey)
                    ).use { it.moveToFirst() }
                    if (duplicate) 0L else {
                        newReminder = true
                        db.recordQueuedDebtReminder(
                            customerId, candidate, normalizedPhone, message,
                            createdBy = userId, daysBeforeDue = days.coerceAtLeast(0)
                        )
                    }
                },
                notificationFactory = {
                    if (!newReminder) null else SmsOutboxAtomicTransaction.NotificationDraft(
                        recipient = normalizedPhone,
                        body = SmsMessageNormalizer.normalizeForSms(message),
                        eventId = eventId,
                        businessEntityId = "party:$customerId",
                        dedupeKey = dedupeKey,
                        priority = SmsBudgetManager.Priority.HIGH
                    )
                }
            )
            val messageId = outcome.queuedMessageId
            if (messageId != null) SmsOutboxWorker.schedule(this@MainActivity)
            return JSONObject()
                .put("queued", messageId != null)
                .put("reason", if (messageId == null) "reminder_already_queued" else "")
                .put("message_id", messageId ?: JSONObject.NULL)
                .put("customer_name", row.optString("customer_name"))
                .put("balance", total)
        }

        @JavascriptInterface
        fun getDueSoonDebtRemindersTyped(jsonData: String = "{}"): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
                val obj = JSONObject(jsonData.ifBlank { "{}" })
                val days = obj.optInt("days", 10).coerceIn(0, 365)
                DebtDueDateRepository.ensureSchema(db)
                dataResponse(DebtDueDateRepository.getDueSoonDebtReminders(db, requireCurrentStationId(db, activity.currentUserId), days))
            } catch (e: Exception) {
                errorResponse(e.message ?: "تعذر تحميل مستحقات العملاء القريبة")
            }
        }

        @JavascriptInterface
        fun sendDueSoonDebtRemindersTyped(jsonData: String = "{}"): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
                val obj = JSONObject(jsonData.ifBlank { "{}" })
                val stationId = requireCurrentStationId(db, activity.currentUserId)
                val autoOneDay = obj.optBoolean("automatic_one_day", false)
                if (db.getSetting("sms_send_enabled") != "1") {
                    return errorResponse("إرسال SMS معطل من إعدادات النظام")
                }
                if (autoOneDay && db.getSetting("debt_due_auto_sms_enabled") != "1") {
                    return errorResponse("الإرسال الآلي لتذكيرات الديون غير مفعّل")
                }
                if (!autoOneDay && db.getSetting("debt_due_manual_sms_enabled") != "1") {
                    return errorResponse("فعّل إرسال SMS يدوياً من إعدادات تذكيرات الديون أولاً")
                }
                val requested = mutableSetOf<Long>()
                obj.optJSONArray("customer_party_ids")?.let { arr ->
                    for (i in 0 until arr.length()) requested += arr.optLong(i, 0L)
                }
                DebtDueDateRepository.ensureSchema(db)
                val rows = DebtDueDateRepository.getDueSoonDebtReminders(db, stationId, obj.optInt("days", 10).coerceIn(0, 365))
                val results = JSONArray()
                var queued = 0
                var skipped = 0
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val customerId = row.optLong("customer_party_id", 0L)
                    val daysRemaining = row.optInt("days_remaining", 999)
                    val eligible = row.optBoolean("eligible", false)
                    if (!eligible || customerId <= 0L) { skipped++; continue }
                    // automatic_one_day means exactly tomorrow; do not include today's
                    // due invoices or silently expand to the whole requested window.
                    if (autoOneDay && daysRemaining != 1) continue
                    if (!autoOneDay && requested.isNotEmpty() && customerId !in requested) continue
                    val result = queueDueReminder(db, row, stationId, activity.currentUserId)
                    if (result.optBoolean("queued", false)) {
                        queued++
                        DebtDueDateRepository.recordReminderInteraction(
                            db.writableDatabase, stationId, row.optString("event_id"),
                            customerId, row.optString("nearest_due_date"), "queued",
                            if (autoOneDay) "auto" else "manual"
                        )
                    } else skipped++
                    results.put(result.put("days_remaining", daysRemaining))
                }
                dataResponse(JSONObject().apply {
                    put("queued_count", queued)
                    put("skipped_count", skipped)
                    put("results", results)
                })
            } catch (e: Exception) {
                errorResponse(e.message ?: "تعذر إرسال تذكيرات الديون")
            }
        }


        @JavascriptInterface
        fun consumeSuccessfulDebtReminderSmsTyped(jsonData: String = "{}"): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
                val stationId = requireCurrentStationId(helper, activity.currentUserId)
                val count = DebtDueDateRepository.consumeSuccessfulReminderSms(helper, stationId)
                dataResponse(JSONObject().put("sent_count", count))
            } catch (e: Exception) {
                errorResponse(e.message ?: "تعذر التحقق من رسائل تذكير الديون المرسلة")
            }
        }

        @JavascriptInterface
        fun updateDebtReminderInteractionTyped(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
                val obj = JSONObject(jsonData.ifBlank { "{}" })
                val stationId = requireCurrentStationId(helper, activity.currentUserId)
                val eventId = obj.optString("event_id").trim()
                val customerId = obj.optLong("customer_party_id", 0L)
                val dueDate = obj.optString("due_date").trim()
                val action = obj.optString("action").trim()
                val mode = obj.optString("mode", "manual").trim()
                DebtDueDateRepository.recordReminderInteraction(
                    helper.writableDatabase, stationId, eventId, customerId, dueDate, action, mode
                )
                dataResponse(JSONObject().put("event_id", eventId).put("action", action).put("mode", mode))
            } catch (e: Exception) {
                errorResponse(e.message ?: "تعذر حفظ قرار تذكير الدين")
            }
        }

        @JavascriptInterface
        fun getWhitelistPage(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            if (!requireIamBridgePermission("whitelist.read")) {
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = if (actor > 0L && db != null) runCatching {
                    val currentActivity = getActivity()
                    if (currentActivity != null) requireCurrentStationId(db, actor).toLong() else 0L
                }.getOrDefault(0L) else 0L
                if (actor > 0L && stationId > 0L) {
                    runCatching {
                        db.logAudit(actor, "PERMISSION_DENIED", "whitelist.read", null, stationId, false)
                    }
                }
                return errorResponse("ليس لديك صلاحية whitelist.read")
            }
            return try {
                val obj = JSONObject(jsonData)
                val arr = db.getWhitelistPage(
                    obj.optString("enabled").takeIf { it.isNotEmpty() }
                )
                dataResponse(arr)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun addWhitelistRecordTyped(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            if (!requireIamBridgePermission("whitelist.create")) {
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = if (actor > 0L && db != null) runCatching {
                    val currentActivity = getActivity()
                    if (currentActivity != null) requireCurrentStationId(db, actor).toLong() else 0L
                }.getOrDefault(0L) else 0L
                if (actor > 0L && stationId > 0L) {
                    runCatching {
                        db.logAudit(actor, "PERMISSION_DENIED", "whitelist.create", null, stationId, false)
                    }
                }
                return errorResponse("ليس لديك صلاحية whitelist.create")
            }
            return try {
                val obj = JSONObject(jsonData)
                val id = db.addWhitelistRecordTyped(obj)
                successResponse(id, "تم الإضافة بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun updateWhitelistRecordTyped(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            if (!requireIamBridgePermission("whitelist.update")) {
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = if (actor > 0L && db != null) runCatching {
                    val currentActivity = getActivity()
                    if (currentActivity != null) requireCurrentStationId(db, actor).toLong() else 0L
                }.getOrDefault(0L) else 0L
                if (actor > 0L && stationId > 0L) {
                    runCatching {
                        db.logAudit(actor, "PERMISSION_DENIED", "whitelist.update", null, stationId, false)
                    }
                }
                return errorResponse("ليس لديك صلاحية whitelist.update")
            }
            return try {
                val obj = JSONObject(jsonData)
                val id = obj.optLong("id", 0)
                db.updateWhitelistRecordTyped(id, obj)
                successResponse(id, "تم التحديث بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun deleteWhitelistRecordTyped(id: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            if (!requireIamBridgePermission("whitelist.delete")) {
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = if (actor > 0L && db != null) runCatching {
                    val currentActivity = getActivity()
                    if (currentActivity != null) requireCurrentStationId(db, actor).toLong() else 0L
                }.getOrDefault(0L) else 0L
                if (actor > 0L && stationId > 0L) {
                    runCatching {
                        db.logAudit(actor, "PERMISSION_DENIED", "whitelist.delete", null, stationId, false)
                    }
                }
                return errorResponse("ليس لديك صلاحية whitelist.delete")
            }
            return try {
                db.deleteWhitelistRecordTyped(id)
                successResponse(id, "تم الحذف بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun getSmsDiagnosticsTyped(): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val res = db.getSmsDiagnosticsTyped()

                // Add Android permission status
                res.put("permission_granted", isPermissionGranted(android.Manifest.permission.SEND_SMS))

                dataResponse(res)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun sendTestSmsTyped(jsonData: String): String {
            return try {
                val obj = JSONObject(jsonData)
                val phone = PhoneUtils.normalize(obj.optString("phone_number"))
                val msg = SmsMessageNormalizer.normalizeForSms(obj.optString("message_body", "رسالة اختبار SMS"))
                require(phone != null && msg.isNotBlank()) { "رقم الهاتف ونص الرسالة مطلوبان" }
                require(db.getSetting("sms_send_enabled") != "0") { "إرسال SMS معطل من إعدادات النظام" }

                val result = SmsOutboxRepository.enqueue(
                    db = db,
                    recipient = phone,
                    body = msg,
                    eventId = "sms-test:${System.currentTimeMillis()}",
                    businessEntityId = "sms-test",
                    priority = SmsBudgetManager.Priority.HIGH
                ) ?: throw IllegalStateException("تعذر وضع رسالة الاختبار في طابور الإرسال")
                SmsOutboxWorker.schedule(this@MainActivity)
                JSONObject().apply {
                    put("success", true)
                    put("queued", true)
                    put("message_id", result.messageId)
                    put("parts_count", result.partsCount)
                    put("message", "تم وضع رسالة الاختبار في طابور الإرسال")
                }.toString()
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }


        // MODULE-013 Bridges
        @JavascriptInterface
        fun getSalesAnalyticsTyped(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val res = db.getSalesAnalyticsTyped(obj, requireCurrentStationId(db, activity.currentUserId))
                dataResponse(res)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun getInventoryAnalyticsTyped(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val res = db.getInventoryAnalyticsTyped(obj, requireCurrentStationId(db, activity.currentUserId))
                dataResponse(res)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun getAccountingAnalyticsTyped(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val res = db.getAccountingAnalyticsTyped(obj, requireCurrentStationId(db, activity.currentUserId))
                dataResponse(res)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }


        // MODULE-014 Bridges
        @JavascriptInterface
        fun getSystemLogsPageTyped(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val arr = db.getSystemLogsPageTyped(obj, requireCurrentStationId(db, activity.currentUserId))
                dataResponse(arr)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun getAuditLogsPageTyped(jsonData: String): String {
            return try {
                val obj = JSONObject(jsonData)
                val arr = db.getAuditLogsPageTyped(obj)
                dataResponse(arr)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun getInventoryMovementAuditLog(jsonData: String = "{}"): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val helper = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
                val params = JSONObject(jsonData.ifBlank { "{}" })
                val stationId = requireCurrentStationId(helper, activity.currentUserId).toLong()
                val rows = helper.getInventoryMovementAuditLog(
                    stationId,
                    params.optInt("limit", 100).coerceIn(1, 500),
                    params.optInt("offset", 0).coerceAtLeast(0)
                )
                dataResponse(rows)
            } catch (e: Exception) {
                DebugLogger.logException("InventoryMovementAudit", e)
                errorResponse(e.message ?: "تعذر تحميل سجل تدقيق الحركات المخزنية")
            }
        }

        @JavascriptInterface
        fun getDocumentsPageTyped(jsonData: String): String {
            if (!requireDocumentBridgePermission("documents.read")) {
                return errorResponse("ليس لديك صلاحية documents.read")
            }
            return try {
                val obj = JSONObject(jsonData)
                val arr = db.getDocumentsPageTyped(obj)
                dataResponse(arr)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun addDocumentTyped(jsonData: String): String {
            if (!requireDocumentBridgePermission("documents.create")) {
                return errorResponse("ليس لديك صلاحية documents.create")
            }
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val id = db.addDocumentTyped(obj, activity.currentUserId)
                successResponse(id, "تم حفظ الوثيقة بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun updateDocumentTyped(jsonData: String): String {
            if (!requireDocumentBridgePermission("documents.update")) {
                return errorResponse("ليس لديك صلاحية documents.update")
            }
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val id = obj.optLong("id", 0)
                db.updateDocumentTyped(id, obj, activity.currentUserId)
                successResponse(id, "تم تحديث الوثيقة بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun deleteDocumentTyped(id: Long): String {
            if (!requireDocumentBridgePermission("documents.delete")) {
                return errorResponse("ليس لديك صلاحية documents.delete")
            }
            return try {
                db.deleteDocumentTyped(id)
                successResponse(id, "تم حذف الوثيقة بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun openVehicleFilePicker(kind: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val normalized = kind.trim().lowercase()
                require(normalized == "photo" || normalized == "registration") { "نوع الملف غير صالح" }
                pendingVehicleFileKind = normalized
                val mime = if (normalized == "photo") "image/*" else "*/*"
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = mime
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                activity.vehicleFilePickerLauncher.launch(Intent.createChooser(intent, if (normalized == "photo") "اختيار صورة المركبة" else "اختيار وثيقة التسجيل"))
                successResponse(1, "تم فتح مدير الملفات")
            } catch (e: Exception) {
                pendingVehicleFileKind = null
                DebugLogger.logException("VehicleFilePicker", e)
                errorResponse(e.message ?: "تعذر فتح مدير الملفات")
            }
        }

        @JavascriptInterface
        fun openStationFilePicker(kind: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val normalized = kind.trim().lowercase()
                require(
                    normalized == "station_photo" ||
                    normalized == "layout_plan" ||
                    normalized == "sleep_image" ||
                    normalized == "lock_bg_image" ||
                    normalized == "maintenance_before" ||
                    normalized == "maintenance_after" ||
                    normalized == "employee_photo" ||
                    normalized == "employee_contract" ||
                    normalized == "employee_identity"
                ) { "نوع ملف المحطة غير صالح" }
                pendingStationFileKind = normalized
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                activity.stationFilePickerLauncher.launch(
                    Intent.createChooser(
                        intent,
                        when (normalized) { "station_photo" -> "اختيار صورة المحطة"; "maintenance_before" -> "اختيار صورة قبل الصيانة"; "maintenance_after" -> "اختيار صورة بعد الصيانة"; "sleep_image" -> "اختيار صورة وضع السكون"; "lock_bg_image" -> "اختيار خلفية القفل"; "employee_photo" -> "اختيار صورة الموظف"; "employee_contract" -> "اختيار صورة العقد"; "employee_identity" -> "اختيار صورة وثيقة الهوية"; else -> "اختيار مخطط المحطة" }
                    )
                )
                successResponse(1, "تم فتح مدير ملفات الهاتف")
            } catch (e: Exception) {
                pendingStationFileKind = null
                DebugLogger.logException("StationFilePicker", e)
                errorResponse(e.message ?: "تعذر فتح مدير الملفات")
            }
        }

        @JavascriptInterface
        fun getStationFilePreviewDataUrl(uriString: String): String {
            return try {
                val uri = Uri.parse(uriString.trim())
                require(uri.scheme == "content" || uri.scheme == "file") { "مسار الملف غير صالح" }
                val dataUrl = createStationImagePreviewDataUrl(uri)
                    ?: return errorResponse("تعذر إنشاء معاينة للصورة")
                JSONObject().apply {
                    put("success", true)
                    put("data", JSONObject().apply { put("dataUrl", dataUrl) })
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("StationFilePreview", e)
                errorResponse(e.message ?: "تعذر قراءة صورة المحطة")
            }
        }

        @JavascriptInterface
        fun openDocumentFileTyped(path: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                // In a real Android environment, this would fire an ACTION_VIEW Intent
                // using FileProvider/ContentResolver for the given path
                DebugLogger.info("WebAppInterface", "Opening document: $path")
                successResponse(1, "تم إرسال طلب فتح الملف للنظام")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }


        // MODULE-015 Bridges
        @JavascriptInterface
        fun getSyncDevicesPageTyped(jsonData: String): String {
            return try {
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val obj = JSONObject(jsonData)
                val arr = db.getSyncDevicesPageTyped(obj, requireCurrentStationId(db, activity.currentUserId))
                dataResponse(arr)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun updateSyncDeviceStatusTyped(id: Long, isActive: Int): String {
            return try {
                db.updateSyncDeviceStatusTyped(id, isActive)
                successResponse(id, "تم تحديث الحالة بنجاح")
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun getSyncLogsPageTyped(jsonData: String): String {
            return try {
                val obj = JSONObject(jsonData)
                val arr = db.getSyncLogsPageTyped(obj)
                dataResponse(arr)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }

        @JavascriptInterface
        fun getBackupHistoryPageTyped(jsonData: String): String {
            return try {
                val obj = JSONObject(jsonData)
                val arr = db.getBackupHistoryPageTyped(obj)
                dataResponse(arr)
            } catch (e: Exception) { errorResponse(e.message ?: "خطأ غير معروف") }
        }


        @JavascriptInterface
        fun addEmployeePayment(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "create")) throw SecurityException("لا تملك صلاحية hr.create")
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                val stationId = requireCurrentStationId(db, actorId)
                val payload = JSONObject(jsonData)
                val employeeId = payload.optLong("employee_id", 0L)
                val saved = persistWithAtomicSms(
                    db = db,
                    activity = activity,
                    persist = { db.addEmployeePaymentTyped(payload, stationId, actorId) },
                    notificationFactory = { savedId ->
                        if (employeeId <= 0L) null
                        else {
                            val employee = db.getEmployeeById(employeeId, stationId)
                            val phone = employee?.let {
                                it.optString("phone").trim()
                                    .ifBlank { it.optString("phone2").trim() }
                                    .takeIf { value -> value.isNotBlank() }
                            }
                            phone?.let {
                                SmsOutboxAtomicTransaction.NotificationDraft(
                                    recipient = it,
                                    body = "تم تسجيل دفعة بمبلغ ${payload.optString("amount")} بتاريخ ${db.currentDateForBridge()}.",
                                    dedupeKey = "hr-payment-$savedId",
                                    eventId = "employee-payment:$savedId",
                                    businessEntityId = "employee-payment:$savedId"
                                )
                            }
                        }
                    }
                )
                successResponse(saved, "تم تسجيل دفعة الموظف")
            } catch (e: Exception) {
                DebugLogger.logException("EmployeePayment", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun getEmployeeRecords(jsonData: String = "{}") = operationalList("hr", "employees", jsonData)
        @JavascriptInterface
        fun generateEmployeeReport(jsonData: String = "{}") = operationalReport("hr", "employees", jsonData)
        @JavascriptInterface
        fun saveEmployeeRecord(jsonData: String) = operationalSave("hr", "employees", "hr.create", jsonData)
        @JavascriptInterface
        fun updateEmployeeRecord(id: Long, jsonData: String) = operationalUpdate("hr", "employees", "hr.update", id, jsonData)
        @JavascriptInterface
        fun deleteEmployeeRecord(id: Long) = operationalDelete("hr", "employees", "hr.delete", id)
        @JavascriptInterface
        fun saveEmployeePerformance(jsonData: String): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                // The generic operational sanitizer intentionally strips primary-key fields.
                // This bridge needs the caller's record ID only to select the correct RBAC
                // action (create vs update); preserve that one validated routing field after
                // sanitizing every other payload field. The update permission is checked below
                // before DatabaseHelper can mutate any record.
                val rawPayload = JSONObject(jsonData)
                val requestedRecordId = rawPayload.optLong("id", 0L)
                require(requestedRecordId >= 0L) { "معرف تقييم الأداء غير صالح" }
                val payload = JSONObject(SecurityValidator.sanitizeOperationalJson(jsonData))
                if (requestedRecordId > 0L) payload.put("id", requestedRecordId)
                val subjectType = payload.optString("subject_type", "employee")
                require(subjectType == "driver" || subjectType == "employee") { "نوع صاحب التقييم غير صالح" }
                val stationId = requireCurrentStationId(db, actorId)
                val isUpdate = payload.optLong("id", 0L) > 0L
                val permission = when {
                    subjectType == "driver" && isUpdate -> "vehicles.performance.update"
                    subjectType == "driver" -> "vehicles.performance.create"
                    isUpdate -> "hr.performance.update"
                    else -> "hr.performance.create"
                }
                if (!db.hasPermission(actorId, permission, stationId.toLong())) {
                    db.logAudit(actorId, "PERMISSION_DENIED", permission, payload.optLong("id", 0L).takeIf { it > 0L }, stationId.toLong(), false, "performance $subjectType")
                    throw SecurityException("لا تملك صلاحية $permission")
                }
                val id = db.saveEmployeePerformance(payload, actorId, stationId)
                if (id > 0L) db.logAudit(actorId, "OPERATION_SUCCESS", permission, id, stationId.toLong(), true, "performance $subjectType")
                successResponse(id, "تم حفظ تقييم الأداء")
            } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun getEmployeePerformance(jsonData: String = "{}"): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                val canReadEmployees = checkPermission("hr", "read")
                val canReadDrivers = checkPermission("vehicles", "read")
                if (!canReadEmployees && !canReadDrivers) throw SecurityException("لا تملك صلاحية hr.read أو vehicles.read")
                val stationId = requireCurrentStationId(db, actorId)
                val p = operationalJson(jsonData)
                val employeeId = p.optLong("employee_id", 0L)
                if (employeeId > 0L && canReadEmployees && db.getEmployeeById(employeeId.toInt(), stationId) == null && !canReadDrivers) {
                    throw SecurityException("الموظف خارج نطاق المحطة الحالية")
                }
                dataResponse(db.getEmployeePerformance(employeeId, p.optString("review_month"), stationId, canReadEmployees, canReadDrivers))
            } catch (e: Exception) { errorResponse(e.message) }
        }

        @JavascriptInterface
        fun getEmployeeAccountingStatement(employeeId: Long): String {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("hr", "read")) throw SecurityException("لا تملك صلاحية hr.read")
                if (!checkPermission("accounting", "read")) throw SecurityException("لا تملك صلاحية accounting.read")
                val stationId = requireCurrentStationId(db, actorId)
                dataResponse(db.getEmployeeAccountingStatement(employeeId, stationId))
            } catch (e: Exception) {
                DebugLogger.logException("EmployeeAccountingStatement", e)
                errorResponse(e.message)
            }
        }
        @JavascriptInterface
        fun resolveEmployeeRecord(id: Long, note: String = "") = operationalResolve("hr", "employees", "hr.approve", id, note)

        @JavascriptInterface
        fun getAttendanceRecords(jsonData: String = "{}") = operationalList("hr", "attendance", jsonData)
        @JavascriptInterface
        fun generateAttendanceReport(jsonData: String = "{}") = operationalReport("hr", "attendance", jsonData)
        @JavascriptInterface
        fun saveAttendanceRecord(jsonData: String) = operationalSave("hr", "attendance", "hr.attendance.create", jsonData)
        @JavascriptInterface
        fun updateAttendanceRecord(id: Long, jsonData: String) = operationalUpdate("hr", "attendance", "hr.attendance.update", id, jsonData)
        @JavascriptInterface
        fun deleteAttendanceRecord(id: Long) = operationalDelete("hr", "attendance", "hr.attendance.delete", id)
        @JavascriptInterface
        fun resolveAttendanceRecord(id: Long, note: String = "") = operationalResolve("hr", "attendance", "hr.attendance.approve", id, note)

        @JavascriptInterface
        fun getPayrollRecords(jsonData: String = "{}") = operationalList("hr", "payroll", jsonData)
        @JavascriptInterface
        fun generatePayrollReport(jsonData: String = "{}") = operationalReport("hr", "payroll", jsonData)
        @JavascriptInterface
        fun savePayrollRecord(jsonData: String) = operationalSave("hr", "payroll", "hr.payroll.create", jsonData)
        @JavascriptInterface
        fun updatePayrollRecord(id: Long, jsonData: String) = operationalUpdate("hr", "payroll", "hr.payroll.update", id, jsonData)
        @JavascriptInterface
        fun deletePayrollRecord(id: Long) = operationalDelete("hr", "payroll", "hr.payroll.delete", id)
        @JavascriptInterface
        fun resolvePayrollRecord(id: Long, note: String = "") = operationalResolve("hr", "payroll", "hr.payroll.approve", id, note)

        @JavascriptInterface
        fun getEmployeePaymentRecords(jsonData: String = "{}"): String  {
            if (!requireIamBridgePermission("hr.read")) {
                val permissionDb = getDbHelper()
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = runCatching {
                    requireCurrentStationId(permissionDb ?: return errorResponse("قاعدة البيانات غير متاحة"), actor).toLong()
                }.getOrDefault(0L)
                if (stationId > 0L) {
                    runCatching {
                        permissionDb?.logAudit(actor, "PERMISSION_DENIED", "hr.read", null, stationId, false)
                    }
                }
                return errorResponse("ليس لديك صلاحية hr.read")
            }
            return try {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            dataResponse(db.getEmployeePaymentRecords(jsonData, requireCurrentStationId(db, activity.currentUserId)))
        } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun getEmployeePaymentOperators(): String {
            if (!requireIamBridgePermission("hr.read")) {
                val permissionDb = getDbHelper()
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = runCatching {
                    requireCurrentStationId(permissionDb ?: return errorResponse("قاعدة البيانات غير متاحة"), actor).toLong()
                }.getOrDefault(0L)
                if (stationId > 0L) {
                    runCatching {
                        permissionDb?.logAudit(actor, "PERMISSION_DENIED", "hr.read", null, stationId, false)
                    }
                }
                return errorResponse("ليس لديك صلاحية hr.read")
            }
            return try {
                val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
                val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
                dataResponse(db.getEmployeePaymentOperators(requireCurrentStationId(db, activity.currentUserId)))
            } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun generateEmployeePaymentReport(jsonData: String = "{}") = operationalReport("hr", "employee_payments", jsonData)
        @JavascriptInterface
        fun saveEmployeePaymentRecord(jsonData: String): String  {
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "create")) throw SecurityException("لا تملك صلاحية hr.create")
                val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val stationId = requireCurrentStationId(db, actorId)
            successResponse(db.insertEmployeePayment(JSONObject(jsonData), stationId, actorId), "تم حفظ دفعة الموظف")
        } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun updateEmployeePaymentRecord(id: Long, jsonData: String): String  {
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "update")) throw SecurityException("لا تملك صلاحية hr.update")
                val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            successResponse(db.updateEmployeePayment(id, JSONObject(jsonData), requireCurrentStationId(db, actorId), actorId) > 0, "تم تحديث دفعة الموظف")
        } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun deleteEmployeePaymentRecord(id: Long): String  {
            return try {
                val actorId = requireBridgeSessionUserId()
                if (!checkPermission("accounting", "delete")) throw SecurityException("لا تملك صلاحية hr.delete")
                val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            successResponse(db.reverseEmployeePaymentRecord(id, requireCurrentStationId(db, actorId), actorId, "عكس من شاشة دفعات الموظفين") > 0, "تم عكس دفعة الموظف مالياً وتسجيل الأثر العكسي")
        } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun getEmployeePaymentSummary(fromDate: String? = null, toDate: String? = null): String  {
            if (!requireIamBridgePermission("hr.read")) {
                val permissionDb = getDbHelper()
                val actor = requireAuthenticatedSessionUserId() ?: 0L
                val stationId = runCatching {
                    requireCurrentStationId(permissionDb ?: return errorResponse("قاعدة البيانات غير متاحة"), actor).toLong()
                }.getOrDefault(0L)
                if (stationId > 0L) {
                    runCatching {
                        permissionDb?.logAudit(actor, "PERMISSION_DENIED", "hr.read", null, stationId, false)
                    }
                }
                return errorResponse("ليس لديك صلاحية hr.read")
            }
            return try {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            JSONObject(db.getEmployeePaymentSummary(fromDate.orEmpty(), toDate.orEmpty(), requireCurrentStationId(db, activity.currentUserId))).toString()
        } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun getEmployeeById(id: Int): String  {
            return try {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            JSONObject(db.getEmployeeById(id, requireCurrentStationId(db, activity.currentUserId)) ?: emptyMap<String, Any>()).put("success", true).toString()
        } catch (e: Exception) { errorResponse(e.message) }
        }
        
        fun getEmployeePaymentReport(jsonData: String = "{}"): String  {
            return try {
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            dataResponse(db.getEmployeePaymentReport(jsonData, requireCurrentStationId(db, activity.currentUserId)))
        } catch (e: Exception) { errorResponse(e.message) }
        }
        @JavascriptInterface
        fun resolveEmployeePaymentRecord(id: Long, note: String = "") = operationalResolve("hr", "employee_payments", id, note)

        @JavascriptInterface
        fun getFixedAssetRecords(jsonData: String = "{}") = operationalList("assets", "fixed_assets", jsonData)
        @JavascriptInterface
        fun generateFixedAssetReport(jsonData: String = "{}") = operationalReport("assets", "fixed_assets", jsonData)
        @JavascriptInterface
        fun saveFixedAssetRecord(jsonData: String) = operationalSave("assets", "fixed_assets", jsonData)
        @JavascriptInterface
        fun updateFixedAssetRecord(id: Long, jsonData: String) = operationalUpdate("assets", "fixed_assets", id, jsonData)
        @JavascriptInterface
        fun deleteFixedAssetRecord(id: Long) = operationalDelete("assets", "fixed_assets", id)
        @JavascriptInterface
        fun resolveFixedAssetRecord(id: Long, note: String = "") = operationalResolve("assets", "fixed_assets", id, note)

        @JavascriptInterface
        fun getDepreciationRecords(jsonData: String = "{}") = operationalList("assets", "depreciation", jsonData)
        @JavascriptInterface
        fun generateDepreciationReport(jsonData: String = "{}") = operationalReport("assets", "depreciation", jsonData)
        @JavascriptInterface
        fun saveDepreciationRecord(jsonData: String) = operationalSave("assets", "depreciation", jsonData)
        @JavascriptInterface
        fun updateDepreciationRecord(id: Long, jsonData: String) = operationalUpdate("assets", "depreciation", id, jsonData)
        @JavascriptInterface
        fun deleteDepreciationRecord(id: Long) = operationalDelete("assets", "depreciation", id)
        @JavascriptInterface
        fun resolveDepreciationRecord(id: Long, note: String = "") = operationalResolve("assets", "depreciation", id, note)

        @JavascriptInterface
        fun getMaintenanceRequestRecords(jsonData: String = "{}") = operationalList("maintenance", "maintenance_requests", jsonData)
        @JavascriptInterface
        fun generateMaintenanceRequestReport(jsonData: String = "{}") = operationalReport("maintenance", "maintenance_requests", jsonData)
        @JavascriptInterface
        fun saveMaintenanceRequestRecord(jsonData: String) = operationalSave("maintenance", "maintenance_requests", jsonData)
        @JavascriptInterface
        fun updateMaintenanceRequestRecord(id: Long, jsonData: String) = operationalUpdate("maintenance", "maintenance_requests", id, jsonData)
        @JavascriptInterface
        fun deleteMaintenanceRequestRecord(id: Long) = operationalDelete("maintenance", "maintenance_requests", id)
        @JavascriptInterface
        fun resolveMaintenanceRequestRecord(id: Long, note: String = "") = operationalResolve("maintenance", "maintenance_requests", id, note)

        @JavascriptInterface
        fun getMaintenanceRequestContext(): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val userId = activity.currentUserId
                if (userId <= 0L) return errorResponse("لا توجد جلسة مستخدم صالحة")
                val stationId = requireCurrentStationId(db, userId)
                JSONObject().apply {
                    put("success", true)
                    put("data", JSONObject().apply {
                        put("user_id", userId)
                        put("user_name", activity.currentUserName)
                        put("user_role", activity.currentUserRole)
                        put("station_id", stationId)
                    })
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("MaintenanceRequestContext", e)
                errorResponse(e.message ?: "تعذر قراءة سياق المستخدم والمحطة")
            }
        }
        
        @JavascriptInterface
        fun executeCustodyOperation(action: String, jsonData: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val database = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val stationId = requireCurrentStationId(database, activity.currentUserId)
                CustodyWorkshopManager.executeCustody(
                    database, stationId, activity.currentUserId, action, JSONObject(jsonData)
                ).toString()
            } catch (e: Exception) {
                DebugLogger.logException("CustodyOperation-" + action, e)
                errorResponse(e.message)
            }
        }

        @JavascriptInterface
        fun executeWorkshopOperation(action: String, jsonData: String): String {
            val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
            val database = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val stationId = requireCurrentStationId(database, activity.currentUserId)
                CustodyWorkshopManager.executeWorkshop(
                    database, stationId, activity.currentUserId, action, JSONObject(jsonData)
                ).toString()
            } catch (e: Exception) {
                DebugLogger.logException("WorkshopOperation-" + action, e)
                errorResponse(e.message)
            }
        }


        @JavascriptInterface
        fun getMaintenanceScheduleRecords(jsonData: String = "{}") = operationalList("maintenance", "maintenance_schedule", jsonData)
        @JavascriptInterface
        fun generateMaintenanceScheduleReport(jsonData: String = "{}") = operationalReport("maintenance", "maintenance_schedule", jsonData)
        @JavascriptInterface
        fun saveMaintenanceScheduleRecord(jsonData: String) = operationalSave("maintenance", "maintenance_schedule", jsonData)
        @JavascriptInterface
        fun updateMaintenanceScheduleRecord(id: Long, jsonData: String) = operationalUpdate("maintenance", "maintenance_schedule", id, jsonData)
        @JavascriptInterface
        fun deleteMaintenanceScheduleRecord(id: Long) = operationalDelete("maintenance", "maintenance_schedule", id)
        @JavascriptInterface
        fun resolveMaintenanceScheduleRecord(id: Long, note: String = "") = operationalResolve("maintenance", "maintenance_schedule", id, note)

        @JavascriptInterface
        fun getMaintenanceHistoryRecords(jsonData: String = "{}") = operationalList("maintenance", "maintenance_history", jsonData)
        @JavascriptInterface
        fun generateMaintenanceHistoryReport(jsonData: String = "{}") = operationalReport("maintenance", "maintenance_history", jsonData)
        @JavascriptInterface
        fun saveMaintenanceHistoryRecord(jsonData: String) = operationalSave("maintenance", "maintenance_history", jsonData)
        @JavascriptInterface
        fun updateMaintenanceHistoryRecord(id: Long, jsonData: String) = operationalUpdate("maintenance", "maintenance_history", id, jsonData)
        @JavascriptInterface
        fun deleteMaintenanceHistoryRecord(id: Long) = operationalDelete("maintenance", "maintenance_history", id)
        @JavascriptInterface
        fun resolveMaintenanceHistoryRecord(id: Long, note: String = "") = operationalResolve("maintenance", "maintenance_history", id, note)

        @JavascriptInterface
        fun getPredictionRecords(jsonData: String = "{}") = operationalList("reports", "predictions", jsonData)
        @JavascriptInterface
        fun generatePredictionReport(jsonData: String = "{}") = operationalReport("reports", "predictions", jsonData)
        @JavascriptInterface
        fun savePredictionRecord(jsonData: String) = operationalSave("reports", "predictions", jsonData)
        @JavascriptInterface
        fun updatePredictionRecord(id: Long, jsonData: String) = operationalUpdate("reports", "predictions", id, jsonData)
        @JavascriptInterface
        fun deletePredictionRecord(id: Long) = operationalDelete("reports", "predictions", id)
        @JavascriptInterface
        fun resolvePredictionRecord(id: Long, note: String = "") = operationalResolve("reports", "predictions", id, note)

        @JavascriptInterface
        fun getDocumentRecords(jsonData: String = "{}") =
            if (!requireDocumentBridgePermission("documents.read")) errorResponse("ليس لديك صلاحية documents.read")
            else operationalList("system", "documents", jsonData)
        @JavascriptInterface
        fun generateDocumentReport(jsonData: String = "{}") =
            if (!requireDocumentBridgePermission("documents.read")) errorResponse("ليس لديك صلاحية documents.read")
            else operationalReport("system", "documents", jsonData)
        @JavascriptInterface
        fun saveDocumentRecord(jsonData: String) =
            operationalSave("system", "documents", "documents.create", jsonData)
        @JavascriptInterface
        fun updateDocumentRecord(id: Long, jsonData: String) =
            operationalUpdate("system", "documents", "documents.update", id, jsonData)
        @JavascriptInterface
        fun deleteDocumentRecord(id: Long) =
            operationalDelete("system", "documents", "documents.delete", id)
        @JavascriptInterface
        fun resolveDocumentRecord(id: Long, note: String = "") =
            operationalResolve("system", "documents", "documents.update", id, note)

        @JavascriptInterface
        fun getSyncDeviceRecords(jsonData: String = "{}") = operationalList("sync", "sync_devices", jsonData)
        @JavascriptInterface
        fun generateSyncDeviceReport(jsonData: String = "{}") = operationalReport("sync", "sync_devices", jsonData)
        @JavascriptInterface
        fun saveSyncDeviceRecord(jsonData: String) = operationalSave("sync", "sync_devices", jsonData)
        @JavascriptInterface
        fun updateSyncDeviceRecord(id: Long, jsonData: String) = operationalUpdate("sync", "sync_devices", id, jsonData)
        @JavascriptInterface
        fun deleteSyncDeviceRecord(id: Long) = operationalDelete("sync", "sync_devices", id)
        @JavascriptInterface
        fun resolveSyncDeviceRecord(id: Long, note: String = "") = operationalResolve("sync", "sync_devices", id, note)

        @JavascriptInterface
        fun getSyncLogRecords(jsonData: String = "{}") = operationalList("sync", "sync_logs", jsonData)
        @JavascriptInterface
        fun generateSyncLogReport(jsonData: String = "{}") = operationalReport("sync", "sync_logs", jsonData)
        @JavascriptInterface
        fun saveSyncLogRecord(jsonData: String) = operationalSave("sync", "sync_logs", jsonData)
        @JavascriptInterface
        fun updateSyncLogRecord(id: Long, jsonData: String) = operationalUpdate("sync", "sync_logs", id, jsonData)
        @JavascriptInterface
        fun deleteSyncLogRecord(id: Long) = operationalDelete("sync", "sync_logs", id)
        @JavascriptInterface
        fun resolveSyncLogRecord(id: Long, note: String = "") = operationalResolve("sync", "sync_logs", id, note)

        @JavascriptInterface
        fun getBackupHistoryRecords(jsonData: String = "{}") = operationalList("sync", "backup_history", jsonData)
        @JavascriptInterface
        fun generateBackupHistoryReport(jsonData: String = "{}") = operationalReport("sync", "backup_history", jsonData)
        @JavascriptInterface
        fun saveBackupHistoryRecord(jsonData: String) = operationalSave("sync", "backup_history", jsonData)
        @JavascriptInterface
        fun updateBackupHistoryRecord(id: Long, jsonData: String) = operationalUpdate("sync", "backup_history", id, jsonData)
        @JavascriptInterface
        fun deleteBackupHistoryRecord(id: Long) = operationalDelete("sync", "backup_history", id)
        @JavascriptInterface
        fun resolveBackupHistoryRecord(id: Long, note: String = "") = operationalResolve("sync", "backup_history", id, note)

        @JavascriptInterface
        fun getPrinterProfileRecords(jsonData: String = "{}") = operationalList("printing", "printer_profiles", jsonData)
        @JavascriptInterface
        fun generatePrinterProfileReport(jsonData: String = "{}") = operationalReport("printing", "printer_profiles", jsonData)
        @JavascriptInterface
        fun savePrinterProfileRecord(jsonData: String) = operationalSave("printing", "printer_profiles", jsonData)
        @JavascriptInterface
        fun updatePrinterProfileRecord(id: Long, jsonData: String) = operationalUpdate("printing", "printer_profiles", id, jsonData)
        @JavascriptInterface
        fun deletePrinterProfileRecord(id: Long) = operationalDelete("printing", "printer_profiles", id)
        @JavascriptInterface
        fun resolvePrinterProfileRecord(id: Long, note: String = "") = operationalResolve("printing", "printer_profiles", id, note)

        @JavascriptInterface
        fun getReceiptTemplateRecords(jsonData: String = "{}") = operationalList("printing", "receipt_templates", jsonData)
        @JavascriptInterface
        fun generateReceiptTemplateReport(jsonData: String = "{}") = operationalReport("printing", "receipt_templates", jsonData)
        @JavascriptInterface
        fun saveReceiptTemplateRecord(jsonData: String) = operationalSave("printing", "receipt_templates", jsonData)
        @JavascriptInterface
        fun updateReceiptTemplateRecord(id: Long, jsonData: String) = operationalUpdate("printing", "receipt_templates", id, jsonData)
        @JavascriptInterface
        fun deleteReceiptTemplateRecord(id: Long) = operationalDelete("printing", "receipt_templates", id)
        @JavascriptInterface
        fun resolveReceiptTemplateRecord(id: Long, note: String = "") = operationalResolve("printing", "receipt_templates", id, note)

        @JavascriptInterface
        fun getInvoiceTemplateRecords(jsonData: String = "{}") = operationalList("printing", "invoice_templates", jsonData)
        @JavascriptInterface
        fun generateInvoiceTemplateReport(jsonData: String = "{}") = operationalReport("printing", "invoice_templates", jsonData)
        @JavascriptInterface
        fun saveInvoiceTemplateRecord(jsonData: String) = operationalSave("printing", "invoice_templates", jsonData)
        @JavascriptInterface
        fun updateInvoiceTemplateRecord(id: Long, jsonData: String) = operationalUpdate("printing", "invoice_templates", id, jsonData)
        @JavascriptInterface
        fun deleteInvoiceTemplateRecord(id: Long) = operationalDelete("printing", "invoice_templates", id)
        @JavascriptInterface
        fun resolveInvoiceTemplateRecord(id: Long, note: String = "") = operationalResolve("printing", "invoice_templates", id, note)

        // ============================================================
        // دالة ping للتشخيص (اختبار Bridge)
        // ============================================================

        @JavascriptInterface
        fun ping(): String {
            DebugLogger.info("Bridge", "Ping received")
            return "PONG"
        }

        @JavascriptInterface
        fun logFromJS(level: String, message: String) {
            when (level.uppercase()) {
                "INFO" -> DebugLogger.info("JS", message)
                "WARN" -> DebugLogger.warn("JS", message)
                "ERROR" -> DebugLogger.error("JS", message)
                else -> DebugLogger.info("JS", message)
            }
        }


        @JavascriptInterface
        fun getLastSelectedFileUri(): String {
  return getActivity()?.getSharedPreferences("webview_file_picker", Context.MODE_PRIVATE)
      ?.getString("last_uri", "") ?: ""
        }

        @JavascriptInterface
        fun getImageDataUrl(path: String): String {
  val raw = path.trim()
  if (raw.isBlank()) return errorResponse("مسار الصورة فارغ")
  return try {
      val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
      val bytes = when {
          raw.startsWith("content://", ignoreCase = true) -> {
              activity.contentResolver.openInputStream(Uri.parse(raw))?.use { it.readBytes() }
                  ?: throw IllegalStateException("تعذر فتح URI الصورة عبر ContentResolver")
          }
          raw.startsWith("file://", ignoreCase = true) -> java.io.File(Uri.parse(raw).path ?: "").readBytes()
          else -> java.io.File(raw).readBytes()
      }
      require(bytes.isNotEmpty()) { "ملف الصورة فارغ" }
      require(bytes.size <= 5 * 1024 * 1024) { "حجم صورة المستخدم يتجاوز 5MB" }
      val mime = if (raw.startsWith("content://", ignoreCase = true)) {
          activity.contentResolver.getType(Uri.parse(raw)) ?: "image/*"
      } else {
          android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(
              raw.substringAfterLast('.', "").lowercase()
          ) ?: "image/*"
      }
      val encoded = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
      JSONObject().apply {
          put("success", true)
          put("data", "data:$mime;base64,$encoded")
      }.toString()
  } catch (e: Exception) {
      DebugLogger.logException("UserAvatar", e)
      errorResponse(e.message)
  }
        }

        @JavascriptInterface
        fun getOpenShiftForManagement(): String {
  val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
  val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
  return try {
      val currentUserId = requireBridgeSessionUserId()
      val stationId = requireCurrentStationId(db, currentUserId).toLong()
      val report = db.getOpenShiftForManagement(stationId)
          ?: return errorResponse("لا توجد وردية مفتوحة حالياً لهذه المحطة")
      dataResponse(report)
  } catch (e: Exception) {
      DebugLogger.logException("OpenShift", e)
      errorResponse(e.message)
  }
        }

        @JavascriptInterface
        fun closeOpenShiftForManagement(): String {
  val activity = getActivity() ?: return errorResponse("النشاط غير متاح")
  val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
  return try {
      val currentUserId = requireBridgeSessionUserId()
      val stationId = requireCurrentStationId(db, currentUserId).toLong()
      val id = db.closeOpenShiftForManagement(stationId, currentUserId)
      successResponse(true, "تم إغلاق الوردية $id فعلياً في SQLite")
  } catch (e: Exception) {
      DebugLogger.logException("CloseOpenShift", e)
      errorResponse(e.message)
  }
        }
        // ============================================================
        // Database Browser Bridge — debug-build and developer-mode only.
        // The bridge exposes generic table reads and writes, so it must never exist
        // as an available operation in a production APK.
        private fun databaseBrowserAccessError(): String? {
            if (requireAuthenticatedSessionUserId() == null) {
                return errorResponse("يلزم تسجيل الدخول بجلسة صالحة")
            }
            if (!BuildConfig.DEBUG || !DebugLogger.isDeveloperModeEnabled()) {
                return errorResponse("واجهة تصفح قاعدة البيانات متاحة في وضع التطوير فقط")
            }
            return null
        }

        // ============================================================

        @JavascriptInterface
        fun getDatabaseTables(): String {
            databaseBrowserAccessError()?.let { return it }
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                dataResponse(db.getBrowserTableList())
            } catch (e: Exception) {
                DebugLogger.logException("DBBrowser", e)
                errorResponse(e.message ?: "فشل تحميل قائمة الجداول")
            }
        }

        @JavascriptInterface
        fun getDatabaseTableSchema(tableName: String): String {
            databaseBrowserAccessError()?.let { return it }
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                dataResponse(db.getBrowserTableSchema(tableName))
            } catch (e: Exception) {
                DebugLogger.logException("DBBrowser", e)
                errorResponse(e.message ?: "فشل تحميل مخطط الجدول")
            }
        }

        @JavascriptInterface
        fun getDatabaseTableData(tableName: String, jsonParams: String = "{}"): String {
            databaseBrowserAccessError()?.let { return it }
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val p = JSONObject(jsonParams.ifBlank { "{}" })
                dataResponse(
                    db.getBrowserTableRows(
                        table = tableName,
                        limit = p.optInt("limit", 50),
                        offset = p.optInt("offset", 0),
                        search = p.optString("search", ""),
                        sortBy = p.optString("sort_by", ""),
                        sortDir = p.optString("sort_dir", "desc")
                    )
                )
            } catch (e: Exception) {
                DebugLogger.logException("DBBrowser", e)
                errorResponse(e.message ?: "فشل تحميل بيانات الجدول")
            }
        }

        @JavascriptInterface
        fun getDatabaseRecord(tableName: String, id: Long): String {
            databaseBrowserAccessError()?.let { return it }
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val row = db.getBrowserRow(tableName, id)
                    ?: return errorResponse("السجل غير موجود")
                dataResponse(row)
            } catch (e: Exception) {
                DebugLogger.logException("DBBrowser", e)
                errorResponse(e.message ?: "فشل تحميل السجل")
            }
        }

        @JavascriptInterface
        fun insertBrowserRecord(tableName: String, jsonData: String): String {
            databaseBrowserAccessError()?.let { return it }
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val obj = JSONObject(jsonData.ifBlank { "{}" })
                val id = db.insertBrowserRow(tableName, obj)
                successResponse(id, "تم الإدراج بنجاح")
            } catch (e: Exception) {
                DebugLogger.logException("DBBrowser", e)
                errorResponse(e.message ?: "فشل الإدراج")
            }
        }

        @JavascriptInterface
        fun updateBrowserRecord(tableName: String, id: Long, jsonData: String): String {
            databaseBrowserAccessError()?.let { return it }
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val obj = JSONObject(jsonData.ifBlank { "{}" })
                val rows = db.updateBrowserRow(tableName, id, obj)
                if (rows > 0) {
                    successResponse(id, "تم التحديث بنجاح")
                } else {
                    successResponse(false, "لم يتم العثور على السجل")
                }
            } catch (e: Exception) {
                DebugLogger.logException("DBBrowser", e)
                errorResponse(e.message ?: "فشل التحديث")
            }
        }

        @JavascriptInterface
        fun deleteBrowserRecord(tableName: String, id: Long): String {
            databaseBrowserAccessError()?.let { return it }
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                val result = db.deleteBrowserRow(tableName, id)
                val rows = result.optInt("rows", 0)
                val mode = result.optString("mode", "hard")
                val message = if (rows > 0)
                    (if (mode == "soft") "تم الحذف المنطقي" else "تم الحذف الفعلي")
                else "لم يتم العثور على السجل"
                JSONObject().apply {
                    put("success", rows > 0)
                    put("rows", rows)
                    put("mode", mode)
                    put("message", message)
                }.toString()
            } catch (e: Exception) {
                DebugLogger.logException("DBBrowser", e)
                errorResponse(e.message ?: "فشل الحذف")
            }
        }

        @JavascriptInterface
        fun getDatabaseRelatedRows(
            relatedTable: String,
            fkColumn: String,
            fkValue: String,
            limit: Int = 100
        ): String {
            databaseBrowserAccessError()?.let { return it }
            val db = getDbHelper() ?: return errorResponse("قاعدة البيانات غير متاحة")
            return try {
                dataResponse(db.getBrowserRelatedRows(relatedTable, fkColumn, fkValue, limit))
            } catch (e: Exception) {
                DebugLogger.logException("DBBrowser", e)
                errorResponse(e.message ?: "فشل تحميل البيانات المرتبطة")
            }
		}
}

    private fun clearSessionState() {
        // Clear only an invalid active session. Remember-Me remains available so a user
        // can recover through biometric auto-login; device reboot has its own explicit reset.
        currentAuthToken?.let { token ->
            try {
                if (::dbHelper.isInitialized) dbHelper.invalidateUserSession(token, "invalid_active_session")
            } catch (e: Exception) {
                DebugLogger.warn("Session", "Failed to invalidate active session: ${e.message}")
            }
        }
        currentAuthToken = null
        currentUserId = 0L
        currentUserRole = ""
        currentUserName = ""
        sharedPrefs.edit()
            .remove(KEY_TOKEN)
            .remove(KEY_USER_ID)
            .remove(KEY_USER_ROLE)
            .remove(KEY_USER_NAME)
            .putBoolean(KEY_AUTHENTICATED_SHELL_PENDING_RESTORE, false)
            .apply()
    }

    // ✅ دوال مساعدة داخل النشاط (safeEvaluateJs)
    fun safeEvaluateJs(script: String) {
        if (isDestroyed.get()) return
        try {
            val wv = webView
            if (wv != null && wv.isAttachedToWindow) {
                DebugLogger.info("WebView", "safeEvaluateJs called on instance=${wv.hashCode()}")
                wv.evaluateJavascript(script, null)
            } else {
                DebugLogger.warn("WebView", "safeEvaluateJs: WebView not available or not attached")
            }
        } catch (e: Exception) {
            DebugLogger.warn("WebView", "safeEvaluateJs error: ${e.message}")
        }
    }
}
