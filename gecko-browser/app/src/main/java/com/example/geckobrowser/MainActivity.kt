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
            // Tab switcher's single progress, hoisted so back can scrub it too.
            val tabsProgress = remember { Animatable(0f) }
            // In-overlay pop progress for SheetBack / SettingsRouteUp.
            val backPop = remember { Animatable(0f) }
            // Predictive back: held progress `b`, sign-encoded swipe edge
            // (+ = right edge, - = left edge); drives scale/shift/scrim.
            val backScrub = remember { Animatable(0f) }
            var activeBackTarget by remember { mutableStateOf<BackTarget?>(null) }
            val reduceMotion = rememberReduceMotion()

            BrowserRoot(
                vm = vm,
                sheetProgress = sheetProgress,
                tabsProgress = tabsProgress,
                backScrub = backScrub,
                backPop = backPop,
                backTarget = activeBackTarget,
                onPickAddon = {
                    addonPicker.launch(
                        arrayOf(
                            "application/x-xpinstall",
                            "application/octet-stream",
                            "application/zip",
                            "*/*"
                        )
                    )
                },
                onExit = { finish() },
            )

            // One owner for every surface rendered in the activity composition.
            // `backTarget()` is computed once at gesture start; it can only
            // change on commit, so the whole gesture animates one thing.
            PredictiveBackHandler(enabled = true) { progress: kotlinx.coroutines.flow.Flow<BackEventCompat> ->
                val target = vm.backTarget()
                activeBackTarget = target
                val sheetClose = target is BackTarget.SheetClose
                val tabsClose = target is BackTarget.TabsClose
                val pop = target is BackTarget.SheetBack || target is BackTarget.SettingsRouteUp
                val prompt = (target is BackTarget.Prompt && target.kind != PromptKind.ClearAll) ||
                    target is BackTarget.ContextMenu ||
                    target is BackTarget.Find ||
                    target is BackTarget.Fullscreen ||
                    target is BackTarget.ExitConfirm
                try {
                    progress.collect { event ->
                        val b = event.progress.coerceIn(0f, 1f)
                        val dir = if (event.swipeEdge == 0) -1f else 1f
                        when {
                            sheetClose -> {
                                sheetProgress.snapTo(backProgress(b))
                                backScrub.snapTo(b * dir)
                            }
                            tabsClose -> {
                                tabsProgress.snapTo(backProgress(b))
                                backScrub.snapTo(b * dir)
                            }
                            pop -> {
                                backPop.snapTo(b)
                                backScrub.snapTo(b * dir)
                            }
                            prompt -> backScrub.snapTo(b * dir)
                        }
                    }
                    when {
                        sheetClose -> {
                            sheetProgress.animateTo(0f, spatialSpring(reduceMotion))
                            backScrub.snapTo(0f)
                        }
                        tabsClose -> {
                            tabsProgress.animateTo(0f, spatialSpring(reduceMotion))
                            backScrub.snapTo(0f)
                        }
                        pop -> {
                            backPop.animateTo(1f, spatialSpring(reduceMotion))
                            backScrub.snapTo(0f)
                        }
                    }
                    val consumed = vm.onBackPressed()
                    if (!consumed && !vm.exitConfirm) finish()
                    // Reset after the prompt state is gone so it never flashes
                    // back to full opacity for a frame.
                    if (prompt) backScrub.snapTo(0f)
                    if (pop) {
                        backPop.snapTo(0f)
                        backScrub.snapTo(0f)
                    }
                    activeBackTarget = null
                } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                    // Cancelled: spring the scrubbed surface back, run nothing.
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        when {
                            sheetClose -> sheetProgress.animateTo(1f, spatialSpring(reduceMotion))
                            tabsClose -> tabsProgress.animateTo(1f, spatialSpring(reduceMotion))
                            pop -> backPop.animateTo(0f, spatialSpring(reduceMotion))
                        }
                        backScrub.animateTo(0f, spatialSpring(reduceMotion))
                    }
                    activeBackTarget = null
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
