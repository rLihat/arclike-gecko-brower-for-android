package com.example.geckobrowser

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.example.geckobrowser.ui.BrowserRoot
import com.example.geckobrowser.ui.CrashLog
import com.example.geckobrowser.ui.GlassLayers
import com.example.geckobrowser.ui.backProgress
import com.example.geckobrowser.ui.rememberReduceMotion
import com.example.geckobrowser.ui.shouldCommitBack
import com.example.geckobrowser.ui.spatialSpring

class MainActivity : ComponentActivity() {

    private val vm: BrowserViewModel by viewModels()

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* granted or not; notifier simply skips when denied */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The system splash holds the first frame; keep it only long enough for
        // the restored tab list to exist, then hand over to the Compose splash.
        val splash = installSplashScreen()
        val splashStartedAt = SystemClock.uptimeMillis()
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        (application as ArcApplication).browserVm = vm
        // Layer status is logged once; nothing here claims device verification.
        GlassLayers.configure(
            context = this,
            haze = true,
            usingSnapshot = true,
        )
        GlassLayers.logStatus()
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        splash.setKeepOnScreenCondition {
            !vm.ready && SystemClock.uptimeMillis() - splashStartedAt < 900
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()
        if (savedInstanceState == null) vm.handleIntent(intent)

        setContent {
            val addonPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                uri?.let { vm.installExtension(it) }
            }

            // The document picker answers one GeckoView file prompt at a time.
            var pickingId by remember { mutableStateOf<Long?>(null) }
            val filePicker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                val id = pickingId
                pickingId = null
                if (id != null) vm.answerFilePick(id, uri)
            }

            val permissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) { result ->
                vm.onAndroidPermissionsResult(result)
            }

            LaunchedEffect(vm.filePickerRequest?.id) {
                val request = vm.filePickerRequest ?: return@LaunchedEffect
                pickingId = request.id
                filePicker.launch(request.mimeTypes.toTypedArray())
            }

            LaunchedEffect(vm.androidPermissionRequest?.id) {
                val request = vm.androidPermissionRequest ?: return@LaunchedEffect
                permissionLauncher.launch(request.permissions.toTypedArray())
            }

            // Fullscreen video gets the whole screen and may turn; leaving it
            // hands the phone back to the portrait chrome.
            // Screenshots are blocked only while a private tab is on screen and
            // the user has not opted in. Leaving private tabs clears the flag.
            LaunchedEffect(vm.activeTabIsPrivate, vm.allowPrivateScreenshots) {
                if (vm.activeTabIsPrivate && !vm.allowPrivateScreenshots) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            LaunchedEffect(vm.fullscreen) {
                if (vm.fullscreen) {
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            // Single shared overlay-morph progress (same state as ChromeOverlay).
            val sheetProgress = remember { Animatable(0f) }
            // Predictive back: held progress `b`, sign-encoded swipe edge
            // (+ = right edge, - = left edge); drives scale/shift/scrim.
            val backScrub = remember { Animatable(0f) }
            val reduceMotion = rememberReduceMotion()

            BrowserRoot(vm, sheetProgress = sheetProgress, backScrub = backScrub, onPickAddon = {
                addonPicker.launch(
                    arrayOf(
                        "application/x-xpinstall",
                        "application/octet-stream",
                        "application/zip",
                        "*/*"
                    )
                )
            }, onExit = { finish() })

            // Predictive Back (API 33+): collect progress, complete -> back,
            // cancellation -> no state change. Clear-all-tabs popup is X-only.
            PredictiveBackHandler(enabled = true) { progress: kotlinx.coroutines.flow.Flow<BackEventCompat> ->
                // A sheet/full-screen that lives on `sheetProgress`. Page history
                // (overlay == None) and the tab switcher are NOT scrubbed and
                // get no page animation; last-page exit is left unconsumed.
                val sheetOpen = vm.overlay != Overlay.None && vm.overlay != Overlay.Tabs
                try {
                    // Held progress `b`, sign-encoded swipe edge; scrub the SAME
                    // p the sheet renders from. Velocity is estimated from the
                    // progress rate (a full swipe is ~360dp) for the 900dp/s
                    // commit check.
                    var b = 0f
                    var velocityDpPerSec = 0f
                    var lastB = 0f
                    var lastT = 0L
                    progress.collect { event ->
                        val now = SystemClock.uptimeMillis()
                        val nb = event.progress.coerceIn(0f, 1f)
                        // swipeEdge: 0 = left, 1 = right. Shift toward it.
                        val dir = if (event.swipeEdge == 0) -1f else 1f
                        if (lastT != 0L) {
                            val dt = (now - lastT).coerceAtLeast(1L)
                            velocityDpPerSec = (nb - lastB) * 360f * 1000f / dt
                        }
                        lastB = nb
                        lastT = now
                        b = nb
                        if (sheetOpen) {
                            sheetProgress.snapTo(backProgress(nb))
                            backScrub.snapTo(nb * dir)
                        }
                    }
                    if (sheetOpen) {
                        if (shouldCommitBack(b, velocityDpPerSec)) {
                            // Commit: spring p to 0 (and b to 0) THEN run back.
                            sheetProgress.animateTo(0f, spatialSpring(reduceMotion))
                            backScrub.snapTo(0f)
                            if (!vm.clearAllPrompt) {
                                val consumed = vm.onBackPressed()
                                if (!consumed) {
                                    val tab = vm.activeTab
                                    if (tab != null && tab.canGoBack) {
                                        vm.goBack()
                                    } else {
                                        // Last page: hand to system back-to-home.
                                        vm.requestExitWithPrivateTabs()
                                        if (!vm.exitConfirm) finish()
                                    }
                                }
                            }
                        } else {
                            // Not enough progress: cancel, run nothing.
                            sheetProgress.animateTo(1f, spatialSpring(reduceMotion))
                            backScrub.animateTo(0f, spatialSpring(reduceMotion))
                        }
                    }
                    // Page-history back (not consumed here): no animation, the
                    // action runs directly; last page uses system back-to-home.
                    if (!sheetOpen && !vm.clearAllPrompt) {
                        val consumed = vm.onBackPressed()
                        if (!consumed) {
                            val tab = vm.activeTab
                            if (tab != null && tab.canGoBack) {
                                vm.goBack()
                            } else {
                                vm.requestExitWithPrivateTabs()
                                if (!vm.exitConfirm) finish()
                            }
                        }
                    }
                } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                    // Gesture cancelled: spring p back to 1 and b to 0, run no
                    // action, rethrow. NonCancellable so the spring still runs.
                    val sheetOpen = vm.overlay != Overlay.None && vm.overlay != Overlay.Tabs
                    if (sheetOpen) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                            sheetProgress.animateTo(1f, spatialSpring(reduceMotion))
                            backScrub.animateTo(0f, spatialSpring(reduceMotion))
                        }
                    }
                    throw e
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        vm.handleIntent(intent)
    }

    override fun onPause() {
        super.onPause()
        // A paused app can't hold a page in fullscreen; the chrome returns and
        // the page gets its normal viewport back. A rotation is not a pause:
        // fullscreen is allowed to turn with the phone.
        if (!isChangingConfigurations) vm.onActivityPause()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        vm.refreshDefaultBrowser()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}
