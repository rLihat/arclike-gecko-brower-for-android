package com.example.geckobrowser

import android.Manifest
import android.app.Application
import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.TranslationsController
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/** One tab: its GeckoSession lives in [TabManager], this is the data Compose sees. */
data class TabInfo(
    val id: Long,
    val title: String = "New tab",
    val url: String = "",
    val isHome: Boolean = true,
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val secure: Boolean = false,
    val desktopMode: Boolean = false,
    val isPrivate: Boolean = false,
    val thumbnail: Bitmap? = null,
    /** Which space this tab belongs to. Defaults to Personal; old tabs migrate there. */
    val spaceId: UUID = Space.PERSONAL_ID,
)

/** Horizontal plus-swipe that moved between tabs; drives the slide-in. */
data class TabSwitch(val dir: Int, val at: Long = System.currentTimeMillis())

/** A short lived back/forward notice shown in the nav pill's footprint. */
data class NavNotice(
    val forward: Boolean,
    val url: String?,
    val at: Long = System.currentTimeMillis(),
)

/** Long-press target, already flattened out of GeckoView's ContextElement. */
data class ContextMenuState(
    val link: String? = null,
    val src: String? = null,
    val isImage: Boolean = false,
    val title: String? = null,
    val alt: String? = null,
    val text: String? = null,
    val x: Float = 0f,
    val y: Float = 0f,
) {
    val head: String
        get() = when {
            isImage -> alt?.takeIf { it.isNotBlank() }
                ?: title?.takeIf { it.isNotBlank() }
                ?: src?.substringAfterLast('/')?.substringBefore('?').orEmpty().ifBlank { "Image" }
            else -> title?.takeIf { it.isNotBlank() }
                ?: link?.let { BrowserViewModel.hostOf(it) }.orEmpty().ifBlank { "Link" }
        }
}

enum class Overlay {
    None, Search, Menu, Tabs, Settings, SiteSettings, Account, Downloads, Extensions, ExtensionPopup,
    ExtensionDetails, History, Translate, Passwords, About, ExtensionMenu, ReleaseNotes,
}

/** What system back will do. `backTarget()` is the only place this is decided. */
sealed class BackTarget {
    object None : BackTarget()
    data class Prompt(val kind: PromptKind) : BackTarget()
    object ContextMenu : BackTarget()
    object Find : BackTarget()
    object Fullscreen : BackTarget()
    data class SheetClose(val overlay: Overlay) : BackTarget()
    data class SheetBack(val overlay: Overlay, val to: Overlay) : BackTarget()
    object SettingsRouteUp : BackTarget()
    object TabsClose : BackTarget()
    object PageHistory : BackTarget()
    object Exit : BackTarget()
    object ExitConfirm : BackTarget()
}

enum class PromptKind {
    Browser, Permission, AndroidPermission, FilePicker, Download, PopupBlocked, Selection,
    ClearAll,
}

/** Snapshot used by the pure resolver so it can be unit-tested without Android. */
internal data class BackTargetState(
    val overlay: Overlay,
    val settingsRoute: String,
    val canGoBack: Boolean,
    val browserPrompt: Boolean = false,
    val permissionPrompt: Boolean = false,
    val androidPermissionRequest: Boolean = false,
    val filePickerRequest: Boolean = false,
    val pendingDownload: Boolean = false,
    val popupBlocked: Boolean = false,
    val selection: Boolean = false,
    val clearAllPrompt: Boolean = false,
    val contextMenu: Boolean = false,
    val findOpen: Boolean = false,
    val fullscreen: Boolean = false,
    val exitConfirm: Boolean = false,
    val translatePicker: Boolean = false,
    val accountReturn: Overlay = Overlay.Menu,
    val downloadsReturn: Overlay = Overlay.Menu,
    val extensionsReturn: Overlay = Overlay.Menu,
    val extensionReturn: Overlay = Overlay.Menu,
    val extensionDetailsReturn: Overlay = Overlay.Extensions,
    val historyReturn: Overlay = Overlay.Menu,
    val translateReturn: Overlay = Overlay.Menu,
    val passwordReturn: Overlay = Overlay.Menu,
    val aboutReturn: Overlay = Overlay.Settings,
    val releaseNotesReturn: Overlay = Overlay.Settings,
    val popupReturn: Overlay = Overlay.None,
)

/**
 * Mirrors the old `onBackPressed` check order exactly. Prompts and transient
 * page UI win over the overlay stack, because that is what back dismissed.
 */
internal fun resolveBackTarget(s: BackTargetState): BackTarget = when {
    s.browserPrompt -> BackTarget.Prompt(PromptKind.Browser)
    s.permissionPrompt -> BackTarget.Prompt(PromptKind.Permission)
    s.androidPermissionRequest -> BackTarget.Prompt(PromptKind.AndroidPermission)
    s.filePickerRequest -> BackTarget.Prompt(PromptKind.FilePicker)
    s.pendingDownload -> BackTarget.Prompt(PromptKind.Download)
    s.popupBlocked -> BackTarget.Prompt(PromptKind.PopupBlocked)
    s.selection -> BackTarget.Prompt(PromptKind.Selection)
    // Clear-all is X-only; back is consumed without dismissing it.
    s.clearAllPrompt -> BackTarget.Prompt(PromptKind.ClearAll)
    s.contextMenu -> BackTarget.ContextMenu
    s.findOpen -> BackTarget.Find
    s.fullscreen -> BackTarget.Fullscreen
    // The private-tabs exit sheet is modal over everything else.
    s.exitConfirm -> BackTarget.ExitConfirm
    else -> when (s.overlay) {
        Overlay.None -> if (s.canGoBack) BackTarget.PageHistory else BackTarget.Exit
        Overlay.Tabs -> BackTarget.TabsClose
        Overlay.Search, Overlay.Menu -> BackTarget.SheetClose(s.overlay)
        Overlay.Settings -> if (s.settingsRoute != "hub") {
            BackTarget.SettingsRouteUp
        } else {
            BackTarget.SheetBack(Overlay.Settings, Overlay.Menu)
        }
        Overlay.SiteSettings -> BackTarget.SheetBack(Overlay.SiteSettings, Overlay.Menu)
        Overlay.Account -> BackTarget.SheetBack(Overlay.Account, s.accountReturn)
        Overlay.Downloads -> BackTarget.SheetBack(Overlay.Downloads, s.downloadsReturn)
        Overlay.Extensions -> BackTarget.SheetBack(Overlay.Extensions, s.extensionsReturn)
        Overlay.ExtensionDetails ->
            BackTarget.SheetBack(Overlay.ExtensionDetails, s.extensionDetailsReturn)
        Overlay.ExtensionPopup -> if (s.popupReturn == Overlay.None) {
            BackTarget.SheetClose(Overlay.ExtensionPopup)
        } else {
            BackTarget.SheetBack(Overlay.ExtensionPopup, s.popupReturn)
        }
        Overlay.History -> BackTarget.SheetBack(Overlay.History, s.historyReturn)
        Overlay.Translate -> if (s.translatePicker) {
            BackTarget.SheetBack(Overlay.Translate, Overlay.Translate)
        } else {
            BackTarget.SheetBack(Overlay.Translate, s.translateReturn)
        }
        Overlay.Passwords -> BackTarget.SheetBack(Overlay.Passwords, s.passwordReturn)
        Overlay.About -> BackTarget.SheetBack(Overlay.About, s.aboutReturn)
        Overlay.ExtensionMenu -> if (s.extensionReturn == Overlay.None) {
            BackTarget.SheetClose(Overlay.ExtensionMenu)
        } else {
            BackTarget.SheetBack(Overlay.ExtensionMenu, s.extensionReturn)
        }
        Overlay.ReleaseNotes ->
            BackTarget.SheetBack(Overlay.ReleaseNotes, s.releaseNotesReturn)
    }
}

/** What a tab's translation looks like right now; kept per tab. */
private data class TabTranslation(
    /** Language Gecko detected in the document, or blank. */
    val detected: String = "",
    val detectedSupported: Boolean = true,
    /** Language the user picked to translate from; blank means the detected one. */
    val from: String = "",
    /** Target language; blank until the supported list arrives. */
    val to: String = "",
    val active: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
)

/**
 * A search engine: built in, or added by the user with a %s URL template.
 * [suggestTemplate] is the matching autocomplete endpoint, `%s` being the query;
 * engines without a usable endpoint leave it null and simply offer no network
 * suggestions.
 */
data class SearchEngine(
    val id: String,
    val name: String,
    val urlTemplate: String,
    val host: String,
    val color: Long = 0xFF2F5C69,
    val custom: Boolean = false,
    val suggestTemplate: String? = null,
)

/** History kept for the swipe-back/forward notice text only; navigation is Gecko's. */
private class History {
    val urls = mutableListOf<String>()
    var index = -1
}

class BrowserViewModel(app: Application) : AndroidViewModel(app) {

    private val application = getApplication<Application>()
    private val runtime: GeckoRuntime = ArcApplication.runtimeOf(app)
    private val prefs = app.getSharedPreferences("arc_browser", Context.MODE_PRIVATE)
    private val settingsStore = AppSettings(app)
    private val tabsManager = TabManager(runtime)
    private val historyStore = HistoryStore(app)
    val fxaSync = FxaSync(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val webExecutor by lazy { GeckoWebExecutor(runtime) }

    private val histories = HashMap<Long, History>()
    private val loadingJobs = HashMap<Long, Job>()
    private val loadStartedAt = HashMap<Long, Long>()
    private val noLoadUi = HashSet<Long>()
    private val stateBlobs = HashMap<Long, String>()
    private val lastRecoverAt = HashMap<Long, Long>()
    private val scrollY = HashMap<Long, Int>()
    /** Accumulated scroll since the pill last changed state. */
    private val scrollAcc = HashMap<Long, Int>()
    private var bootstrappedState by mutableStateOf(false)
    private var pendingIntent: Intent? = null

    /** Tabs whose visits stay out of local history, for private browsing later. */
    private val privateTabs = HashSet<Long>()

    /** Bumped whenever the history table changes, so the sheet re-reads it. */
    private var historyVersionState by mutableIntStateOf(0)

    /** True once settings, downloads and the restored tab list are in place. */
    val ready: Boolean get() = bootstrappedState

    private val zoomByHost = HashMap<String, Int>()
    private val permissionsByHost = HashMap<String, Boolean>()
    private val desktopByHost = HashMap<String, Boolean>()

    private var geckoView: GeckoView? = null
    private var nextPromptId = 1L

    // Gecko may deliver delegate callbacks off the main thread while answers come
    // from Compose on it. All prompt bookkeeping is concurrent so a burst of
    // requests can't corrupt a plain HashMap or strand a pending GeckoResult.
    private val promptObjects =
        ConcurrentHashMap<Long, GeckoSession.PromptDelegate.BasePrompt>()
    private val promptResults =
        ConcurrentHashMap<Long, GeckoResult<GeckoSession.PromptDelegate.PromptResponse>>()
    private val extensionInstallResults =
        ConcurrentHashMap<Long, GeckoResult<WebExtension.PermissionPromptResponse>>()
    private val runtimePermissionCallbacks = ConcurrentHashMap<Long, (Boolean) -> Unit>()
    /** Ids whose dismiss()/confirm() we initiated; Gecko-side dismissal is the rest. */
    private val answeringPromptIds = ConcurrentHashMap.newKeySet<Long>()
    /** Runtime permission requests held while the system dialog is already up. */
    private val pendingPermissionRequests =
        ConcurrentLinkedQueue<Pair<List<String>, (Boolean) -> Unit>>()

    private sealed class PermissionTarget {
        class Content(
            val permission: GeckoSession.PermissionDelegate.ContentPermission,
            val result: GeckoResult<Int>,
        ) : PermissionTarget()

        class Media(
            val callback: GeckoSession.PermissionDelegate.MediaCallback,
            val video: GeckoSession.PermissionDelegate.MediaSource?,
            val audio: GeckoSession.PermissionDelegate.MediaSource?,
        ) : PermissionTarget()
    }

    private val permissionTargets = HashMap<Long, PermissionTarget>()
    private val extensionObjects = HashMap<String, WebExtension>()
    private var extensionPopupSession: GeckoSession? = null
    /** Toolbar actions reported by installed add-ons, keyed by extension id. */
    private val extensionActions = HashMap<String, WebExtension.Action>()
    /** Default (non-tab) actions — Fenix clicks these, not a guessed popup URL. */
    private val defaultBrowserActions = HashMap<String, WebExtension.Action>()
    private val defaultPageActions = HashMap<String, WebExtension.Action>()
    private var popupExtensionId: String? = null
    /** Firefox-style Managed Extension detail screen. */
    var extensionDetailsId by mutableStateOf<String?>(null)
        private set
    private var extensionDetailsReturn = Overlay.Extensions

    fun openExtensionDetails(item: ExtensionItem) {
        extensionDetailsId = item.id
        extensionDetailsReturn = if (overlay == Overlay.ExtensionMenu) Overlay.Menu else overlay
        overlay = Overlay.ExtensionDetails
        compactPill = false
    }

    fun closeExtensionDetails() {
        extensionDetailsId = null
        overlay = extensionDetailsReturn
        extensionDetailsReturn = Overlay.Extensions
        compactPill = false
    }

    /* ------------------------------------------------------------- public state */

    var tabs by mutableStateOf<List<TabInfo>>(emptyList())
        private set

    var activeId by mutableStateOf(0L)
        private set

    var overlay by mutableStateOf(Overlay.None)
        private set

    /* ------------------------------------------------------------ spaces (phase 1) */

    var spaces by mutableStateOf<List<Space>>(emptyList())
        private set

    var essentials by mutableStateOf<List<Essential>>(emptyList())
        private set

    var pinNodes by mutableStateOf<List<PinNode>>(emptyList())
        private set

    var activeSpaceId by mutableStateOf(
        runCatching {
            prefs.getString("active_space_id", null)?.let { UUID.fromString(it) }
        }.getOrNull() ?: Space.PERSONAL_ID
    )
        private set

    /** Space glass tokens (gradient A→B), animatable when switching spaces. */
    var spaceC1 by mutableStateOf(DEFAULT_SPACE_C1)
        private set

    var spaceC2 by mutableStateOf(DEFAULT_SPACE_C2)
        private set

    /** Tabs belonging to the active space. */
    val activeSpaceTabs: List<TabInfo> get() = tabsOfSpace(tabs, activeSpaceId)

    /** Mozilla-account sync (spaces, essentials, pins — never passwords). */
    // `fxaSync` keeps its own state in prefs, which Compose cannot observe, so
    // mirror the parts the UI needs in real snapshot state.
    var fxaSignedIn by mutableStateOf(fxaSync.isSignedIn)
        private set
    var fxaEmail by mutableStateOf(fxaSync.email)
        private set
    var fxaAvatar by mutableStateOf(fxaSync.avatarUrl)
        private set
    var fxaDisplayName by mutableStateOf(fxaSync.displayName)
        private set
    var syncStatus by mutableStateOf("Not synced")
    var syncError by mutableStateOf<String?>(null)
        private set

    /** Set while the in-app sign-in WebView is open. */
    var fxaAuthUrl by mutableStateOf<String?>(null)
    var fxaLastError by mutableStateOf<String?>(null)
    val fxaRedirectUrl: String get() = fxaSync.redirectUrl

    fun beginFxaSignIn() {
        scope.launch(Dispatchers.IO) {
            val url = fxaSync.beginSignIn()
            withContext(Dispatchers.Main) {
                fxaAuthUrl = url
                fxaLastError = fxaSync.lastError
                if (url == null) showToast("Sign-in unavailable: ${fxaSync.lastError}")
            }
        }
    }

    fun completeFxaSignIn(code: String, state: String) {
        scope.launch(Dispatchers.IO) {
            val ok = fxaSync.completeSignIn(code, state)
            withContext(Dispatchers.Main) {
                fxaAuthUrl = null
                fxaSignedIn = fxaSync.isSignedIn
                fxaEmail = fxaSync.email
                fxaAvatar = fxaSync.avatarUrl
                fxaDisplayName = fxaSync.displayName
                fxaLastError = fxaSync.lastError
                syncStatus = if (ok) "Syncing…" else "Sign-in failed"
                showToast(if (ok) "Mozilla account connected" else "Could not sign in")
                // Signing in should visibly do something: push/pull spaces now
                // instead of waiting for the user to find the Sync button.
                if (ok) syncSpacesNow()
            }
        }
    }

    /** Opens tabs another device synced that we don't already have open. */
    private fun applySyncedTabs(records: List<TabSyncRecord>) {
        if (records.isEmpty()) return
        val openIds = tabs.map { it.id }.toMutableSet()
        val openUrls = tabs.map { pinKeyOf(it.url) }.toMutableSet()
        // Pinned tabs/folders are not "open tabs"; sync must not re-add them.
        val pinnedUrls = pinNodes.filter { it.deletedAt == null && it.type == PinType.PIN }
            .map { pinKeyOf(it.url) }.toSet()
        records.forEach { record ->
            if (record.url.isBlank()) return@forEach
            if (record.id in openIds || pinKeyOf(record.url) in openUrls) return@forEach
            if (pinKeyOf(record.url) in pinnedUrls) return@forEach
            val spaceId = if (spaces.any { it.id == record.spaceId }) record.spaceId else Space.PERSONAL_ID
            addTab(
                url = record.url,
                title = record.title.ifBlank { hostOf(record.url) },
                spaceId = spaceId,
                makeActive = false,
            )
            openUrls.add(pinKeyOf(record.url))
        }
    }

    /** Shown in Settings → Diagnostics when logcat isn't available. */
    fun diagnosticsReport(): String = buildString {
        appendLine("Active space: $activeSpaceId (${activeSpace?.name ?: "missing"})")
        appendLine("Spaces: ${spaces.size}, tabs: ${tabs.size}")
        appendLine("Essentials: ${essentials.size}, pins/folders: ${pinNodes.size}")
        appendLine("Pin save: ${BrowserFiles.lastPinSave}")
        appendLine("Pin load: ${BrowserFiles.lastPinLoad}")
        appendLine("Pin writes (newest last):")
        BrowserFiles.pinWriteLog().forEach { appendLine("  $it") }
        appendLine("active_space_id pref: ${prefs.getString("active_space_id", null)}")
        appendLine("Signed in: ${fxaSync.isSignedIn}")
        appendLine("Sync status: $syncStatus")
        appendLine("Sync error: ${syncError ?: fxaSync.lastError ?: "none"}")
    }

    fun syncSpacesNow() {
        if (!fxaSync.isSignedIn) {
            syncStatus = "Not synced"
            return
        }
        syncError = null
        syncStatus = "Syncing…"
        scope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val snapshot = SpaceSyncSnapshot(
                spaces = spaces,
                essentials = essentials,
                pinNodes = pinNodes,
                // Private tabs are deliberately excluded — never sync them.
                tabs = tabs.filter { !it.isPrivate && it.url.isNotBlank() }.map {
                    TabSyncRecord(it.id, it.url, it.title, it.spaceId, now)
                },
                updatedAt = now,
            )
            val merged = fxaSync.syncNow(snapshot)
            withContext(Dispatchers.Main) {
                if (merged != null) {
                    spaces = merged.spaces
                    essentials = merged.essentials
                    // Pins/folders are a LOCAL, proven store. Sync currently
                    // only exchanges spaces/essentials/tabs; it must never
                    // overwrite or persist an empty `pinNodes` tree here.
                    persistSpaces(); persistEssentials()
                    applySyncedTabs(merged.tabs)
                    syncStatus = "Synced just now"
                    showToast("Spaces synced")
                } else {
                    syncStatus = "Sync failed"
                    syncError = fxaSync.lastError
                }
            }
        }
    }

    fun signOutFxa() {
        fxaSync.signOut()
        fxaSignedIn = false
        fxaEmail = null
        fxaAvatar = null
        fxaDisplayName = null
        fxaLastError = null
        syncError = null
        syncStatus = "Not synced"
    }

    /* ------------------------------------------------------------ containers */

    var containers by mutableStateOf(loadContainers())
        private set

    fun containerFor(key: String): BrowserContainer =
        containers.firstOrNull { it.key == key } ?: DefaultContainers.first()

    fun addContainer(name: String, color: Long = 0xFF5B6B7A): BrowserContainer {
        val key = "custom-" + java.util.UUID.randomUUID().toString().take(8)
        val item = BrowserContainer(key, name.ifBlank { "Container" }, color)
        containers = containers + item
        persistContainers()
        return item
    }

    fun renameContainer(key: String, name: String) {
        if (name.isBlank()) return
        containers = containers.map { if (it.key == key) it.copy(name = name.trim()) else it }
        persistContainers()
    }

    fun deleteContainer(key: String) {
        if (key == "none" || containers.size <= 1) return
        containers = containers.filter { it.key != key }
        // Detach from any spaces using it.
        spaces = spaces.map { if (it.container == key) it.copy(container = "none") else it }
        persistSpaces()
        persistContainers()
    }

    private fun loadContainers(): List<BrowserContainer> {
        val raw = application.getSharedPreferences("horizen_containers", Context.MODE_PRIVATE)
            .getString("list", null) ?: return DefaultContainers
        return try {
            val arr = org.json.JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val key = o.optString("key")
                    if (key.isBlank()) continue
                    add(BrowserContainer(key, o.optString("name"), o.optLong("color"), o.optString("icon")))
                }
            }.ifEmpty { DefaultContainers }
        } catch (_: Throwable) {
            DefaultContainers
        }
    }

    private fun persistContainers() {
        val arr = org.json.JSONArray().apply {
            containers.forEach {
                put(org.json.JSONObject().apply {
                    put("key", it.key); put("name", it.name); put("color", it.color); put("icon", it.icon)
                })
            }
        }
        application.getSharedPreferences("horizen_containers", Context.MODE_PRIVATE)
            .edit().putString("list", arr.toString()).apply()
    }

    /** Set when the search sheet is expanded (58% → 78% height). */
    var searchExpanded by mutableStateOf(false)

    /** Plus-pill long-press chooser; hides the nav pill while open. */
    var plusChooserOpen by mutableStateOf(false)

    /**
     * Pinned tabs of the current space (pins + folders, tree form).
     * [PinNode]s for a space are those with matching [PinNode.spaceId].
     */
    val pinsOfActiveSpace: List<PinNode> get() = pinNodes.filter { it.spaceId == activeSpaceId && it.deletedAt == null }

    val activeSpace: Space? get() = spaces.firstOrNull { it.id == activeSpaceId && it.deletedAt == null }

    /** Spaces in the user's chosen order; an explicit sortIndex wins. */
    val spacesSorted: List<Space> get() = spaces.filter { it.deletedAt == null }
        .sortedWith(compareBy<Space> { it.sortIndex }.thenByDescending { it.updatedAt })

    /** Switch the active space; rethemes the sheet glass tokens. */
    fun switchSpace(id: UUID) {
        val target = spaces.firstOrNull { it.id == id } ?: return
        activeSpaceId = id
        prefs.edit().putString("active_space_id", id.toString()).apply()
        spaceC1 = target.colorA.takeIf { it != 0L } ?: DEFAULT_SPACE_C1
        spaceC2 = target.colorB.takeIf { it != 0L } ?: DEFAULT_SPACE_C2
        // Show a tab from the space we just entered, not the previous space's tab.
        tabsOfSpace(id).firstOrNull()?.let { selectTab(it.id) }
        persistSpaces()
    }

    /** Creates a space and persists it. Returns the new space. */
    fun createSpace(name: String, letter: String, colorA: Long, colorB: Long, icon: String = SpaceIconNone, container: String = "none"): Space {
        val space = Space(
            id = UUID.randomUUID(),
            name = name,
            letter = letter,
            colorA = colorA,
            colorB = colorB,
            icon = icon,
            container = container,
            sortIndex = spacesSorted.size,
        )
        spaces = spaces + space
        persistSpaces()
        return space
    }

    /** Renames / re-icons / re-colours a space (the space manager). */
    fun updateSpace(
        id: UUID,
        name: String? = null,
        letter: String? = null,
        icon: String? = null,
        container: String? = null,
        colorA: Long? = null,
        colorB: Long? = null,
    ) {
        spaces = spaces.map { s ->
            if (s.id != id) s else s.copy(
                name = name?.takeIf { it.isNotBlank() } ?: s.name,
                letter = letter?.takeIf { it.isNotBlank() } ?: s.letter,
                icon = icon ?: s.icon,
                container = container ?: s.container,
                colorA = colorA ?: s.colorA,
                colorB = colorB ?: s.colorB,
                updatedAt = System.currentTimeMillis(),
            )
        }
        if (id == activeSpaceId) {
            val current = spaces.firstOrNull { it.id == id }
            if (current != null) {
                spaceC1 = current.colorA
                spaceC2 = current.colorB
            }
        }
        persistSpaces()
    }

    /** Moves a space left/right in the order (drag/reorder in the space manager). */
    fun moveSpace(id: UUID, delta: Int) {
        val ordered = spacesSorted.map { it.id }.toMutableList()
        val from = ordered.indexOf(id)
        val to = (from + delta).coerceIn(0, ordered.lastIndex)
        if (from < 0 || from == to) return
        ordered.removeAt(from)
        ordered.add(to, id)
        val ranks = ordered.withIndex().associate { it.value to it.index }
        spaces = spaces.map { if (it.id in ranks) it.copy(sortIndex = ranks.getValue(it.id)) else it }
        persistSpaces()
    }

    /** Full space theme: 1–3 stops, angle, blur, grain, preset. */
    fun updateSpaceTheme(
        id: UUID,
        colorA: Long,
        colorB: Long,
        colorC: Long? = null,
        gradientAngle: Float = 0f,
        blur: Float = 0f,
        grain: Float = 0f,
        themePreset: String? = null,
    ) {
        spaces = spaces.map { s ->
            if (s.id == id) s.copy(
                colorA = colorA, colorB = colorB, colorC = colorC,
                gradientAngle = gradientAngle, blur = blur, grain = grain,
                themePreset = themePreset, updatedAt = System.currentTimeMillis(),
            ) else s
        }
        persistSpaces()
    }

    /** Toggles whether a space's pins are shown in the expanded list. */
    fun toggleSpaceCollapsed(id: UUID) {
        spaces = spaces.map { if (it.id == id) it.copy(collapsed = !it.collapsed) else it }
        persistSpaces()
    }

    /** Soft-deletes a space; its tabs and pins are preserved for restore. */
    fun deleteSpace(id: UUID) {
        val space = spaces.firstOrNull { it.id == id } ?: return
        if (space.deletedAt != null) return
        spaces = spaces.map { if (it.id == id) it.copy(deletedAt = System.currentTimeMillis()) else it }
        pinNodes = pinNodes.map { n ->
            if (n.spaceId == id && n.deletedAt == null) n.copy(deletedAt = System.currentTimeMillis()) else n
        }
        if (activeSpaceId == id) {
            activeSpaceId = spacesSorted.firstOrNull()?.id ?: Space.PERSONAL_ID
            prefs.edit().putString("active_space_id", activeSpaceId.toString()).apply()
        }
        persistSpaces()
        persistPinNodes("delete-space")
    }

    fun persistSpaces() {
        val snapshot = spaces
        scope.launch(Dispatchers.IO) { BrowserFiles.saveSpaces(application, snapshot) }
    }

    /* ------------------------------------------------------------ essentials (phase 1) */

    /** Essentials of the active space only — each space has its own row. */
    val essentialsSorted: List<Essential>
        get() = essentials.filter { it.deletedAt == null && it.spaceId == activeSpaceId }
            .sortedBy { it.sortIndex }

    /** The active tab's Essential in the current space, if it has one. */
    val activeTabEssential: Essential?
        get() {
            val key = activePinKey
            return essentials.firstOrNull {
                it.deletedAt == null && it.spaceId == activeSpaceId && pinKeyOf(it.url) == key
            }
        }

    /** Adds an essential to [spaceId]; false when the [Essential.MAX] cap is reached. */
    fun createEssential(url: String, title: String, spaceId: java.util.UUID = activeSpaceId): Boolean {
        val key = pinKeyOf(url)
        if (key.isBlank()) return false
        if (essentials.any {
                it.deletedAt == null && it.spaceId == spaceId && pinKeyOf(it.url) == key
            }) return false
        if (essentials.count { it.deletedAt == null && it.spaceId == spaceId } >= Essential.MAX) return false
        essentials = essentials + Essential(
            id = UUID.randomUUID(),
            spaceId = spaceId,
            url = url,
            title = title,
        )
        persistEssentials()
        return true
    }

    /** Reorders two essentials inside the active space (drag-to-reorder). */
    fun moveEssential(from: Int, to: Int) {
        val ordered = essentialsSorted.toMutableList()
        if (from !in ordered.indices || to !in ordered.indices || from == to) return
        ordered.add(to, ordered.removeAt(from))
        val slots = ordered.withIndex().associate { it.value.id to it.index }
        val now = System.currentTimeMillis()
        essentials = essentials.map { item ->
            val index = slots[item.id]
            if (index != null && item.spaceId == activeSpaceId && item.sortIndex != index) {
                item.copy(sortIndex = index, updatedAt = now)
            } else item
        }
        persistEssentials()
    }

    /** Soft-deletes an essential. */
    fun removeEssential(id: UUID) {
        essentials = essentials.map { if (it.id == id) it.copy(deletedAt = System.currentTimeMillis()) else it }
        persistEssentials()
    }

    fun persistEssentials() {
        val snapshot = essentials
        scope.launch(Dispatchers.IO) { BrowserFiles.saveEssentials(application, snapshot) }
    }

    /* ------------------------------------------------------------ pin nodes (phase 1) */

    private fun pinDepth(id: UUID?): Int = pinDepth(pinNodes, id)

    /**
     * Adds a pin node in the active space. Returns the node, or null when the
     * parent is not a folder or the [PinNode.MAX_DEPTH] limit is exceeded.
     */
    fun addPinNode(
        type: PinType,
        url: String = "",
        title: String = "",
        parentId: UUID? = null,
    ): PinNode? {
        val parent = pinNodes.firstOrNull { it.id == parentId }
        if (parentId != null) {
            if (parent == null || parent.deletedAt != null || parent.type != PinType.FOLDER) return null
            if (parent.depth + 1 > PinNode.MAX_DEPTH) return null
        }
        val node = PinNode(
            id = UUID.randomUUID(),
            spaceId = activeSpaceId,
            parentId = parentId,
            type = type,
            url = if (type == PinType.PIN) url else "",
            title = title,
            depth = parent?.depth?.plus(1) ?: 0,
        )
        pinNodes = pinNodes + node
        persistPinNodes()
        return node
    }

    /** Creates a folder inside [parentId] (or top level of the space). */
    fun createFolder(parentId: UUID?): PinNode? =
        addPinNode(PinType.FOLDER, parentId = parentId, title = "New folder")

    /** Toggles a folder's collapsed state. */
    fun toggleFolder(id: UUID) {
        val node = pinNodes.firstOrNull { it.id == id } ?: return
        pinNodes = pinNodes.map {
            if (it.id == id) it.copy(collapsed = !it.collapsed, updatedAt = System.currentTimeMillis()) else it
        }
        persistPinNodes()
    }

    /** Soft-deletes a pin node. */
    fun deletePinNode(id: UUID) {
        pinNodes = pinNodes.map {
            if (it.id == id && it.deletedAt == null) it.copy(deletedAt = System.currentTimeMillis()) else it
        }
        persistPinNodes()
    }

    /** Sets a folder/pin icon (Zen-style; emoji or SVG key), null clears it. */
    fun setPinIcon(id: UUID, icon: String?) {
        pinNodes = pinNodes.map {
            if (it.id == id && it.deletedAt == null) it.copy(icon = icon, updatedAt = System.currentTimeMillis()) else it
        }
        persistPinNodes()
    }

    /** Renames a pin node (and folders). */
    fun renamePinNode(id: UUID, title: String) {
        pinNodes = pinNodes.map {
            if (it.id == id && it.deletedAt == null && title.isNotBlank()) {
                it.copy(title = title, updatedAt = System.currentTimeMillis())
            } else it
        }
        persistPinNodes()
    }

    /** Reorders the top level of the active space (drag-to-reorder in the sheet). */
    fun movePinNode(fromIndex: Int, toIndex: Int) {
        val topLevel = pinNodes.filter { it.spaceId == activeSpaceId && it.parentId == null && it.deletedAt == null }
        if (fromIndex !in topLevel.indices || toIndex !in 0..topLevel.size) return
        if (fromIndex == toIndex) return
        val ids = topLevel.map { it.id }.toMutableList()
        val item = ids.removeAt(fromIndex)
        ids.add(toIndex, item)
        pinNodes = pinNodes.map { n ->
            val idx = ids.indexOf(n.id)
            if (idx >= 0 && n.sortIndex != idx) n.copy(sortIndex = idx, updatedAt = System.currentTimeMillis()) else n
        }
        persistPinNodes()
    }

    /** Small file, write synchronously so a quick kill can't lose folders. */
    /** Same fire-and-forget IO write as persistEssentials(). */
    fun persistPinNodes(source: String = "mutation") {
        val snapshot = pinNodes
        scope.launch(Dispatchers.IO) { BrowserFiles.savePinNodes(application, snapshot, source) }
    }

    /* ------------------------------------------------------------ pins */

    var pins by mutableStateOf<List<PinRecord>>(emptyList())
        private set

    /** Tabs that belong to a space; used by the search sheet and the tab switcher. */
    fun tabsOfSpace(spaceId: UUID): List<TabInfo> = tabs.filter { it.spaceId == spaceId }

    /** Normalises a URL to `scheme://host`; "" when it isn't a navigable page. */
    fun originOf(url: String): String {
        val t = url.trim()
        if (t.isBlank()) return ""
        return runCatching {
            val uri = android.net.Uri.parse(t)
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return ""
            val host = uri.host?.lowercase(Locale.US) ?: return ""
            if (scheme != "http" && scheme != "https") return ""
            if (host.isBlank()) return ""
            "$scheme://$host"
        }.getOrDefault("")
    }

    val activeOrigin: String get() = originOf(activeTab?.url.orEmpty())

    /**
     * Canonical pin key: scheme + host + path + query, no fragment. Trailing
     * slashes are normalised so the same page cannot be pinned twice, while
     * different paths on the same host stay distinct.
     */
    fun pinKeyOf(url: String): String {
        val t = url.trim()
        if (t.isBlank()) return ""
        return runCatching {
            val uri = android.net.Uri.parse(t)
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return ""
            val host = uri.host?.lowercase(Locale.US) ?: return ""
            if (scheme != "http" && scheme != "https") return ""
            var path = uri.path.orEmpty()
            if (path.length > 1 && path.endsWith("/")) path = path.dropLast(1)
            val query = uri.query.orEmpty()
            buildString {
                append(scheme).append("://").append(host).append(path)
                if (query.isNotEmpty()) append('?').append(query)
            }
        }.getOrDefault("")
    }

    val activePinKey: String get() = pinKeyOf(activeTab?.url.orEmpty())

    val isActiveTabPinned: Boolean
        get() = activePinKey.isNotEmpty() && pins.any { it.key == activePinKey }

    fun togglePinForActiveUrl(): Boolean {
        val url = activeTab?.url.orEmpty()
        val key = pinKeyOf(url)
        if (key.isBlank()) return false
        val existing = pins.firstOrNull { it.key == key }
        pins = if (existing != null) {
            pins - existing
        } else {
            val title = activeTab?.title?.ifBlank { key } ?: key
            pins + listOf(PinRecord(key, url, title))
        }
        persistPins()
        return pins.any { it.key == key }
    }

    fun unpin(key: String) {
        if (pins.none { it.key == key }) return
        pins = pins.filterNot { it.key == key }
        persistPins()
    }

    /** Moves a pin from one index to another; drag-to-reorder in the search sheet. */
    fun movePin(fromIndex: Int, toIndex: Int) {
        if (fromIndex !in pins.indices || toIndex !in pins.indices) return
        if (fromIndex == toIndex) return
        pins = pins.toMutableList().also { list ->
            val item = list.removeAt(fromIndex)
            list.add(toIndex, item)
        }
    }

    /** Switches to the pinned tab if that URL is already open; otherwise opens a new tab. */
    fun openPin(pin: PinRecord) {
        val key = pin.key
        val currentId = activeId
        val target = tabs.firstOrNull { it.id == currentId && pinKeyOf(it.url) == key }
            ?: tabs.firstOrNull { it.id != currentId && pinKeyOf(it.url) == key }
        if (target != null) {
            selectTab(target.id)
            return
        }
        val id = addTab(url = pin.url, title = pin.title)
        closeOverlay()
        expandPill()
        syncZoomForActive()
    }

    /**
     * Taps a [PinNode] or a page in the expanded sheet: switches to the space
     * and opens the URL as a new tab in that space (or selects the open one).
     */
    fun openTabInSpace(spaceId: UUID, url: String, title: String = ""): Boolean {
        if (spaces.none { it.id == spaceId }) return false
        switchSpace(spaceId)
        val key = pinKeyOf(url)
        activeSpaceTabs.firstOrNull { pinKeyOf(it.url) == key }?.let {
            selectTab(it.id)
            closeOverlay()
            return true
        }
        val id = addTab(url = url, title = title, spaceId = spaceId)
        selectTab(id)
        closeOverlay()
        return true
    }

    /** Tapping an open tab in the sheet switches to it. */
    fun openTabOfSpace(spaceId: UUID, id: Long) {
        if (spaces.none { it.id == spaceId }) return
        switchSpace(spaceId)
        selectTab(id)
        closeOverlay()
    }

    private fun restorePins() {
        // restoreSpaces() already loaded the current pin/folder tree. Legacy
        // migration must never overwrite it with the old flat pin list.
        if (pinNodes.isNotEmpty()) return
        val loaded = BrowserFiles.loadPins(application)
        if (loaded.isEmpty()) return
        // Promote legacy origin pins to URL keys and drop duplicates (first wins).
        val seen = HashSet<String>()
        pins = loaded.mapNotNull { pin ->
            val key = pinKeyOf(pin.url).ifBlank { pin.key }
            if (key.isBlank() || !seen.add(key)) null else pin.copy(key = key)
        }
        // Phase 1 migration: active essentials come first (hard cap [Essential.MAX]),
        // extras stay as pins in the default space.
        if (essentials.isEmpty()) {
            val (migrated, extras) = migrateLegacyPins(pins)
            if (migrated.isNotEmpty()) {
                essentials = migrated
                persistEssentials()
            }
            if (extras.isNotEmpty()) {
                pinNodes = extras
                persistPinNodes("restore-migration")
            }
        }
    }

    fun persistPins() {
        val snapshot = pins
        scope.launch(Dispatchers.IO) {
            BrowserFiles.savePins(application, snapshot)
        }
    }

    /* ------------------------------------------------------------ end pins */


    private var accountReturn = Overlay.Menu
    private var downloadsReturn = Overlay.Menu
    private var extensionsReturn = Overlay.Menu
    private var extensionReturn = Overlay.Menu
    private var historyReturn = Overlay.Menu
    private var translateReturn = Overlay.Menu
    private var passwordReturn = Overlay.Menu
    private var aboutReturn = Overlay.Settings
    private var releaseNotesReturn = Overlay.Settings
    private var popupReturn = Overlay.None

    var appearanceMode by mutableStateOf(
        prefs.getString("appearance_mode", null)
            ?: if (prefs.getBoolean("dark", false)) "dark" else "system"
    )
        private set

    var systemDark by mutableStateOf(false)
        private set

    val oledMode: Boolean get() = appearanceMode == "oled"

    val darkMode: Boolean get() = appearanceMode == "dark" || oledMode ||
        (appearanceMode == "system" && systemDark)

    fun updateSystemDark(dark: Boolean) {
        systemDark = dark
        syncWebColorScheme()
    }

    /** GeckoView 161: web content follows the app's light/dark choice. */
    private fun syncWebColorScheme() {
        runCatching {
            runtime.settings.setPreferredColorScheme(
                if (darkMode) GeckoRuntimeSettings.COLOR_SCHEME_DARK
                else GeckoRuntimeSettings.COLOR_SCHEME_LIGHT,
            )
        }
    }

    /** Frosted glass mode: auto | on | off | v1 (previous design). */
    var frostedGlassMode by mutableStateOf(
        prefs.getString("frosted_glass_mode", "auto") ?: "auto"
    )
        private set

    /** Effective frost: Auto turns on only when the device supports window blur. */
    val frostedGlass: Boolean get() = when (frostedGlassMode) {
        "off" -> false
        "auto" -> crossWindowBlurSupported
        else -> true
    } && !reduceTransparency

    /** True for the previous (v1) snapshot-era glass look. */
    val glassV1: Boolean get() = frostedGlassMode == "v1"

    var reduceTransparency by mutableStateOf(prefs.getBoolean("reduce_transparency", false))
        private set

    fun updateReduceTransparency(value: Boolean) {
        reduceTransparency = value
        prefs.edit().putBoolean("reduce_transparency", value).apply()
        scope.launch {
            withContext(Dispatchers.IO) { settingsStore.setReduceTransparency(value) }
        }
    }

    val crossWindowBlurSupported: Boolean get() =
        android.os.Build.VERSION.SDK_INT >= 31 && isCrossWindowBlurEnabled()

    private fun isCrossWindowBlurEnabled(): Boolean = runCatching {
        val wm = application.getSystemService(android.content.Context.WINDOW_SERVICE) as? android.view.WindowManager
        wm?.isCrossWindowBlurEnabled ?: false
    }.getOrDefault(false)

    fun updateFrostedGlassMode(mode: String) {
        frostedGlassMode = mode
        prefs.edit().putString("frosted_glass_mode", mode).apply()
        scope.launch {
            withContext(Dispatchers.IO) { settingsStore.setFrostedGlassMode(mode) }
        }
    }

    var accentKey by mutableStateOf("dynamic")
        private set

    var openLinksMode by mutableStateOf(
        prefs.getString("open_links_mode", null) ?: "on"
    )
        private set

    /** Requested Gecko locale; applied at startup, fully effective after restart. */
    var appLocale by mutableStateOf(prefs.getString("app_locale", "en-US") ?: "en-US")
        private set

    /** DNS-over-HTTPS is on by default; a restart applies a change. */
    var dohEnabled by mutableStateOf(prefs.getBoolean("doh_enabled", true))
        private set

    fun updateDohEnabled(value: Boolean) {
        dohEnabled = value
        prefs.edit().putBoolean("doh_enabled", value).apply()
        showToast("DNS-over-HTTPS will apply after a restart")
    }

    /** Advanced, site-breaking fingerprint resistance; off unless opted in. */
    var resistFingerprinting by mutableStateOf(prefs.getBoolean("resist_fingerprinting", false))
        private set

    fun updateResistFingerprinting(value: Boolean) {
        resistFingerprinting = value
        prefs.edit().putBoolean("resist_fingerprinting", value).apply()
        showToast("Fingerprint resistance will apply after a restart")
    }

    /** GeckoView 161 privacy controls. */
    var queryStripping by mutableStateOf(prefs.getBoolean("query_stripping", true))
        private set
    var safeBrowsingV5 by mutableStateOf(prefs.getBoolean("safe_browsing_v5", true))
        private set
    var lnaBlocking by mutableStateOf(prefs.getBoolean("lna_blocking", false))
        private set

    fun updateQueryStripping(value: Boolean) {
        queryStripping = value
        prefs.edit().putBoolean("query_stripping", value).apply()
        applyContentBlocking()
    }

    fun updateSafeBrowsingV5(value: Boolean) {
        safeBrowsingV5 = value
        prefs.edit().putBoolean("safe_browsing_v5", value).apply()
        applyContentBlocking()
    }

    fun updateLnaBlocking(value: Boolean) {
        lnaBlocking = value
        prefs.edit().putBoolean("lna_blocking", value).apply()
        runCatching {
            runtime.settings.setLnaEnabled(value)
            runtime.settings.setLnaBlocking(value)
            runtime.settings.setLnaBlockTrackers(value)
        }
    }


    fun updateAppLocale(tag: String) {
        appLocale = tag
        prefs.edit().putString("app_locale", tag).apply()
        runCatching { runtime.settings.locales = arrayOf(tag) }
        showToast("Language will fully apply after a restart")
    }

    /** Subfolder under the Downloads collection; "" = the Download root. */
    var downloadSubfolder by mutableStateOf("")
        private set

    /** Non-null when a newer release is available; cleared on install/ignore. */
    var downloadsDonePulse by mutableIntStateOf(0)
        private set

    /** Haptic acknowledgements for gestures/actions; default on. */
    var hapticFeedback by mutableStateOf(true)
        private set

    var updateInfo by mutableStateOf<UpdateInfo?>(null)
        private set

    /** -1 = not downloading; [0,1] = progress fraction. */
    var updateProgress by mutableFloatStateOf(-1f)
        private set

    /** Current settings sub-page route — hub by default. */
    var settingsRoute by mutableStateOf("hub")
        private set

    /**
     * Translate's one-level language picker ("from"/"to"/null). Hoisted out of
     * the screen so `backTarget()` can pop the picker before the overlay.
     */
    var translatePicker by mutableStateOf<String?>(null)

    /** Switch settings to a sub-page (or "hub" to return to the category menu). */
    fun updateSettingsRoute(route: String) { settingsRoute = route }

    var updateIgnored by mutableStateOf(false)

    /** Pinnable from Settings: check for updates on cold start; default on. */
    var updateChannel by mutableStateOf(prefs.getString("update_channel", "beta") ?: "beta")
        private set

    var checkOnLaunch by mutableStateOf(prefs.getBoolean("check_on_launch", true))
        private set

    private var engineOrderState by mutableStateOf<List<String>>(emptyList())

    private var disabledEnginesState by mutableStateOf<Set<String>>(emptySet())

    private var engineOrderInitialized = false

    /** Local-history suggestions in the search sheet; default on for convenience. */
    var historySuggestionsEnabled by mutableStateOf(prefs.getBoolean("history_suggestions", true))
        private set

    fun updateHistorySuggestions(value: Boolean) {
        historySuggestionsEnabled = value
        prefs.edit().putBoolean("history_suggestions", value).apply()
        if (!value) {
            historySuggestions = emptyList()
        } else if (searchText.isNotBlank()) {
            historySuggestions = historyStore.suggest(searchText, 4)
        }
    }

    var suggestionsEnabled by mutableStateOf(true)
        private set

    /** Experimental: stacked vertical tab preview instead of the horizontal fan. */
    var verticalTabStack by mutableStateOf(prefs.getBoolean("vertical_tab_stack", false))
        private set

    fun updateVerticalTabStack(value: Boolean) {
        verticalTabStack = value
        prefs.edit().putBoolean("vertical_tab_stack", value).apply()
    }

    /** Auto-focus the search field and open the keyboard when Search opens. */
    var autoOpenKeyboard by mutableStateOf(prefs.getBoolean("auto_open_keyboard", true))
        private set

    fun updateAutoOpenKeyboard(value: Boolean) {
        autoOpenKeyboard = value
        prefs.edit().putBoolean("auto_open_keyboard", value).apply()
    }

    var compactPill by mutableStateOf(false)
        private set

    /** 0..1 pull-to-refresh progress; drives the pill's rotating reload icon. */
    var pullRefresh by mutableFloatStateOf(0f)

    /** True while the tab stack is being pulled up by hand. */
    var tabsScrubbing by mutableStateOf(false)

    /** Release velocity of a tab-stack scrub, consumed by the opening spring. */
    var tabReleaseVelocity by mutableFloatStateOf(0f)

    var zoom by mutableStateOf(100)
        private set

    /** The active tab's desktop-site setting; the menu toggle reads this. */
    val desktopSite: Boolean get() = activeTab?.desktopMode == true

    var searchText by mutableStateOf("")
        private set

    var suggestions by mutableStateOf<List<String>>(emptyList())
        private set

    /** History rows that match what is typed in the search field, best first. */
    var historySuggestions by mutableStateOf<List<Visit>>(emptyList())
        private set

    var toastMessage by mutableStateOf<String?>(null)
        private set

    var navNotice by mutableStateOf<NavNotice?>(null)
        private set

    var tabSwitch by mutableStateOf<TabSwitch?>(null)
        private set

    var settingsSearch by mutableStateOf("")
        private set

    var searchEngineId by mutableStateOf(prefs.getString("search_engine", "duckduckgo") ?: "duckduckgo")
        private set

    var customEngines by mutableStateOf(readCustomEngines())
        private set

    // ---- downloads --------------------------------------------------------

    var downloads by mutableStateOf<List<DownloadItem>>(emptyList())
        private set

    var pendingDownload by mutableStateOf<PendingDownload?>(null)
        private set

    var contextMenu by mutableStateOf<ContextMenuState?>(null)
        private set

    var flight by mutableStateOf<DownloadFlight?>(null)
        private set

    var chipPulse by mutableStateOf(0)
        private set

    private var nextDownloadId = 1L

    // ---- prompts and permissions -----------------------------------------

    var browserPrompt by mutableStateOf<BrowserPromptState?>(null)
        private set

    var permissionPrompt by mutableStateOf<PermissionPromptState?>(null)
        private set

    var androidPermissionRequest by mutableStateOf<AndroidPermissionRequest?>(null)
        private set

    var filePickerRequest by mutableStateOf<FilePickerRequest?>(null)
        private set

    /**
     * A popup waiting on the user's answer. Hosted in the pill's footprint for a
     * few seconds; silence means no.
     */
    var popupBlocked by mutableStateOf<PopupNotice?>(null)
        private set

    /** The text-selection action bar, when Gecko has a live selection. */
    var selectionState by mutableStateOf<SelectionState?>(null)
        private set

    private var selectionObject: GeckoSession.SelectionActionDelegate.Selection? = null
    private var selectionTabId = -1L

    // ---- privacy ----------------------------------------------------------

    /** Strict tracking protection; standard is the default. */
    var etpStrict by mutableStateOf(false)
        private set

    var cookieBannerHandling by mutableStateOf(false)
        private set

    /** Trackers blocked on the active page, shown on the shield. */
    var blockedCount by mutableStateOf(0)
        private set

    /** Custom tracking protection uses explicit Gecko anti-tracking flags. */
    var customTracking by mutableStateOf(prefs.getBoolean("custom_tracking", false))
        private set
    var trackingFlags by mutableIntStateOf(
        prefs.getInt(
            "tracking_flags",
            ContentBlocking.AntiTracking.DEFAULT or
                ContentBlocking.AntiTracking.CRYPTOMINING or
                ContentBlocking.AntiTracking.FINGERPRINTING,
        )
    )
        private set

    /** Link taps inside pages open in a private tab. */
    var openLinksInPrivate by mutableStateOf(prefs.getBoolean("open_links_private", false))
        private set
    /** Screenshots are blocked by default; opt in only if you want them. */
    var allowPrivateScreenshots by mutableStateOf(prefs.getBoolean("private_screenshots", false))
        private set

    private val trackingExceptions = HashSet<String>()
    private val blockedByHost = HashMap<String, Int>()
    val trackingExceptionHosts: Set<String> get() = trackingExceptions.toSet()
    fun blockedForHost(host: String): Int = blockedByHost[host] ?: 0

    fun updateCustomTracking(enabled: Boolean) {
        customTracking = enabled
        prefs.edit().putBoolean("custom_tracking", enabled).apply()
        applyContentBlocking()
    }

    fun updateTrackingFlags(flags: Int) {
        trackingFlags = flags
        prefs.edit().putInt("tracking_flags", flags).apply()
        applyContentBlocking()
    }

    fun toggleFingerprintingProtection() {
        val flag = ContentBlocking.AntiTracking.FINGERPRINTING
        updateTrackingFlags(trackingFlags xor flag)
    }

    fun removeTrackingException(host: String) {
        trackingExceptions.remove(host)
        scope.launch { settingsStore.setTrackingException(host, exempt = false) }
    }

    fun updateOpenLinksInPrivate(value: Boolean) {
        openLinksInPrivate = value
        prefs.edit().putBoolean("open_links_private", value).apply()
    }

    fun updatePrivateScreenshots(value: Boolean) {
        allowPrivateScreenshots = value
        prefs.edit().putBoolean("private_screenshots", value).apply()
        showToast("Screenshot setting applies immediately")
    }

    private val blockedByTab = HashMap<Long, Int>()
    private val popupDismissJobs = ConcurrentHashMap<Long, Job>()
    private val offlineRetries = HashMap<Long, Int>()
    private val offlineFailedUrl = HashMap<Long, String>()
    private val offlineJobs = HashMap<Long, Job>()
    private val errorToastSkip = HashSet<Long>()

    // ---- find in page -----------------------------------------------------

    var findOpen by mutableStateOf(false)
        private set

    var findQuery by mutableStateOf("")
        private set

    /** 1-based index of the highlighted match, and how many there are. */
    var findCurrent by mutableStateOf(0)
        private set

    var findTotal by mutableStateOf(0)
        private set

    var findFound by mutableStateOf(false)
        private set

    /** Bumped on every request so a slow reply can't overwrite a newer one. */
    private var findGeneration = 0

    // ---- translate --------------------------------------------------------

    /** Runtime-wide translation support, fetched once and cached. */
    var translateEngineSupported by mutableStateOf(true)
        private set

    var translateSupportLoading by mutableStateOf(false)
        private set

    var translateSupportLoaded by mutableStateOf(false)
        private set

    var translateFromLanguages by mutableStateOf<List<TranslateLanguage>>(emptyList())
        private set

    var translateToLanguages by mutableStateOf<List<TranslateLanguage>>(emptyList())
        private set

    /** Per-tab translation state; a snapshot map so sheets recompose. */
    private val translations = mutableStateMapOf<Long, TabTranslation>()

    // ---- extensions -------------------------------------------------------

    var extensions by mutableStateOf<List<ExtensionItem>>(emptyList())
        private set

    var extensionBadge by mutableStateOf(false)
        private set

    var extensionPopupTitle by mutableStateOf("")
        private set

    // ---- page state -------------------------------------------------------

    var fullscreen by mutableStateOf(false)
        private set

    /** Bumped when a fresh page load starts; Root snaps its scale to 0.92. */
    var loadZoomStart by mutableStateOf(0)
        private set

    /** Bumped when that load finishes; Root tweens its scale back to 1. */
    var loadZoomEnd by mutableStateOf(0)
        private set

    val pipLoading: Boolean get() = activeTab?.isLoading == true

    val activeDownloads: List<DownloadItem>
        get() = downloads.filter { it.status == DownloadStatus.Downloading }

    /** 2..100, the average progress of everything currently downloading. */
    val downloadRingProgress: Int
        get() {
            val active = activeDownloads
            if (active.isEmpty()) return 100
            val sum = active.sumOf { d ->
                if (d.size > 0) d.done.toDouble() / d.size.toDouble() else 0.05
            }
            return (sum / active.size * 100).toInt().coerceIn(2, 100)
        }

    val downloadSummary: String
        get() {
            if (downloads.isEmpty()) return "Nothing downloaded yet"
            val active = activeDownloads
            if (active.isNotEmpty()) {
                return "${active.size} downloading · $downloadRingProgress% overall"
            }
            val done = downloads.filter { it.status == DownloadStatus.Done }
            val paused = downloads.count { it.status == DownloadStatus.Paused }
            val failed = downloads.count { it.status == DownloadStatus.Failed }
            val canceled = downloads.count { it.status == DownloadStatus.Canceled }
            if (done.isEmpty() && paused == 0 && failed == 0) {
                return "${downloads.size} canceled"
            }
            val total = done.sumOf { it.size }
            val tail = buildString {
                if (paused > 0) append(" · $paused paused")
                if (failed > 0) append(" · $failed failed")
                if (canceled > 0) append(" · $canceled canceled")
            }
            return "${done.size} file${if (done.size == 1) "" else "s"} · ${formatBytes(total)}$tail"
        }

    val engines: List<SearchEngine>
        get() = computeOrderedEngines().filter { it.id !in disabledEnginesState }

    fun allEngines(): List<SearchEngine> = computeOrderedEngines()

    fun isEngineEnabled(id: String): Boolean = id !in disabledEnginesState

    private fun computeOrderedEngines(): List<SearchEngine> {
        if (!engineOrderInitialized) {
            loadEngineConfig()
            engineOrderInitialized = true
        }
        val all = BUILTIN_ENGINES + customEngines
        val byId = all.associateBy { it.id }
        val ordered = LinkedHashSet<String>()
        engineOrderState.forEach { id -> if (byId.containsKey(id)) ordered.add(id) }
        all.forEach { e -> ordered.add(e.id) }
        return ordered.mapNotNull { byId[it] }
    }

    private fun startEngineIconPrefetch() {
        com.example.geckobrowser.ui.prewarmFaviconCache(
            BUILTIN_ENGINES.map { it.host }
        )
    }

    fun setEngineEnabled(id: String, enabled: Boolean) {
        val current = disabledEnginesState
        val currentlyEnabled = id !in current
        if (enabled == currentlyEnabled) return
        val next = current.toMutableSet()
        if (enabled) next.remove(id) else next.add(id)
        disabledEnginesState = next
        if (!enabled && searchEngineId == id) {
            val first = computeOrderedEngines().firstOrNull { it.id !in next }
            if (first != null) selectEngine(first.id)
        }
        persistEngineConfig()
        engineVersion++
    }

    fun moveEngine(id: String, up: Boolean) {
        val order = computeOrderedEngines().map { it.id }.toMutableList()
        val index = order.indexOf(id)
        if (index < 0) return
        val target = if (up) index - 1 else index + 1
        if (target !in order.indices) return
        order.removeAt(index).let { order.add(target, it) }
        engineOrderState = order
        persistEngineConfig()
        engineVersion++
    }

    fun removeEngine(id: String) {
        if (apiIsBuiltin(id)) return
        customEngines = customEngines.filterNot { it.id == id }
        engineOrderState = engineOrderState.filterNot { it == id }
        disabledEnginesState = disabledEnginesState - id
        persistCustomEngines()
        persistEngineConfig()
        if (searchEngineId == id) {
            val first = computeOrderedEngines().firstOrNull()
            if (first != null) selectEngine(first.id)
        }
        engineVersion++
    }

    fun toggleEngine(id: String) = setEngineEnabled(id, !isEngineEnabled(id))

    private fun apiIsBuiltin(id: String): Boolean = BUILTIN_ENGINES.any { it.id == id }

    private fun persistEngineConfig() {
        prefs.edit()
            .putString("engine_order", engineOrderState.joinToString(","))
            .putString("disabled_engines", disabledEnginesState.joinToString(","))
            .apply()
    }

    private fun loadEngineConfig() {
        val rawOrder = prefs.getString("engine_order", null).orEmpty()
        engineOrderState = rawOrder.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val rawDisabled = prefs.getString("disabled_engines", null).orEmpty()
        disabledEnginesState = rawDisabled.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    /** Bumped on every engine-config change so the management UI recomposes. */
    var engineVersion by mutableIntStateOf(0)
        private set

    /** The persisted default search engine. Retained for storage persistence and settings. */
    val defaultSearchEngineId: String get() = searchEngineId

    /** Temporary engine id chosen for the current search; cleared on submit. */
    var temporaryEngineId by mutableStateOf<String?>(null)
        private set

    fun setTemporaryEngine(id: String) {
        temporaryEngineId = id
        suggestions = emptyList()
        requestSuggestions(searchText)
    }

    fun clearTemporaryEngine() { temporaryEngineId = null }

    val currentEngine: SearchEngine
        get() {
            val temp = temporaryEngineId?.let { id -> computeOrderedEngines().firstOrNull { it.id == id } }
            return temp
                ?: computeOrderedEngines().firstOrNull { it.id == searchEngineId }
                ?: computeOrderedEngines().firstOrNull()
                ?: BUILTIN_ENGINES.first()
        }

    var editingOverlayHeight by mutableStateOf(false)

    val activeTab: TabInfo? get() = tabs.firstOrNull { it.id == activeId }
    val activeSession: GeckoSession? get() = tabsManager.session(activeId)
    val extensionPopup: GeckoSession? get() = extensionPopupSession

    val domain: String
        get() {
            val t = activeTab ?: return "example.com"
            if (t.isHome || t.url.isBlank()) return "new tab"
            return hostOf(t.url)
        }

    init {
        // Migrate older installs whose custom flags predate cryptomining and
        // fingerprinting protection.
        val savedFlags = prefs.getInt("tracking_flags", -1)
        if (savedFlags != -1 &&
            savedFlags and (ContentBlocking.AntiTracking.CRYPTOMINING or
                ContentBlocking.AntiTracking.FINGERPRINTING) == 0
        ) {
            val migrated = savedFlags or ContentBlocking.AntiTracking.CRYPTOMINING or
                ContentBlocking.AntiTracking.FINGERPRINTING
            prefs.edit().putInt("tracking_flags", migrated).apply()
            trackingFlags = migrated
        }
        runCatching { runtime.settings.locales = arrayOf(appLocale) }
        runCatching {
            runtime.settings.setLnaEnabled(lnaBlocking)
            runtime.settings.setLnaBlocking(lnaBlocking)
            runtime.settings.setLnaBlockTrackers(lnaBlocking)
        }
        com.example.geckobrowser.ui.initFaviconCache(application)
        scope.launch {
            var previousDownloads = emptyList<com.example.geckobrowser.DownloadItem>()
            DownloadCenter.items.collect { list ->
                if (previousDownloads.isNotEmpty()) {
                    val terminal = setOf(
                        com.example.geckobrowser.DownloadStatus.Done,
                        com.example.geckobrowser.DownloadStatus.Failed,
                        com.example.geckobrowser.DownloadStatus.Canceled,
                    )
                    val beforeById = previousDownloads.associateBy { it.id }
                    for (item in list) {
                        val before = beforeById[item.id] ?: continue
                        if (before.status != item.status &&
                            item.status in terminal &&
                            before.status == com.example.geckobrowser.DownloadStatus.Downloading
                        ) {
                            downloadsDonePulse++
                        }
                    }
                }
                previousDownloads = list
                downloads = list
            }
        }
        scope.launch { bootstrap() }
    }

    /* ---------------------------------------------------------------- bootstrap */

    private suspend fun bootstrap() {
        val snapshot = withContext(Dispatchers.IO) {
            runCatching { settingsStore.snapshot() }.getOrDefault(SettingsSnapshot())
        }
        applySnapshot(snapshot)
        if (snapshot.schema < SETTINGS_SCHEMA) {
            withContext(Dispatchers.IO) { settingsStore.setSchema(SETTINGS_SCHEMA) }
        }
        DownloadCenter.restore(application)
        AppUpdater.purgeStaleUpdates(application)
        nextDownloadId = (DownloadCenter.current().maxOfOrNull { it.id } ?: 0L) + 1
        withContext(Dispatchers.IO) {
            historyStore.load()
        startEngineIconPrefetch()
            historyStore.prune(System.currentTimeMillis())
        }
        historyVersionState++
        configureExtensions()
        restoreSpaces()
        restoreTabs()
        restorePins()
        refreshExtensions()
        if (checkOnLaunch) checkForUpdates()
        bootstrappedState = true
        if (fxaSync.isSignedIn) {
            withContext(Dispatchers.IO) { fxaSync.refreshProfile() }
            fxaEmail = fxaSync.email
            fxaAvatar = fxaSync.avatarUrl
            fxaDisplayName = fxaSync.displayName
            fxaLastError = fxaSync.lastError
            syncSpacesNow()
        }
        pendingIntent?.let { pending ->
            pendingIntent = null
            handleIntent(pending)
        }
    }

    private fun applySnapshot(snapshot: SettingsSnapshot) {
        appearanceMode = snapshot.appearance
        syncWebColorScheme()
        frostedGlassMode = snapshot.frostedGlassMode
        reduceTransparency = snapshot.reduceTransparency
        openLinksMode = snapshot.openLinksMode
        downloadSubfolder = snapshot.downloadSubfolder
        hapticFeedback = snapshot.haptics
        accentKey = snapshot.accent
        suggestionsEnabled = snapshot.suggestions
        // DataStore is the source of truth; a store written before engines were
        // saved there falls back to the prefs value and migrates it once.
        val savedEngine = snapshot.engine.ifBlank {
            prefs.getString("search_engine", "").orEmpty()
        }
        if (savedEngine.isNotBlank() && engines.any { it.id == savedEngine }) {
            searchEngineId = savedEngine
            if (snapshot.engine.isBlank()) {
                scope.launch(Dispatchers.IO) { settingsStore.setEngine(savedEngine) }
            }
        }
        zoomByHost.clear()
        zoomByHost.putAll(snapshot.zoom)
        permissionsByHost.clear()
        snapshot.permissions.forEach { (key, value) ->
            permissionsByHost[key] = value == "allow"
        }
        desktopByHost.clear()
        desktopByHost.putAll(snapshot.desktop)
        etpStrict = snapshot.etpStrict
        cookieBannerHandling = snapshot.cookieBanner
        trackingExceptions.clear()
        trackingExceptions.addAll(snapshot.trackingExceptions)
        // Runtime-wide font prefs are ready before the first session opens.
        runtime.settings.setFontInflationEnabled(true)
        runtime.settings.setFontSizeFactor(
            (zoomByHost[hostOfActive()] ?: 100).coerceIn(100, 200) / 100f
        )
        applyContentBlocking()
    }

    /** Pushes the stored privacy choices into Gecko before any page loads. */
    private fun applyContentBlocking() {
        val settings = runtime.settings.contentBlocking
        val strict = etpStrict
        settings.setEnhancedTrackingProtectionLevel(
            if (strict) ContentBlocking.EtpLevel.STRICT else ContentBlocking.EtpLevel.DEFAULT,
        )
        settings.setEnhancedTrackingProtectionCategory(
            if (customTracking) ContentBlocking.EtpCategory.CUSTOM
            else if (strict) ContentBlocking.EtpCategory.STRICT
            else ContentBlocking.EtpCategory.STANDARD,
        )
        settings.setStrictSocialTrackingProtection(strict)
        // Set the explicit categories last: Gecko's ETP level presets do not
        // include cryptomining or fingerprinting on Standard, and setting the
        // level afterwards would overwrite these flags.
        val flags = if (customTracking) trackingFlags else {
            (if (strict) ContentBlocking.AntiTracking.STRICT else ContentBlocking.AntiTracking.DEFAULT) or
                ContentBlocking.AntiTracking.CRYPTOMINING or
                ContentBlocking.AntiTracking.FINGERPRINTING or
                ContentBlocking.AntiTracking.STP
        }
        settings.setAntiTracking(flags)
        settings.setBounceTrackingProtectionMode(
            if (strict || customTracking) {
                ContentBlocking.BounceTrackingProtectionMode.BOUNCE_TRACKING_PROTECTION_MODE_ENABLED
            } else {
                ContentBlocking.BounceTrackingProtectionMode.BOUNCE_TRACKING_PROTECTION_MODE_DISABLED
            },
        )
        settings.setQueryParameterStrippingEnabled(queryStripping)
        settings.setQueryParameterStrippingPrivateBrowsingEnabled(queryStripping)
        settings.setSafeBrowsingV5Enabled(safeBrowsingV5)
        settings.setSafeBrowsingRealTimeEnabled(safeBrowsingV5)
        // Total Cookie Protection: third-party cookies are isolated/blocked for
        // tracking, and ETP levels actually take effect with this behavior.
        val cookieBehavior = ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS
        settings.setCookieBehavior(cookieBehavior)
        settings.setCookieBehaviorPrivateMode(cookieBehavior)
        settings.setCookiePurging(strict || customTracking)
        // GV 161 removed the cookie-banner API (Firefox retired the built-in
        // banner handler). The preference is still parsed at startup for
        // backwards compatibility; real banner hiding comes from uBlock
        // filter lists once the built-in extension is bundled.
    }

    /**
     * Backfills the default "Personal" space when the user has none yet
     * (migration) and loads spaces + essentials from disk.
     */
    private fun restoreSpaces() {
        spaces = BrowserFiles.loadSpaces(application)
        essentials = BrowserFiles.loadEssentials(application)
        pinNodes = BrowserFiles.loadPinNodes(application)
        if (spaces.none { it.deletedAt == null }) {
            val personal = Space(
                id = Space.PERSONAL_ID,
                name = "Personal",
                letter = "P",
                colorA = 0xFF2F5C69,
                colorB = 0xFF4F7C8A,
            )
            spaces = spaces + personal
            persistSpaces()
        }
        // Keep the space the user was in; only fall back when it no longer exists.
        val saved = runCatching {
            prefs.getString("active_space_id", null)?.let { UUID.fromString(it) }
        }.getOrNull()
        activeSpaceId = if (saved != null && spaces.any { it.id == saved && it.deletedAt == null }) {
            saved
        } else {
            spacesSorted.firstOrNull()?.id ?: Space.PERSONAL_ID
        }
    }

    private fun restoreTabs() {
        val list = BrowserFiles.loadTabList(application)
        if (list == null || list.tabs.isEmpty()) {
            if (tabs.isEmpty()) {
                // No home tab: an empty browser shows the logo page until the
                // user searches, which creates the first real tab.
                tabs = emptyList()
                activeId = 0
                persistTabs()
            }
            return
        }
        if (tabs.isNotEmpty()) return // the user already opened something

        BrowserFiles.pruneSessions(application, list.tabs.map { it.id }.toSet())
        val restored = mutableListOf<TabInfo>()
        list.tabs.forEach { record ->
            val blob = BrowserFiles.loadSession(application, record.id)
            val state = blob?.let {
                runCatching { GeckoSession.SessionState.fromString(it) }.getOrNull()
            }
            if (state != null) stateBlobs[record.id] = blob
            val id = tabsManager.createWithId(
                record.id, state, privateMode = record.private, attach = ::attachDelegates,
            )
            if (record.desktopMode) applyDesktop(id, true)
            if (record.private) privateTabs.add(id)
            val tab = TabInfo(
                id = id,
                title = record.title,
                url = record.url,
                isHome = record.url.isBlank(),
                secure = record.secure,
                desktopMode = record.desktopMode,
                isPrivate = record.private,
                spaceId = record.spaceId,
            )
            restored += tab
            histories[id] = History().apply {
                if (record.url.isNotBlank()) {
                    urls.add(record.url)
                    index = 0
                }
            }
            if (state == null && record.url.isNotBlank()) {
                tabsManager.load(id, record.url)
            }
        }
        if (restored.isEmpty()) return
        tabs = restored
        activeId = restored.firstOrNull { it.id == list.activeId }?.id ?: restored.first().id
        markActiveWebExtensionTab(activeId)
        syncZoomForActive()
        persistTabs()
    }

    private fun persistTabs() {
        val records = tabs.map {
            // spaceId must be written: TabRecord defaults to Personal, which
            // silently moved every tab there on the next launch.
            TabRecord(
                id = it.id,
                url = it.url,
                title = it.title,
                desktopMode = it.desktopMode,
                secure = it.secure,
                private = it.isPrivate,
                spaceId = it.spaceId,
            )
        }
        val active = activeId
        scope.launch {
            withContext(Dispatchers.IO) { BrowserFiles.saveTabList(application, records, active) }
        }
    }

    private fun saveSessionState(id: Long, state: GeckoSession.SessionState) {
        val serialized = try {
            state.toString()
        } catch (_: Throwable) {
            return
        }
        if (serialized.isBlank() || stateBlobs[id] == serialized) return
        stateBlobs[id] = serialized
        scope.launch {
            withContext(Dispatchers.IO) { BrowserFiles.saveSession(application, id, serialized) }
        }
    }

    private fun idOf(session: GeckoSession): Long =
        tabsManager.all.entries.firstOrNull { it.value === session }?.key ?: -1L

    private fun updateTab(id: Long, transform: (TabInfo) -> TabInfo) {
        var structural = false
        tabs = tabs.map { current ->
            if (current.id != id) return@map current
            val next = transform(current)
            if (next.url != current.url || next.title != current.title ||
                next.desktopMode != current.desktopMode || next.secure != current.secure
            ) {
                structural = true
            }
            next
        }
        if (structural) persistTabs()
    }

    private fun addTab(
        restored: GeckoSession.SessionState? = null,
        url: String? = null,
        title: String? = null,
        desktop: Boolean = false,
        makeActive: Boolean = true,
        forcedId: Long? = null,
        privateTab: Boolean = false,
        // New tabs belong to whichever space is currently active.
        spaceId: UUID = activeSpaceId,
    ): Long {
        val id = if (forcedId == null) {
            tabsManager.create(restored, privateMode = privateTab, attach = ::attachDelegates)
        } else {
            tabsManager.createWithId(
                forcedId, restored, privateMode = privateTab, attach = ::attachDelegates,
            )
        }
        if (desktop) applyDesktop(id, true)
        if (privateTab) privateTabs.add(id)
        histories[id] = History().apply {
            if (!url.isNullOrBlank()) {
                urls.add(url)
                index = 0
            }
        }
        tabs = tabs + TabInfo(
            id = id,
            title = title ?: "New tab",
            url = url.orEmpty(),
            isHome = url.isNullOrBlank(),
            desktopMode = desktop,
            isPrivate = privateTab,
            spaceId = spaceId,
        )
        if (!url.isNullOrBlank() && restored == null) tabsManager.load(id, url)
        if (makeActive) {
            activeId = id
            markActiveWebExtensionTab(id)
        }
        persistTabs()
        return id
    }

    /**
     * GV's browserAction click resolves the popup URL for the tab marked
     * active in GeckoViewWebExtension.sys.mjs. Without this, Action.click()
     * returns an empty URL and onTogglePopup is never called.
     */
    private fun markActiveWebExtensionTab(id: Long) {
        val active = tabsManager.session(id) ?: return
        runCatching { runtime.webExtensionController.setTabActive(active, true) }
        tabsManager.all.forEach { (otherId, session) ->
            if (otherId != id) runCatching { runtime.webExtensionController.setTabActive(session, false) }
        }
    }

    /* ---------------------------------------------------------------- delegates */

    private fun attachDelegates(id: Long, session: GeckoSession) {
        // GV 161 routes per-tab browser/page action updates through the session's
        // controller; without this the popup/page-action path never fires.
        extensionObjects.values.forEach { ext ->
            runCatching { session.webExtensionController.setActionDelegate(ext, extensionActionDelegate) }
        }
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: List<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean,
            ) {
                val target = url ?: return
                if (isBlankUrl(target)) return
                recordNavigation(id, target)
                updateTab(id) { it.copy(url = target, isHome = false) }
                if (id == activeId) syncZoomForHost(target)
                applyTrackingProtection(session, target)
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                updateTab(id) { it.copy(canGoBack = canGoBack) }
            }

            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                updateTab(id) { it.copy(canGoForward = canGoForward) }
            }

            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest,
            ): GeckoResult<AllowOrDeny> {
                val raw = request.uri ?: return GeckoResult.allow()
                val scheme = runCatching { Uri.parse(raw).scheme?.lowercase(Locale.US) }.getOrNull()
                if (scheme == null) return GeckoResult.allow()
                // http/https links may be verified/default-handleable by an installed
                // app (App Links). Firefox opens those in the app; we do the same.
                if (scheme == "http" || scheme == "https") {
                    // App Links are for links the user tapped inside a page. A
                    // direct load (search, typed URL, reload) must stay in this
                    // GeckoView: on phones with an app registered for the
                    // engine's host we were handing the search to that app and
                    // denying the load, which left a brand-new blank tab.
                    if (!request.isDirectNavigation && openLinksMode != "off") {
                        val app = appForLink(raw)
                        if (app != null) {
                            if (openLinksMode == "on") {
                                openExternal(raw, app.packageName)
                            } else if (id == activeId) {
                                askExternalLink(id, raw, app.label)
                            }
                            return GeckoResult.deny()
                        }
                    }
                    return GeckoResult.allow()
                }
                if (scheme in INTERNAL_SCHEMES) return GeckoResult.allow()
                if (id == activeId) askExternalLink(id, raw, "")
                // The external app gets the URL; the page itself must not load it.
                return GeckoResult.deny()
            }

            override fun onNewSession(
                session: GeckoSession,
                uri: String,
            ): GeckoResult<GeckoSession>? {
                // Gecko loads the popup URI into the returned session itself.
                // Pre-loading it here (as addTab(url=...) does) throws away the
                // popup's request context - its POST body and window.opener -
                // which is exactly what OAuth logins (Google and friends) need.
                // No URL is passed, so nothing is loaded twice.
                val newId = addTab(
                    makeActive = true,
                    // A login popup belongs to the opener's container, not to
                    // whatever the link-opening preference says.
                    privateTab = activeTabIsPrivate,
                )
                // Never hand back the opener session on failure: that would
                // navigate the page the user is logging in from.
                return tabsManager.session(newId)?.let { GeckoResult.fromValue(it) }
            }

            /**
             * Top-level load failures get a themed local page instead of Gecko's
             * own. Returning null hands the failure back to Gecko.
             */
            override fun onLoadError(
                session: GeckoSession,
                uri: String?,
                error: WebRequestError,
            ): GeckoResult<String>? {
                val target = uri ?: return null
                val page = ErrorPages.forError(target, error) ?: return null
                // Our page speaks for itself; don't stack a toast on top of it.
                if (id == activeId) errorToastSkip.add(id)
                if (error.code == WebRequestError.ERROR_OFFLINE) scheduleOfflineRetry(id, target)
                return GeckoResult.fromValue(page)
            }
        }

        session.historyDelegate = object : GeckoSession.HistoryDelegate {
            override fun onVisited(
                session: GeckoSession,
                url: String,
                title: String?,
                visitType: Int,
            ): GeckoResult<Boolean> {
                // Claim the visit so Gecko keeps no second copy of it.
                val recorded = recordVisit(id, url, title, visitType)
                return GeckoResult.fromValue(recorded)
            }

            override fun getVisited(
                session: GeckoSession,
                urls: Array<out String>,
            ): GeckoResult<BooleanArray> {
                // Link colouring; a private tab learns nothing from local history.
                if (id in privateTabs) return GeckoResult.fromValue(BooleanArray(urls.size))
                return GeckoResult.fromValue(historyStore.visited(urls))
            }
        }

        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                if (isBlankUrl(url)) return
                scrollY[id] = 0
                scrollAcc[id] = 0
                blockedByTab[id] = 0
                if (id == activeId) blockedCount = 0
                // The page currently shown, before this load is recorded. A reload or
                // retry of the same URL (ignoring the fragment) is not a new page and
                // never dips the content; only a genuine navigation does.
                val previousUrl = tabs.firstOrNull { it.id == id }?.url.orEmpty()
                val isNewPage = previousUrl.substringBefore('#') != url.substringBefore('#')
                // A new document has none of the old matches in it.
                if (id == activeId && findOpen) closeFind()
                resetTranslation(id)
                updateTab(id) { it.copy(url = url, isHome = false) }
                if (noLoadUi.contains(id)) {
                    updateTab(id) { it.copy(isLoading = false) }
                    return
                }
                loadStartedAt[id] = SystemClock.uptimeMillis()
                loadingJobs.remove(id)?.cancel()
                updateTab(id) { it.copy(isLoading = true, progress = 0) }
                if (id == activeId) {
                    if (isNewPage) loadZoomStart++
                    compactPill = false
                }
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                val suppressed = noLoadUi.remove(id)
                if (suppressed) {
                    updateTab(id) { it.copy(isLoading = false) }
                    return
                }
                if (success) {
                    // A real page arrived — but the offline page also reports the
                    // failed URL, so only a different URL resets the budget.
                    val failed = offlineFailedUrl[id]
                    val current = tabs.firstOrNull { it.id == id }?.url
                    if (failed == null || failed != current) {
                        offlineFailedUrl.remove(id)
                        offlineRetries.remove(id)
                        offlineJobs.remove(id)?.cancel()
                    }
                }
                if (id == activeId) {
                    loadZoomEnd++
                    val selfExplained = errorToastSkip.remove(id)
                    if (!success && activeTab?.isHome != true && !selfExplained) {
                        showToast("Couldn't load the page")
                    }
                }
                val started = loadStartedAt[id] ?: SystemClock.uptimeMillis()
                val wait = (LOADING_HOLD_MS - (SystemClock.uptimeMillis() - started)).coerceAtLeast(0L)
                loadingJobs.remove(id)?.cancel()
                loadingJobs[id] = scope.launch {
                    if (wait > 0L) delay(wait)
                    updateTab(id) { it.copy(isLoading = false, progress = 100) }
                    loadingJobs.remove(id)
                }
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                updateTab(id) { it.copy(progress = progress.coerceIn(0, 100)) }
            }

            override fun onSecurityChange(
                session: GeckoSession,
                security: GeckoSession.ProgressDelegate.SecurityInformation,
            ) {
                updateTab(id) { it.copy(secure = security.isSecure) }
            }

            override fun onSessionStateChange(
                session: GeckoSession,
                state: GeckoSession.SessionState,
            ) {
                saveSessionState(id, state)
            }
        }

        val scrollPositions = scrollY
        session.scrollDelegate = object : GeckoSession.ScrollDelegate {
            override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
                if (id != activeId || fullscreen || overlay != Overlay.None) return
                pageActivityAt = SystemClock.uptimeMillis()
                val previous = scrollPositions[id] ?: 0
                scrollPositions[id] = scrollY
                val delta = scrollY - previous
                // The pill condenses after a deliberate downward run and comes
                // back on a short upward run (or at the top of the page).
                if (!compactPill) {
                    if (delta > 0) {
                        val acc = (scrollAcc[id] ?: 0) + delta
                        scrollAcc[id] = acc
                        if (acc >= 24 && scrollY > 120) {
                            compactPill = true
                            scrollAcc[id] = 0
                        }
                    } else {
                        scrollAcc[id] = 0
                    }
                } else {
                    if (delta < 0) {
                        val acc = (scrollAcc[id] ?: 0) + delta
                        scrollAcc[id] = acc
                        if (acc <= -16 || scrollY <= 4) {
                            compactPill = false
                            scrollAcc[id] = 0
                        }
                    } else {
                        scrollAcc[id] = 0
                    }
                }
            }
        }

        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onCloseRequest(session: GeckoSession) {
                // OAuth popups close themselves with window.close() once they
                // have handed the result back to the opener.
                closeTab(id)
            }

            override fun onTitleChange(session: GeckoSession, title: String?) {
                if (title.isNullOrBlank()) return
                val current = tabs.firstOrNull { it.id == id }
                updateTab(id) { if (it.isHome) it else it.copy(title = title) }
                // The visit may have been recorded before the title arrived.
                if (current != null && !current.isHome && current.url.isNotBlank() &&
                    id !in privateTabs && historyStore.rename(current.url, title)
                ) {
                    historyVersionState++
                }
            }

            override fun onContextMenu(
                session: GeckoSession,
                screenX: Int,
                screenY: Int,
                element: GeckoSession.ContentDelegate.ContextElement,
            ) {
                if (id != activeId) return
                showContextMenu(element, screenX.toFloat(), screenY.toFloat())
            }

            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                val body = response.body
                // Firefox hosts add-ons as .xpi downloads; intercept them and hand
                // straight to the add-on manager instead of the download manager.
                val headersEarly = response.headers
                val nameEarly = fileNameFor(headersEarly, response.uri)
                val mimeEarly = mimeFor(headersEarly, nameEarly)
                if (mimeEarly.equals("application/x-xpinstall", ignoreCase = true)
                    || response.uri.substringBefore('?').endsWith(".xpi", ignoreCase = true)
                ) {
                    installExtensionFromUrl(response.uri)
                    return
                }
                if (body == null) {
                    showToast("Couldn't start this download")
                    return
                }
                val headers = response.headers
                val name = fileNameFor(headers, response.uri)
                val size = sizeFor(headers)
                val mime = mimeFor(headers, name)
                val host = hostOf(response.uri)
                val origin = if (id == activeId) recentTapOrigin() else null
                offerDownload(
                    PendingDownload(
                        name = name,
                        size = size,
                        mime = mime,
                        host = host,
                        url = response.uri,
                        body = body,
                        originX = origin?.first,
                        originY = origin?.second,
                    )
                )
            }

            override fun onCrash(session: GeckoSession) = recoverSession(id)

            override fun onKill(session: GeckoSession) = recoverSession(id)

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                if (id != activeId) return
                // The bar lives in the chrome, which fullscreen video hides.
                if (fullScreen && findOpen) closeFind()
                fullscreen = fullScreen
            }
        }

        session.permissionDelegate = object : GeckoSession.PermissionDelegate {
            override fun onContentPermissionRequest(
                session: GeckoSession,
                permission: GeckoSession.PermissionDelegate.ContentPermission,
            ): GeckoResult<Int> {
                val result = GeckoResult<Int>()
                if (permission.permission == GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE ||
                    permission.permission == GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE
                ) {
                    // Media autoplay has no UI in this chrome; keep it permissive.
                    result.complete(GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW)
                    return result
                }
                val kind = permissionKind(permission.permission)
                if (kind == null) {
                    result.complete(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
                    return result
                }
                val host = hostOf(permission.uri ?: activeTab?.url.orEmpty())
                val remembered = sitePermission(host, kind)
                if (remembered != null) {
                    result.complete(
                        if (remembered) GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                        else GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                    )
                    return result
                }
                ensureRuntimePermissions(androidPermissionsFor(kind)) { granted ->
                    if (!granted) {
                        result.complete(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
                    } else {
                        askPermission(kind, host, PermissionTarget.Content(permission, result))
                    }
                }
                return result
            }

            override fun onMediaPermissionRequest(
                session: GeckoSession,
                uri: String,
                videoSources: Array<GeckoSession.PermissionDelegate.MediaSource>?,
                audioSources: Array<GeckoSession.PermissionDelegate.MediaSource>?,
                callback: GeckoSession.PermissionDelegate.MediaCallback,
            ) {
                val host = hostOf(uri ?: activeTab?.url.orEmpty())
                val needsVideo = videoSources?.isNotEmpty() == true
                val needsAudio = audioSources?.isNotEmpty() == true
                val kind = if (needsVideo) PermissionKind.Camera else PermissionKind.Microphone
                val remembered = sitePermission(host, kind)
                if (remembered != null) {
                    if (remembered) {
                        callback.grant(videoSources?.firstOrNull(), audioSources?.firstOrNull())
                    } else {
                        callback.reject()
                    }
                    return
                }
                val wanted = buildList {
                    if (needsVideo) add(Manifest.permission.CAMERA)
                    if (needsAudio) add(Manifest.permission.RECORD_AUDIO)
                }
                ensureRuntimePermissions(wanted) { granted ->
                    if (!granted) {
                        callback.reject()
                    } else {
                        askPermission(
                            kind,
                            host,
                            PermissionTarget.Media(
                                callback,
                                videoSources?.firstOrNull(),
                                audioSources?.firstOrNull(),
                            ),
                        )
                    }
                }
            }

            override fun onAndroidPermissionsRequest(
                session: GeckoSession,
                permissions: Array<String>?,
                callback: GeckoSession.PermissionDelegate.Callback,
            ) {
                ensureRuntimePermissions(permissions?.toList().orEmpty()) { granted ->
                    if (granted) callback.grant() else callback.reject()
                }
            }
        }

        session.promptDelegate = object : GeckoSession.PromptDelegate {
            override fun onAlertPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.AlertPrompt,
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val id = nextPromptId++
                val result = registerPrompt(id, prompt)
                val tabId = idOf(session)
                if (tabId < 0 || tabId != activeId) {
                    completePrompt(id, prompt.dismiss())
                } else {
                    clearShownPrompt(id)
                    browserPrompt = BrowserPromptState.Alert(
                        id = id,
                        tabId = tabId,
                        title = prompt.title.orEmpty().ifBlank { "This page says" },
                        message = prompt.message.orEmpty(),
                    )
                    compactPill = false
                }
                return result
            }

            override fun onButtonPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.ButtonPrompt,
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val id = nextPromptId++
                val result = registerPrompt(id, prompt)
                val tabId = idOf(session)
                if (tabId < 0 || tabId != activeId) {
                    completePrompt(id, prompt.dismiss())
                } else {
                    clearShownPrompt(id)
                    browserPrompt = BrowserPromptState.Button(
                        id = id,
                        tabId = tabId,
                        title = prompt.title.orEmpty().ifBlank { "Confirm" },
                        message = prompt.message.orEmpty(),
                    )
                    compactPill = false
                }
                return result
            }

            override fun onTextPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.TextPrompt,
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val id = nextPromptId++
                val result = registerPrompt(id, prompt)
                val tabId = idOf(session)
                if (tabId < 0 || tabId != activeId) {
                    completePrompt(id, prompt.dismiss())
                } else {
                    clearShownPrompt(id)
                    browserPrompt = BrowserPromptState.Text(
                        id = id,
                        tabId = tabId,
                        title = prompt.title.orEmpty().ifBlank { "This page asks" },
                        message = prompt.message.orEmpty(),
                        value = prompt.defaultValue.orEmpty(),
                    )
                    compactPill = false
                }
                return result
            }

            override fun onChoicePrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.ChoicePrompt,
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val id = nextPromptId++
                val result = registerPrompt(id, prompt)
                val tabId = idOf(session)
                if (tabId < 0 || tabId != activeId) {
                    completePrompt(id, prompt.dismiss())
                } else {
                    val options = prompt.choices.orEmpty().map { choice ->
                        ChoiceOption(
                            id = choice.id.orEmpty(),
                            label = choice.label.orEmpty().ifBlank { "Option" },
                            selected = choice.selected,
                        )
                    }
                    clearShownPrompt(id)
                    browserPrompt = BrowserPromptState.Choice(
                        id = id,
                        tabId = tabId,
                        title = prompt.title.orEmpty().ifBlank { "Choose an option" },
                        message = prompt.message.orEmpty(),
                        options = options,
                        multiple = false,
                    )
                    compactPill = false
                }
                return result
            }

            override fun onAuthPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.AuthPrompt,
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val id = nextPromptId++
                val result = registerPrompt(id, prompt)
                val tabId = idOf(session)
                if (tabId < 0 || tabId != activeId) {
                    completePrompt(id, prompt.dismiss())
                } else {
                    clearShownPrompt(id)
                    browserPrompt = BrowserPromptState.Auth(
                        id = id,
                        tabId = tabId,
                        host = hostOf(prompt.authOptions?.uri ?: activeTab?.url.orEmpty()),
                        message = prompt.message.orEmpty()
                            .ifBlank { prompt.title.orEmpty().ifBlank { "Sign in" } },
                        username = prompt.authOptions?.username.orEmpty(),
                    )
                    compactPill = false
                }
                return result
            }

            override fun onFilePrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.FilePrompt,
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val id = nextPromptId++
                val result = registerPrompt(id, prompt)
                val tabId = idOf(session)
                if (tabId < 0 || tabId != activeId) {
                    completePrompt(id, prompt.dismiss())
                } else {
                    val mimes = prompt.mimeTypes?.toList().orEmpty().ifEmpty { listOf("*/*") }
                    filePickerRequest = FilePickerRequest(id, mimes)
                    compactPill = false
                }
                return result
            }

            override fun onPopupPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.PopupPrompt,
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                // A popup from a background tab, or while a sheet is open, is an
                // interruption the user didn't ask for: deny it outright. The
                // active page gets a short-lived pill instead.
                // Deny immediately for background tabs, sheets, fullscreen or a
                // burst of popups. Completing a held popup's GeckoResult
                // exceptionally from inside this delegate crashed on popup
                // spam tests, so never hold more than one notice.
                if (id != activeId || overlay != Overlay.None || fullscreen || popupBlocked != null) {
                    return GeckoResult.fromValue(prompt.confirm(AllowOrDeny.DENY))
                }
                val promptId = nextPromptId++
                val result = registerPrompt(promptId, prompt)
                popupBlocked = PopupNotice(
                    id = promptId,
                    host = hostOf(prompt.targetUri ?: activeTab?.url.orEmpty()),
                    tabId = id,
                )
                compactPill = false
                dismissPopupAfterDwell(promptId)
                return result
            }
        }

        session.contentBlockingDelegate = object : ContentBlocking.Delegate {
            override fun onContentBlocked(
                session: GeckoSession,
                event: ContentBlocking.BlockEvent,
            ) {
                if (!event.isBlocking) return
                val count = (blockedByTab[id] ?: 0) + 1
                blockedByTab[id] = count
                val host = tabs.firstOrNull { it.id == id }?.url?.let { hostOf(it) }.orEmpty()
                if (host.isNotBlank()) blockedByHost[host] = (blockedByHost[host] ?: 0) + 1
                if (id == activeId) blockedCount = count
            }
        }

        session.selectionActionDelegate = object : GeckoSession.SelectionActionDelegate {
            override fun onShowActionRequest(
                session: GeckoSession,
                selection: GeckoSession.SelectionActionDelegate.Selection,
            ) {
                if (id != activeId) {
                    selection.hide()
                    return
                }
                val density = application.resources.displayMetrics.density.coerceAtLeast(0.1f)
                val rect = selection.screenRect
                selectionObject = selection
                selectionTabId = id
                selectionState = SelectionState(
                    text = selection.text.orEmpty(),
                    canCopy = selection.isActionAvailable(
                        GeckoSession.SelectionActionDelegate.ACTION_COPY
                    ),
                    canSelectAll = selection.isActionAvailable(
                        GeckoSession.SelectionActionDelegate.ACTION_SELECT_ALL
                    ),
                    x = if (rect != null) rect.centerX() / density else 0f,
                    y = if (rect != null) rect.bottom / density else 0f,
                    editable = (selection.flags and
                        GeckoSession.SelectionActionDelegate.FLAG_IS_EDITABLE) != 0,
                )
                compactPill = false
            }

            override fun onHideAction(session: GeckoSession, reason: Int) {
                if (selectionTabId != id) return
                selectionObject = null
                selectionState = null
            }
        }

        session.translationsSessionDelegate =
            object : TranslationsController.SessionTranslation.Delegate {
                override fun onTranslationStateChange(
                    session: GeckoSession,
                    state: TranslationsController.SessionTranslation.TranslationState?,
                ) {
                    if (state == null) return
                    val detected = state.detectedLanguages
                    val pair = state.requestedTranslationPair
                    val visible = state.hasVisibleChange
                    val errorText = translateStateError(state.error)
                    updateTranslation(id) { current ->
                        current.copy(
                            detected = detected?.docLangTag?.takeIf { it.isNotBlank() }
                                ?: current.detected,
                            detectedSupported = detected?.isDocLangTagSupported != false,
                            from = pair?.fromLanguage?.takeIf { it.isNotBlank() }
                                ?: current.from,
                            to = pair?.toLanguage?.takeIf { it.isNotBlank() } ?: current.to,
                            active = when {
                                visible == true -> true
                                pair == null -> false
                                else -> current.active
                            },
                            busy = if (visible == true || errorText != null) false else current.busy,
                            error = errorText ?: current.error,
                        )
                    }
                }
            }

        // Restored tabs have no location yet; the session default applies until
        // onLocationChange refines it for the host that actually loads.
        runCatching { session.settings.setUseTrackingProtection(true) }
    }

    /* -------------------------------------------------------------- privacy */

    /** Whether tracking protection is on for [host] on the current session. */
    fun trackingProtectionEnabled(host: String): Boolean =
        host.isNotBlank() && host !in trackingExceptions

    fun setTrackingStrict(strict: Boolean) {
        if (etpStrict == strict) return
        etpStrict = strict
        applyContentBlocking()
        scope.launch(Dispatchers.IO) { settingsStore.setEtpStrict(strict) }
    }

    fun toggleCookieBannerHandling() {
        cookieBannerHandling = !cookieBannerHandling
        applyContentBlocking()
        val value = cookieBannerHandling
        scope.launch(Dispatchers.IO) { settingsStore.setCookieBanner(value) }
    }

    /** Clears cookies and site storage for one host (per-site settings). */
    fun clearSiteData(host: String) {
        if (host.isBlank()) return
        runCatching {
            runtime.storageController.clearDataFromHost(host, StorageController.ClearFlags.SITE_DATA)
        }
        showToast("Site data cleared for $host")
    }

    /** Clears the selected Gecko stores and, optionally, horiZen's own history. */
    fun clearBrowsingData(flags: Long, clearHistory: Boolean) {
        runCatching { runtime.storageController.clearData(flags) }
        if (clearHistory) clearHistory(0)
        showToast("Browsing data cleared")
    }

    /** Frees Gecko's network/image caches and our own one-shot files. */
    fun clearCache() {
        runCatching {
            runtime.storageController.clearData(
                StorageController.ClearFlags.NETWORK_CACHE or StorageController.ClearFlags.IMAGE_CACHE,
            )
        }
        com.example.geckobrowser.AppUpdater.purgeStaleUpdates(application)
        showToast("Cache cleared")
    }

    fun cacheSizeBytes(): Long = directorySize(application.cacheDir)

    fun updatesSizeBytes(): Long = directorySize(java.io.File(application.filesDir, "updates"))

    private fun directorySize(dir: java.io.File): Long {
        if (!dir.isDirectory) return 0L
        return dir.walkTopDown().filter { it.isFile }.map { it.length() }.sum()
    }

    /**
     * Turns tracking protection off for one host and reloads the page so the
     * change takes effect. Exemptions are stored, so they survive a restart.
     */
    fun setSiteTrackingProtection(host: String, enabled: Boolean) {
        if (host.isBlank()) return
        if (enabled) trackingExceptions.remove(host) else trackingExceptions.add(host)
        scope.launch(Dispatchers.IO) {
            settingsStore.setTrackingException(host, exempt = !enabled)
        }
        val tab = activeTab ?: return
        val session = tabsManager.session(tab.id) ?: return
        runCatching { session.settings.setUseTrackingProtection(enabled) }
        blockedByTab[tab.id] = 0
        blockedCount = 0
        if (tab.url.startsWith("http")) session.reload()
    }

    private fun applyTrackingProtection(session: GeckoSession, url: String) {
        val host = hostOf(url)
        runCatching { session.settings.setUseTrackingProtection(host !in trackingExceptions) }
    }

    /* ---------------------------------------------------------- error pages */

    private fun scheduleOfflineRetry(id: Long, url: String) {
        val attempt = offlineRetries[id] ?: 0
        if (attempt >= MAX_OFFLINE_RETRIES) return
        offlineRetries[id] = attempt + 1
        offlineFailedUrl[id] = url
        offlineJobs.remove(id)?.cancel()
        offlineJobs[id] = scope.launch {
            delay(OFFLINE_RETRY_MS)
            offlineJobs.remove(id)
            if (!tabsManager.ids.contains(id)) return@launch
            // A page that has since moved elsewhere shouldn't be yanked back.
            val tab = tabs.firstOrNull { it.id == id } ?: return@launch
            // reload() would reload the error document itself, so go to the URL.
            if (tab.url == url) tabsManager.session(id)?.loadUri(url)
        }
    }

    /* ------------------------------------------------------------------ prompts */

    private fun registerPrompt(
        id: Long,
        prompt: GeckoSession.PromptDelegate.BasePrompt,
    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
        promptObjects[id] = prompt
        promptResults[id] = result
        prompt.setDelegate(object : GeckoSession.PromptDelegate.PromptInstanceDelegate {
            override fun onPromptDismiss(prompt: GeckoSession.PromptDelegate.BasePrompt) {
                promptObjects.remove(id)
                if (browserPrompt?.id == id) browserPrompt = null
                // A popup the page withdrew shouldn't leave its pill behind.
                if (popupBlocked?.id == id) {
                    popupBlocked = null
                    popupDismissJobs.remove(id)?.cancel()
                }
                // When Gecko dismisses a prompt on its own (navigation, tab close,
                // a page withdrawing it), nobody else will complete the result.
                // Our own answer helpers mark the id first, so they keep the real
                // response and this only cleans up genuinely orphaned prompts.
                if (answeringPromptIds.add(id)) {
                    try {
                        completePrompt(id, null)
                    } finally {
                        answeringPromptIds.remove(id)
                    }
                }
            }
        })
        return result
    }

    private fun completePrompt(
        id: Long,
        response: GeckoSession.PromptDelegate.PromptResponse?,
    ) {
        if (browserPrompt?.id == id) browserPrompt = null
        promptObjects.remove(id)
        val result = promptResults.remove(id) ?: return
        if (response != null) {
            runCatching { result.complete(response) }
        } else {
            runCatching { result.completeExceptionally(IllegalStateException("Prompt dismissed")) }
        }
    }

    /**
     * Answers every prompt still outstanding so a burst of requests can't leave
     * pending GeckoResults behind. [exceptId] is the prompt that just arrived and
     * must survive this sweep.
     */
    private fun clearShownPrompt(exceptId: Long? = null) {
        // An add-on install result lives in extensionInstallResults, never in
        // promptObjects/promptResults. It must stay pending until the user answers
        // it: denying it from a sweep is exactly what Gecko reported as -100.
        // Only the explicit cancel path below may complete it with a denial.
        val ids = (promptObjects.keys + promptResults.keys).distinct()
        ids.forEach { id ->
            if (id != exceptId) cancelPromptById(id)
        }
    }

    private fun cancelPromptById(id: Long) {
        answeringPromptIds.add(id)
        try {
            // Capture this before completePrompt(), which clears browserPrompt.
            val cancellingVisibleInstall =
                browserPrompt?.id == id && browserPrompt is BrowserPromptState.ExtensionInstall
            val prompt = promptObjects[id]
            val response = prompt?.let { runCatching { it.dismiss() }.getOrNull() }
            completePrompt(id, response)
            // Defence in depth: only an explicit cancel of the visible install
            // question denies the result. A sweep never passes such an id here.
            if (cancellingVisibleInstall) {
                extensionInstallResults.remove(id)?.let { result ->
                    runCatching {
                        result.complete(WebExtension.PermissionPromptResponse(false, false, false))
                    }
                }
            }
            if (filePickerRequest?.id == id) filePickerRequest = null
        } finally {
            answeringPromptIds.remove(id)
        }
    }

    fun answerAlert(id: Long) {
        answeringPromptIds.add(id)
        try {
            val prompt = promptObjects[id]
            completePrompt(id, prompt?.let { runCatching { it.dismiss() }.getOrNull() })
        } finally {
            answeringPromptIds.remove(id)
        }
    }

    /* --------------------------------------------------------------- popups */

    private fun dismissPopupAfterDwell(id: Long) {
        popupDismissJobs.remove(id)?.cancel()
        popupDismissJobs[id] = scope.launch {
            delay(POPUP_DWELL_MS)
            popupDismissJobs.remove(id)
            if (popupBlocked?.id == id) answerPopup(id, allow = false)
        }
    }

    /** Answers a held popup; [allow] opens it as a new tab. */
    fun answerPopup(id: Long, allow: Boolean) {
        if (popupBlocked?.id == id) popupBlocked = null
        popupDismissJobs.remove(id)?.cancel()
        answeringPromptIds.add(id)
        try {
            val prompt = promptObjects[id] as? GeckoSession.PromptDelegate.PopupPrompt
            val response = prompt?.let {
                runCatching {
                    it.confirm(if (allow) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
                }.getOrNull()
            }
            completePrompt(id, response ?: prompt?.dismiss())
        } finally {
            answeringPromptIds.remove(id)
        }
    }

    /** Quietly drops the popup notice, denying the request. */
    fun dismissPopupNotice() {
        abandonPopupNotice()
    }

    /**
     * Releases a held popup by answering it normally, posted off Gecko's
     * delegate thread so a page opening popups in a tight loop cannot recurse.
     */
    private fun abandonPopupNotice() {
        val popup = popupBlocked ?: return
        popupBlocked = null
        popupDismissJobs.remove(popup.id)?.cancel()
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            answerPopup(popup.id, allow = false)
        }
    }

    /* ------------------------------------------------------------ selection */

    fun runSelectionAction(action: String) {
        val selection = selectionObject ?: return
        selectionObject = null
        selectionState = null
        runCatching { selection.execute(action) }
    }

    fun hideSelection() {
        val selection = selectionObject ?: return
        selectionObject = null
        selectionState = null
        runCatching { selection.hide() }
    }

    /* ----------------------------------------------------------- find in page */

    /** Opens the find bar over the page, dismissing any sheet first. */
    fun openFind() {
        val tab = activeTab ?: return
        if (tab.isHome || tab.url.isBlank()) {
            showToast("Open a page to search it")
            return
        }
        if (overlay != Overlay.None) closeOverlay()
        findOpen = true
        findQuery = ""
        findCurrent = 0
        findTotal = 0
        findFound = false
        findGeneration++
        compactPill = false
        // Dim the page and highlight every hit while the bar is up; Gecko keeps
        // these flags on the session, so closing has to clear them by hand.
        runCatching {
            tabsManager.session(tab.id)?.finder?.setDisplayFlags(
                GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL or GeckoSession.FINDER_DISPLAY_DIM_PAGE,
            )
        }
    }

    /** Closes the bar, drops the highlight and forgets the query. */
    fun closeFind() {
        if (!findOpen) return
        findOpen = false
        findQuery = ""
        findCurrent = 0
        findTotal = 0
        findFound = false
        findGeneration++
        runCatching {
            activeSession?.finder?.let {
                it.clear()
                it.setDisplayFlags(0)
            }
        }
    }

    fun updateFindQuery(text: String) {
        if (!findOpen) return
        findQuery = text
        runFind(forward = true)
    }

    fun findNext() = runFind(forward = true)

    fun findPrev() = runFind(forward = false)

    /**
     * Asks the page for the next (or previous) match. Gecko answers
     * asynchronously; [findGeneration] discards a reply that belongs to a query
     * the user has already typed past.
     */
    private fun runFind(forward: Boolean) {
        val tab = activeTab ?: return
        val session = tabsManager.session(tab.id) ?: return
        val query = findQuery
        val generation = ++findGeneration
        if (query.isBlank()) {
            runCatching { session.finder.clear() }
            findCurrent = 0
            findTotal = 0
            findFound = false
            return
        }
        val flags = if (forward) GeckoSession.FINDER_FIND_FORWARD
        else GeckoSession.FINDER_FIND_BACKWARDS
        val result = runCatching { session.finder.find(query, flags) }.getOrNull() ?: return
        result.accept(
            { reply ->
                if (reply != null && generation == findGeneration) {
                    findFound = reply.found
                    findTotal = reply.total
                    findCurrent = reply.current
                }
            },
            { _ ->
                // A failed search leaves the previous count in place.
            },
        )
    }

    /* ------------------------------------------------------------- translate */

    private val activeTranslation: TabTranslation
        get() = translations[activeId] ?: TabTranslation()

    val translateDetected: String get() = activeTranslation.detected

    val translateFrom: String get() = activeTranslation.from

    val translateTo: String get() = activeTranslation.to

    val translateActive: Boolean get() = activeTranslation.active

    val translateBusy: Boolean get() = activeTranslation.busy

    val translateError: String? get() = activeTranslation.error

    /** True when Gecko detected a document language it can translate from. */
    val translateDetectedSupported: Boolean get() = activeTranslation.detectedSupported

    /** Display name for a language code, falling back to the system locale. */
    fun translateLanguageName(code: String): String {
        if (code.isBlank()) return "Detect automatically"
        translateFromLanguages.firstOrNull { it.code == code }?.let { return it.label }
        translateToLanguages.firstOrNull { it.code == code }?.let { return it.label }
        return runCatching {
            Locale.forLanguageTag(code).getDisplayLanguage(Locale.getDefault())
        }.getOrNull().orEmpty().ifBlank { code }
    }

    /** Opens the translate page from the menu, dismissing any sheet first. */
    fun openTranslate() {
        val current = overlay
        translateReturn = when (current) {
            Overlay.Menu, Overlay.Settings, Overlay.SiteSettings, Overlay.Account -> current
            else -> Overlay.Menu
        }
        clearActiveLoading()
        cancelDownloadPrompt()
        dismissContextMenu()
        translatePicker = null
        overlay = Overlay.Translate
        compactPill = false
        loadTranslateSupport()
        updateTranslation(activeId) { it.copy(error = null) }
        if ((translations[activeId]?.to ?: "").isBlank()) {
            val target = defaultTargetLanguage()
            if (target.isNotBlank()) updateTranslation(activeId) { it.copy(to = target) }
        }
    }

    fun closeTranslate() {
        if (overlay != Overlay.Translate) return
        translatePicker = null
        overlay = translateReturn
        translateReturn = Overlay.Menu
        compactPill = false
    }

    fun retryTranslateSupport() {
        translateSupportLoaded = false
        loadTranslateSupport()
    }

    /**
     * Asks the runtime whether translations are available and, if so, which
     * language pairs it can handle. Cached for the life of the process.
     */
    fun loadTranslateSupport() {
        if (translateSupportLoading) return
        if (translateSupportLoaded) return
        translateSupportLoading = true
        val engine = runCatching {
            TranslationsController.RuntimeTranslation.isTranslationsEngineSupported()
        }.getOrNull()
        if (engine == null) {
            translateEngineSupported = false
            translateSupportLoading = false
            translateSupportLoaded = true
            return
        }
        engine.accept(
            { supported ->
                translateEngineSupported = supported == true
                translateSupportLoading = false
                translateSupportLoaded = true
                if (supported == true) loadTranslateLanguages()
            },
            { _ ->
                translateEngineSupported = false
                translateSupportLoading = false
                translateSupportLoaded = true
            },
        )
    }

    private fun loadTranslateLanguages() {
        val result = runCatching {
            TranslationsController.RuntimeTranslation.listSupportedLanguages()
        }.getOrNull() ?: return
        result.accept(
            { support ->
                translateFromLanguages = support?.fromLanguages.orEmpty().map {
                    TranslateLanguage(it.code, it.localizedDisplayName.orEmpty().ifBlank { it.code })
                }
                translateToLanguages = support?.toLanguages.orEmpty().map {
                    TranslateLanguage(it.code, it.localizedDisplayName.orEmpty().ifBlank { it.code })
                }
                val target = defaultTargetLanguage()
                if (target.isNotBlank()) {
                    translations.keys.toList().forEach { id ->
                        if ((translations[id]?.to ?: "").isBlank()) {
                            updateTranslation(id) { it.copy(to = target) }
                        }
                    }
                }
                refineTargetFromPreferred()
            },
            { _ ->
                // The screen shows the empty state and offers a retry.
            },
        )
    }

    /**
     * Gecko knows the user's preferred translation targets; the platform locale
     * is only a fallback. This quietly overrides a fallback target.
     */
    private fun refineTargetFromPreferred() {
        val preferred = runCatching {
            TranslationsController.RuntimeTranslation.preferredLanguages()
        }.getOrNull() ?: return
        preferred.accept(
            { tags ->
                val match = tags.orEmpty().firstNotNullOfOrNull { tag -> matchLanguage(tag) }
                if (!match.isNullOrBlank()) {
                    translations.keys.toList().forEach { id ->
                        val current = translations[id] ?: TabTranslation()
                        if (current.to.isBlank() || current.to == defaultTargetLanguage()) {
                            updateTranslation(id) { it.copy(to = match) }
                        }
                    }
                }
            },
            { _ -> /* keep the locale-based default */ },
        )
    }

    /** Finds the supported language whose base code matches [tag] ("en-US" → "en"). */
    private fun matchLanguage(tag: String): String? {
        val base = tag.substringBefore('-').lowercase(Locale.US)
        return translateToLanguages.firstOrNull {
            it.code.substringBefore('-').lowercase(Locale.US) == base
        }?.code
    }

    private fun defaultTargetLanguage(): String {
        val codes = translateToLanguages.map { it.code }
        if (codes.isEmpty()) return ""
        val device = Locale.getDefault().language
        return matchLanguage(device) ?: matchLanguage("en") ?: codes.first()
    }

    fun setTranslateFrom(code: String) {
        updateTranslation(activeId) { it.copy(from = code, error = null) }
    }

    fun setTranslateTo(code: String) {
        updateTranslation(activeId) { it.copy(to = code, error = null) }
    }

    /** Translates the active page, downloading the language model if needed. */
    fun translatePage() {
        val tab = activeTab ?: return
        if (tab.isHome || tab.url.isBlank()) {
            showToast("Open a page to translate it")
            return
        }
        val session = tabsManager.session(tab.id) ?: return
        val state = translations[tab.id] ?: TabTranslation()
        val from = state.from.ifBlank { state.detected }
        if (from.isBlank()) {
            updateTranslation(tab.id) {
                it.copy(error = "Pick the language of this page first")
            }
            return
        }
        val to = state.to.ifBlank { defaultTargetLanguage() }
        if (to.isBlank()) {
            updateTranslation(tab.id) {
                it.copy(error = "No translation languages are available")
            }
            return
        }
        if (from == to) {
            updateTranslation(tab.id) {
                it.copy(error = "That is already the page language — pick another")
            }
            return
        }
        val options = TranslationsController.SessionTranslation.TranslationOptions.Builder()
            .downloadModel(true)
            .build()
        updateTranslation(tab.id) { it.copy(from = from, to = to, busy = true, error = null) }
        val result = runCatching {
            session.sessionTranslation?.translate(from, to, options)
        }.getOrNull()
        if (result == null) {
            updateTranslation(tab.id) {
                it.copy(busy = false, error = "Translation is not available for this page")
            }
            return
        }
        result.accept(
            { updateTranslation(tab.id) { it.copy(busy = false, active = true) } },
            { throwable ->
                updateTranslation(tab.id) {
                    it.copy(busy = false, error = translateErrorMessage(throwable))
                }
            },
        )
    }

    /** Puts the original text back on screen. */
    fun restoreTranslation() {
        val tab = activeTab ?: return
        val session = tabsManager.session(tab.id) ?: return
        updateTranslation(tab.id) { it.copy(busy = true, error = null) }
        val result = runCatching { session.sessionTranslation?.restoreOriginalPage() }.getOrNull()
        if (result == null) {
            updateTranslation(tab.id) { it.copy(busy = false) }
            return
        }
        result.accept(
            {
                updateTranslation(tab.id) {
                    it.copy(busy = false, active = false)
                }
            },
            { throwable ->
                updateTranslation(tab.id) {
                    it.copy(busy = false, error = translateErrorMessage(throwable))
                }
            },
        )
    }

    private fun updateTranslation(id: Long, block: (TabTranslation) -> TabTranslation) {
        translations[id] = block(translations[id] ?: TabTranslation())
    }

    /** A fresh document has no translation; keep the language picks. */
    private fun resetTranslation(id: Long) {
        val current = translations[id] ?: return
        if (current.detected.isEmpty() && !current.active && !current.busy &&
            current.error == null
        ) {
            return
        }
        translations[id] = current.copy(detected = "", active = false, busy = false, error = null)
    }

    private fun translateErrorMessage(error: Throwable?): String {
        val translationsError = error as? TranslationsController.TranslationsException
            ?: error?.cause as? TranslationsController.TranslationsException
        return when (translationsError?.code) {
            TranslationsController.TranslationsException.ERROR_ENGINE_NOT_SUPPORTED ->
                "Translation is not supported on this device"
            TranslationsController.TranslationsException.ERROR_LANGUAGE_NOT_SUPPORTED ->
                "That language pair is not supported"
            TranslationsController.TranslationsException.ERROR_MODEL_DOWNLOAD_REQUIRED,
            TranslationsController.TranslationsException.ERROR_MODEL_LANGUAGE_REQUIRED ->
                "Choose both languages before translating"
            TranslationsController.TranslationsException.ERROR_MODEL_COULD_NOT_DOWNLOAD,
            TranslationsController.TranslationsException.ERROR_MODEL_COULD_NOT_RETRIEVE ->
                "The language model could not be downloaded — check your connection"
            TranslationsController.TranslationsException.ERROR_COULD_NOT_LOAD_LANGUAGES ->
                "The list of languages could not be loaded"
            TranslationsController.TranslationsException.ERROR_COULD_NOT_RESTORE ->
                "The original page could not be restored"
            else -> error?.message?.takeIf { it.isNotBlank() }?.let { message ->
                message.replace('-', ' ').replaceFirstChar { it.uppercase() }
            } ?: "Translation failed"
        }
    }

    /** Turns Gecko's state-machine error codes into something readable. */
    private fun translateStateError(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        return when (text) {
            "engine-not-supported" -> "Translation is not supported on this device"
            "language-not-supported", "unsupported-language" ->
                "That language pair is not supported"
            "model-download-required" -> "The language model needs to be downloaded"
            else -> text.replace('-', ' ').replaceFirstChar { it.uppercase() }
        }
    }

    /* ------------------------------------------------------------- passwords */

    var passwordVersion by mutableIntStateOf(0)
        private set

    var passwordSearch by mutableStateOf("")
        private set

    /** Immersive mode: hide the chrome so the page owns the screen. */
    var immersiveMode by mutableStateOf(false)
        private set

    fun toggleImmersive() { immersiveMode = !immersiveMode }

    private fun appContext(): Context = getApplication<Application>().applicationContext

    fun passwords(): List<SavedLogin> = PasswordStore.all(appContext())

    fun passwordsForHost(host: String): List<SavedLogin> =
        PasswordStore.forHost(appContext(), host)

    fun openPasswords() {
        val current = overlay
        passwordReturn = when (current) {
            Overlay.Settings, Overlay.Menu, Overlay.SiteSettings, Overlay.Account -> current
            else -> Overlay.Menu
        }
        clearActiveLoading()
        cancelDownloadPrompt()
        dismissContextMenu()
        overlay = Overlay.Passwords
        compactPill = false
        passwordVersion++
    }

    fun closePasswords() {
        if (overlay != Overlay.Passwords) return
        overlay = passwordReturn
        passwordReturn = Overlay.Menu
        compactPill = false
    }

    fun saveLogin(login: SavedLogin) {
        PasswordStore.upsert(appContext(), login)
        passwordVersion++
    }

    fun deleteLogin(id: String) {
        PasswordStore.remove(appContext(), id)
        passwordVersion++
    }

    fun setNeverSavePassword(host: String, never: Boolean) {
        PasswordStore.setNeverSave(appContext(), host, never)
        passwordVersion++
    }

    fun isNeverSavePassword(host: String): Boolean =
        PasswordStore.isNeverSave(appContext(), host)

    fun setAutofillEnabled(enabled: Boolean) {
        PasswordStore.setAutofillEnabled(appContext(), enabled)
        passwordVersion++
    }

    fun isAutofillEnabled(): Boolean = PasswordStore.isAutofillEnabled(appContext())

    fun setOfferToSave(enabled: Boolean) {
        PasswordStore.setOfferToSave(appContext(), enabled)
        passwordVersion++
    }

    fun isOfferToSave(): Boolean = PasswordStore.isOfferToSave(appContext())

    fun generatePassword(length: Int = 16, symbols: Boolean = true): String =
        PasswordStore.generatePassword(length, symbols)

    fun onPasswordSearchChange(text: String) { passwordSearch = text }

    fun copyPasswordToClipboard(text: String) {
        val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE)
            as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("password", text))
        showToast("Copied")
    }

    fun isAutofillServiceActive(): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) return false
        val am = appContext().getSystemService(android.view.autofill.AutofillManager::class.java)
            ?: return false
        if (!am.hasEnabledAutofillServices()) return false
        val component = am.autofillServiceComponentName ?: return false
        return component.packageName == appContext().packageName
    }

    fun openAutofillSettings() {
        val intent = android.content.Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE).apply {
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { appContext().startActivity(intent) }
    }

    /* ------------------------------------------------------------- default browser */

    var defaultBrowserVersion by mutableIntStateOf(0)
        private set

    fun isDefaultBrowser(): Boolean {
        return try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                val rm = appContext().getSystemService(android.app.role.RoleManager::class.java)
                rm?.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER) == true
            } else {
                val pm = appContext().packageManager
                val intent = android.content.Intent(
                    android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("http://example.com"),
                )
                val info = pm.resolveActivity(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                info?.activityInfo?.packageName == appContext().packageName
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun defaultBrowserIntent(): android.content.Intent? {
        return try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                val rm = appContext().getSystemService(android.app.role.RoleManager::class.java)
                rm?.createRequestRoleIntent(android.app.role.RoleManager.ROLE_BROWSER)
            } else {
                android.content.Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun openDefaultBrowserSettings() {
        val intent = android.content.Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).apply {
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { appContext().startActivity(intent) }
    }

    fun refreshDefaultBrowser() { defaultBrowserVersion++ }

    fun openAbout() {
        val current = overlay
        aboutReturn = when (current) {
            Overlay.Settings, Overlay.Menu, Overlay.SiteSettings, Overlay.Account -> current
            else -> Overlay.Settings
        }
        clearActiveLoading()
        cancelDownloadPrompt()
        dismissContextMenu()
        overlay = Overlay.About
        compactPill = false
    }

    fun closeAbout() {
        if (overlay != Overlay.About) return
        overlay = aboutReturn
        aboutReturn = Overlay.Settings
        compactPill = false
    }

    fun openReleaseNotes() {
        val current = overlay
        releaseNotesReturn = when (current) {
            Overlay.Settings, Overlay.Menu, Overlay.About -> current
            else -> Overlay.Settings
        }
        clearActiveLoading()
        cancelDownloadPrompt()
        dismissContextMenu()
        overlay = Overlay.ReleaseNotes
        compactPill = false
    }

    fun closeReleaseNotes() {
        if (overlay != Overlay.ReleaseNotes) return
        overlay = releaseNotesReturn
        releaseNotesReturn = Overlay.Settings
        compactPill = false
    }

    fun answerButton(id: Long, confirm: Boolean) {
        answeringPromptIds.add(id)
        try {
            val prompt = promptObjects[id] as? GeckoSession.PromptDelegate.ButtonPrompt
            val response = prompt?.let {
                runCatching { it.confirm(if (confirm) 0 else 1) }.getOrNull()
            }
            completePrompt(id, response ?: prompt?.dismiss())
        } finally {
            answeringPromptIds.remove(id)
        }
    }

    fun answerText(id: Long, text: String) {
        answeringPromptIds.add(id)
        try {
            val prompt = promptObjects[id] as? GeckoSession.PromptDelegate.TextPrompt
            val response = prompt?.let { runCatching { it.confirm(text) }.getOrNull() }
            completePrompt(id, response ?: prompt?.dismiss())
        } finally {
            answeringPromptIds.remove(id)
        }
    }

    fun answerChoice(id: Long, optionId: String) {
        answeringPromptIds.add(id)
        try {
            val prompt = promptObjects[id] as? GeckoSession.PromptDelegate.ChoicePrompt
            val choice = prompt?.choices?.firstOrNull { it.id == optionId }
            val response = when {
                prompt == null -> null
                choice != null -> runCatching { prompt.confirm(choice) }.getOrNull()
                else -> prompt.dismiss()
            }
            completePrompt(id, response ?: prompt?.dismiss())
        } finally {
            answeringPromptIds.remove(id)
        }
    }

    fun answerAuth(id: Long, username: String, password: String) {
        answeringPromptIds.add(id)
        try {
            val prompt = promptObjects[id] as? GeckoSession.PromptDelegate.AuthPrompt
            val response = if (prompt != null && (username.isNotBlank() || password.isNotBlank())) {
                runCatching { prompt.confirm(username, password) }.getOrNull()
            } else {
                prompt?.dismiss()
            }
            completePrompt(id, response ?: prompt?.dismiss())
        } finally {
            answeringPromptIds.remove(id)
        }
    }

    fun answerFilePick(id: Long, uri: Uri?) {
        val request = filePickerRequest
        if (request == null || request.id != id) return
        filePickerRequest = null
        answeringPromptIds.add(id)
        try {
            val prompt = promptObjects[id] as? GeckoSession.PromptDelegate.FilePrompt
            val response = if (prompt != null && uri != null) {
                runCatching { prompt.confirm(application, uri) }.getOrNull()
            } else {
                prompt?.dismiss()
            }
            completePrompt(id, response ?: prompt?.dismiss())
        } finally {
            answeringPromptIds.remove(id)
        }
    }

    fun cancelFilePick(id: Long) {
        answerFilePick(id, null)
    }

    fun cancelPrompt() {
        val current = browserPrompt ?: return
        cancelPromptById(current.id)
        browserPrompt = null
    }

    fun answerExternalLink(id: Long, open: Boolean) {
        val link = browserPrompt as? BrowserPromptState.ExternalLink ?: return
        if (link.id != id) return
        browserPrompt = null
        if (open) openExternal(link.url)
    }

    fun answerExtensionInstall(id: Long, allow: Boolean, useInPrivate: Boolean = false) {
        val prompt = browserPrompt as? BrowserPromptState.ExtensionInstall
        val name = prompt?.name.orEmpty()
        val dataGranted = prompt?.dataCollectionPermissions?.isNotEmpty() == true
        android.util.Log.d("HZ-Ext", "answer id=$id allow=$allow private=$useInPrivate name=$name")
        if (browserPrompt?.id == id) browserPrompt = null
        val result = extensionInstallResults.remove(id) ?: return

        // Persist the choice BEFORE completing Gecko's result: the install
        // callback reads this pref as soon as the add-on is installed, and
        // GeckoResult.complete() can dispatch that callback immediately.
        if (allow && name.isNotBlank()) setExtensionPrivate(name, useInPrivate, notify = false)

        runCatching {
            // GeckoView 161: PermissionPromptResponse(permissionsGranted,
            // privateModeGranted, technicalDataGranted). Keep privateModeGranted
            // true so Gecko does not cancel the install (-100); the user's real
            // private-tab choice is applied with setAllowedInPrivateBrowsing.
            result.complete(WebExtension.PermissionPromptResponse(allow, true, dataGranted))
        }
        if (allow) {
            extensionBadge = true
            showToast("Installing add-on…")
        }
    }

    /** Firefox-style: Gecko metadata is authoritative, pref is only a fallback. */
    fun extensionAllowedInPrivate(item: ExtensionItem): Boolean =
        extensionObjects[item.id]?.metaData?.allowedInPrivateBrowsing
            ?: prefs.getBoolean("ext_private_${item.id}", item.allowedInPrivateBrowsing)

    fun setExtensionPrivate(item: ExtensionItem, value: Boolean) {
        prefs.edit().putBoolean("ext_private_${item.id}", value).apply()
        extensionObjects[item.id]?.let { ext ->
            runCatching {
                runtime.webExtensionController.setAllowedInPrivateBrowsing(ext, value)
                    .accept({ refreshExtensions() }, { showToast("Could not change private access") })
            }
        }
    }

    /** Firefox-style automatic update mode: 0 default, 1 on, 2 off. */
    fun extensionUpdateMode(id: String): Int = prefs.getInt("ext_update_mode_$id", 0)

    fun setExtensionUpdateMode(id: String, mode: Int) {
        prefs.edit().putInt("ext_update_mode_$id", mode).apply()
    }

    fun extensionAllowedInPrivate(name: String): Boolean =
        prefs.getBoolean("ext_private_$name", false)

    fun setExtensionPrivate(name: String, value: Boolean, notify: Boolean = true) {
        prefs.edit().putBoolean("ext_private_$name", value).apply()
        // During a fresh install the add-on is not in `extensions` yet; the
        // install callback reads the pref above and applies it once it exists.
        extensions.firstOrNull { it.name == name }?.let { item ->
            extensionObjects[item.id]?.let { ext ->
                runCatching {
                    runtime.webExtensionController.setAllowedInPrivateBrowsing(ext, value)
                }
            }
        }
        if (notify) {
            showToast("$name ${if (value) "can" else "cannot"} be used in private tabs")
        }
    }

    fun dismissPromptsForTab(tabId: Long) {
        val current = browserPrompt
        if (current != null && current.tabId == tabId) cancelPrompt()
        val popup = popupBlocked
        if (popup != null && popup.tabId == tabId) dismissPopupNotice()
        val file = filePickerRequest
        if (file != null && promptObjects[file.id] != null) cancelFilePick(file.id)
        if (permissionPrompt != null) cancelPermissionPrompt()
    }

    /* -------------------------------------------------------------- permissions */

    fun sitePermission(host: String, kind: PermissionKind): Boolean? {
        if (host.isBlank()) return null
        return permissionsByHost["$host|${kind.key}"]
    }

    fun setSitePermission(host: String, kind: PermissionKind, allowed: Boolean?) {
        if (host.isBlank()) return
        if (allowed == null) {
            permissionsByHost.remove("$host|${kind.key}")
            scope.launch { withContext(Dispatchers.IO) { settingsStore.clearPermission(host, kind.key) } }
        } else {
            rememberPermission(host, kind, allowed)
        }
    }

    private fun rememberPermission(host: String, kind: PermissionKind, allowed: Boolean) {
        permissionsByHost["$host|${kind.key}"] = allowed
        scope.launch {
            withContext(Dispatchers.IO) { settingsStore.setPermission(host, kind.key, allowed) }
        }
    }

    private fun askPermission(kind: PermissionKind, host: String, target: PermissionTarget) {
        // One site question fits in the pill. Answer the previous one (deny) so
        // its GeckoResult/MediaCallback isn't left hanging by an overwrite.
        cancelPermissionPrompt()
        val id = nextPromptId++
        permissionTargets[id] = target
        permissionPrompt = PermissionPromptState(id, kind, host)
        compactPill = false
    }

    fun answerPermission(allow: Boolean, remember: Boolean) {
        val prompt = permissionPrompt ?: return
        permissionPrompt = null
        val target = permissionTargets.remove(prompt.id) ?: return
        if (remember) rememberPermission(prompt.host, prompt.kind, allow)
        when (target) {
            is PermissionTarget.Content -> {
                val value = if (allow) {
                    GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                } else {
                    GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                }
                runCatching { target.result.complete(value) }
                // Mirror the choice into Gecko's permission store so a remembered
                // answer survives even when the delegate isn't consulted first.
                runCatching {
                    runtime.storageController.setPermission(
                        target.permission,
                        if (remember) value
                        else GeckoSession.PermissionDelegate.ContentPermission.VALUE_PROMPT,
                    )
                }
            }

            is PermissionTarget.Media -> {
                if (allow) {
                    runCatching { target.callback.grant(target.video, target.audio) }
                } else {
                    runCatching { target.callback.reject() }
                }
            }
        }
    }

    fun cancelPermissionPrompt() {
        answerPermission(allow = false, remember = false)
    }

    private fun ensureRuntimePermissions(
        permissions: List<String>,
        onResult: (Boolean) -> Unit,
    ) {
        val missing = permissions.distinct().filter {
            ContextCompat.checkSelfPermission(application, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            onResult(true)
            return
        }
        if (androidPermissionRequest != null) {
            // The system dialog is a single slot; queue the rest instead of
            // denying them, so a burst of requests is serialized not lost.
            pendingPermissionRequests.add(missing to onResult)
            return
        }
        startPermissionRequest(missing, onResult)
    }

    private fun startPermissionRequest(missing: List<String>, onResult: (Boolean) -> Unit) {
        val id = nextPromptId++
        runtimePermissionCallbacks[id] = onResult
        androidPermissionRequest = AndroidPermissionRequest(id, missing)
    }

    private fun drainPermissionQueue() {
        val next = pendingPermissionRequests.poll() ?: return
        startPermissionRequest(next.first, next.second)
    }

    fun onAndroidPermissionsResult(result: Map<String, Boolean>) {
        val request = androidPermissionRequest ?: return
        androidPermissionRequest = null
        val callback = runtimePermissionCallbacks.remove(request.id) ?: return
        val granted = request.permissions.all { result[it] == true }
        callback(granted)
        drainPermissionQueue()
    }

    fun onAndroidPermissionsCanceled() {
        val request = androidPermissionRequest ?: return
        androidPermissionRequest = null
        runtimePermissionCallbacks.remove(request.id)?.invoke(false)
        drainPermissionQueue()
    }

    private fun permissionKind(permission: Int): PermissionKind? = when (permission) {
        GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION -> PermissionKind.Location
        GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION -> PermissionKind.Notifications
        GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE,
        GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
        -> null
        else -> null
    }

    private fun androidPermissionsFor(kind: PermissionKind): List<String> = when (kind) {
        PermissionKind.Camera -> listOf(Manifest.permission.CAMERA)
        PermissionKind.Microphone -> listOf(Manifest.permission.RECORD_AUDIO)
        PermissionKind.Location -> listOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        PermissionKind.Notifications ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                listOf(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                emptyList()
            }
    }

    /* ---------------------------------------------------------- external links */

    private fun askExternalLink(tabId: Long, url: String, appName: String) {
        if (openLinksMode == "off") return
        val existing = browserPrompt
        if (existing is BrowserPromptState.ExternalLink && existing.url == url) return
        if (existing != null) clearShownPrompt()
        browserPrompt = BrowserPromptState.ExternalLink(nextPromptId++, tabId, url, appName)
        compactPill = false
    }

    private fun openExternal(url: String, packageName: String? = null) {
        if (url.isBlank()) return
        val intent = if (url.startsWith("intent:", ignoreCase = true)) {
            runCatching { Intent.parseUri(url, Intent.URI_INTENT_SCHEME) }.getOrNull()
        } else {
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
        }
        if (intent == null) {
            showToast("No app can open this link")
            return
        }
        if (packageName != null) intent.setPackage(packageName)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            application.startActivity(intent)
        } catch (_: Throwable) {
            showToast("No app can open this link")
        }
    }

    private data class LinkApp(val packageName: String, val label: String)

    /**
     * Returns the user's default non-browser handler for [url]. Resolving the
     * default (instead of picking the first of MATCH_ALL) is what stops us
     * handing links to random installed browsers.
     */
    private fun appForLink(url: String): LinkApp? {
        val pm = application.packageManager
        val uri = Uri.parse(url)
        val host = uri.host?.lowercase(Locale.US).orEmpty()

        // Android often leaves YouTube links with a browser as the default.
        // Route them to the YouTube app explicitly when it is installed.
        if (host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be") {
            val yt = "com.google.android.youtube"
            if (runCatching { pm.getApplicationInfo(yt, 0) }.isSuccess) {
                return LinkApp(yt, "YouTube")
            }
        }

        val intent = Intent(Intent.ACTION_VIEW, uri)
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addCategory(Intent.CATEGORY_DEFAULT)
        val resolved = try {
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        } catch (_: Throwable) {
            null
        }
        val pkg = resolved?.activityInfo?.packageName ?: return null
        if (pkg == application.packageName || isBrowserPackage(pkg)) return null
        val label = runCatching {
            pm.getApplicationLabel(resolved.activityInfo.applicationInfo).toString()
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg
        return LinkApp(pkg, label)
    }

    private fun isBrowserPackage(pkg: String): Boolean {
        if (pkg in BROWSER_PACKAGES) return true
        val tail = pkg.substringAfterLast('.').lowercase(Locale.US)
        return listOf("browser", "chrome", "firefox", "duckduckgo", "brave", "opera", "vivaldi", "kiwi")
            .any { tail.contains(it) }
    }

    /* ------------------------------------------------------------ intent entry */

    fun handleIntent(intent: Intent?) {
        if (intent == null) return
        // On a cold start the activity is created before tabs and settings are
        // restored; hold the intent so it can't wipe the restored tab list.
        if (!bootstrappedState) {
            pendingIntent = intent
            return
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_DOWNLOADS, false)) {
            openDownloads()
            return
        }
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val url = intent.dataString ?: return
                if (fxaSync.handleIntent(intent.data)) {
                    fxaSignedIn = fxaSync.isSignedIn
                    fxaEmail = fxaSync.email
                    fxaAvatar = fxaSync.avatarUrl
                    fxaDisplayName = fxaSync.displayName
                    fxaLastError = fxaSync.lastError
                    showToast("Mozilla account connected")
                    syncSpacesNow()
                    return
                }
                val scheme = runCatching { Uri.parse(url).scheme?.lowercase(Locale.US) }.getOrNull()
                if (scheme == "http" || scheme == "https" || scheme == "about" || scheme == "file") {
                    openInNewTab(url)
                } else {
                    openExternal(url)
                }
            }

            Intent.ACTION_WEB_SEARCH -> {
                val query = intent.getStringExtra(SearchManager.QUERY) ?: return
                openQueryInNewTab(query)
            }

            Intent.ACTION_SEND -> {
                if (!intent.type.orEmpty().startsWith("text/")) return
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim() ?: return
                if (text.isEmpty()) return
                if (looksLikeUrl(text)) openInNewTab(toUrl(text)) else openQueryInNewTab(text)
            }
        }
    }

    private fun openQueryInNewTab(query: String) {
        val url = currentEngine.urlTemplate.replace("%s", Uri.encode(query))
        openInNewTab(url)
    }

    /* --------------------------------------------------------------- navigation */

    private fun recordNavigation(id: Long, url: String) {
        val history = histories.getOrPut(id) { History() }
        val current = history.urls.getOrNull(history.index)
        if (current == url) return
        // Navigated to a different URL than the tracked one: drop anything
        // ahead of it and append the new entry.
        while (history.urls.size > history.index + 1) history.urls.removeAt(history.urls.size - 1)
        history.urls.add(url)
        history.index = history.urls.size - 1
    }

    fun submit(input: String) {
        val text = input.trim()
        if (text.isEmpty()) return
        cancelDownloadPrompt()
        dismissContextMenu()
        val url = toUrl(text)
        clearTemporaryEngine()
        // Every search completes into a new tab; carry the privacy choice made
        // in the sheet into that tab, then reset for the next search.
        val privateSearch = pendingPrivateSearch
        val id = addTab(url = url, privateTab = privateSearch)
        pendingPrivateSearch = false
        closeOverlay()
        expandPill()
        syncZoomForActive()
        suggestions = emptyList()
        historySuggestions = emptyList()
    }

    private fun historySeed(id: Long, url: String) {
        val history = histories.getOrPut(id) { History() }
        while (history.urls.size > history.index + 1) history.urls.removeAt(history.urls.size - 1)
        history.urls.add(url)
        history.index = history.urls.size - 1
    }

    fun goBack() {
        val tab = activeTab ?: return
        if (!tab.canGoBack) return
        resetOfflineRetries(tab.id)
        noLoadUi.add(tab.id)
        clearLoadingNow(tab.id)
        loadingJobs.remove(tab.id)?.cancel()
        tabsManager.session(tab.id)?.goBack()
        expandPill()
        loadZoomEnd++
    }

    fun goForward() {
        val tab = activeTab ?: return
        if (!tab.canGoForward) return
        resetOfflineRetries(tab.id)
        noLoadUi.add(tab.id)
        clearLoadingNow(tab.id)
        loadingJobs.remove(tab.id)?.cancel()
        tabsManager.session(tab.id)?.goForward()
        expandPill()
        loadZoomEnd++
    }

    fun reload() {
        val tab = activeTab ?: return
        if (tab.isHome) return
        resetOfflineRetries(tab.id)
        noLoadUi.remove(tab.id)
        tabsManager.session(tab.id)?.reload()
        expandPill()
    }

    private fun resetOfflineRetries(id: Long) {
        offlineRetries.remove(id)
        offlineFailedUrl.remove(id)
        offlineJobs.remove(id)?.cancel()
    }

    /** Leaves a page's fullscreen video and restores the chrome. */
    fun exitFullscreen() {
        if (!fullscreen) return
        fullscreen = false
        runCatching { tabsManager.session(activeId)?.exitFullScreen() }
    }

    /** Called from the activity when the app goes to the background. */
    fun onActivityPause() {
        exitFullscreen()
    }

    fun stop() {
        val tab = activeTab ?: return
        tabsManager.session(tab.id)?.stop()
        clearLoadingNow(tab.id)
        loadingJobs.remove(tab.id)?.cancel()
        loadZoomEnd++
    }

    /* ---- history and tab gestures --------------------------------------- */

    private var navNoticeJob: Job? = null

    fun navGesture(forward: Boolean) {
        val tab = activeTab ?: return
        val history = histories.getOrPut(tab.id) { History() }
        val canMove = if (forward) tab.canGoForward else tab.canGoBack
        val target = history.urls.getOrNull((if (forward) history.index + 1 else history.index - 1).coerceAtLeast(0))
        if (canMove) {
            if (forward) {
                history.index = (history.index + 1).coerceAtMost((history.urls.size - 1).coerceAtLeast(0))
                goForward()
            } else {
                history.index = (history.index - 1).coerceAtLeast(0)
                goBack()
            }
            tabSwitch = TabSwitch(if (forward) 1 else -1)
        }
        navNotice = NavNotice(forward = forward, url = target)
        navNoticeJob?.cancel()
        navNoticeJob = scope.launch {
            delay(1150)
            navNotice = null
        }
    }

    fun clearNavNotice() {
        navNoticeJob?.cancel()
        navNotice = null
    }

    /** Horizontal swipes on the plus walk the open tabs. */
    fun switchTab(delta: Int) {
        if (tabs.size < 2) return
        val idx = tabs.indexOfFirst { it.id == activeId }
        if (idx < 0) return
        val next = tabs[(idx + delta + tabs.size) % tabs.size]
        selectTab(next.id)
        // Set after selectTab cleared it: this is a swipe, so slide the page in
        // from the side the swipe came from.
        tabSwitch = TabSwitch(delta)
    }

    fun consumeTabSwitch() {
        tabSwitch = null
    }

    /** Tapping the menu address hands the whole URL to the search field. */
    fun editAddressBar() {
        val tab = activeTab ?: run {
            openSearch()
            return
        }
        if (tab.isHome || tab.url.isBlank()) {
            openSearch()
            return
        }
        val full = if (tab.url.startsWith("http://") || tab.url.startsWith("https://")) tab.url
        else "https://${tab.url}"
        openSearch(full)
    }

    /* ------------------------------------------------------------- page tools */

    fun toggleDesktopSite() {
        val tab = activeTab ?: return
        val next = !tab.desktopMode
        updateTab(tab.id) { it.copy(desktopMode = next) }
        applyDesktop(tab.id, next)
        val host = hostOf(tab.url)
        if (host.isNotBlank() && host != "new tab") {
            desktopByHost[host] = next
            scope.launch { withContext(Dispatchers.IO) { settingsStore.setDesktop(host, next) } }
        }
        if (!tab.isHome) {
            tabsManager.session(tab.id)?.reload(GeckoSession.LOAD_FLAGS_BYPASS_CACHE)
        }
    }

    private fun applyDesktop(id: Long, enabled: Boolean) {
        val session = tabsManager.session(id) ?: return
        session.settings.userAgentMode = if (enabled) {
            GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
        } else {
            GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        }
        session.settings.viewportMode = if (enabled) {
            GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
        } else {
            GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        }
    }

    /** Sets the global page text scale from the Settings text-size picker. */
    fun updateZoom(percent: Int) {
        val next = percent.coerceIn(100, 200)
        zoom = next
        applyZoom(next)
        val host = hostOfActive()
        if (host.isNotBlank()) {
            zoomByHost[host] = next
            scope.launch { withContext(Dispatchers.IO) { settingsStore.setZoom(host, next) } }
        }
    }

    fun changeZoom(delta: Int) {
        val next = (zoom + delta).coerceIn(100, 200)
        zoom = next
        applyZoom(next)
        val host = hostOfActive()
        if (host.isNotBlank()) {
            zoomByHost[host] = next
            scope.launch { withContext(Dispatchers.IO) { settingsStore.setZoom(host, next) } }
        }
    }

    fun resetZoom() {
        zoom = 100
        applyZoom(100)
        val host = hostOfActive()
        if (host.isNotBlank()) {
            zoomByHost[host] = 100
            scope.launch { withContext(Dispatchers.IO) { settingsStore.setZoom(host, 100) } }
        }
    }

    private fun applyZoom(percent: Int) {
        runtime.settings.setFontInflationEnabled(true)
        runtime.settings.setFontSizeFactor(percent.coerceIn(100, 200) / 100f)
    }

    private fun hostOfActive(): String {
        val tab = activeTab ?: return ""
        if (tab.isHome || tab.url.isBlank()) return ""
        return hostOf(tab.url)
    }

    private fun syncZoomForHost(url: String) {
        val host = hostOf(url)
        val saved = (zoomByHost[host] ?: 100).coerceIn(100, 200)
        if (saved != zoom) {
            zoom = saved
            applyZoom(saved)
        }
    }

    private fun syncZoomForActive() {
        val host = hostOfActive()
        val saved = if (host.isBlank()) 100 else (zoomByHost[host] ?: 100).coerceIn(100, 200)
        zoom = saved
        applyZoom(saved)
    }

    fun copyCurrentUrl() {
        val url = activeTab?.url.orEmpty()
        if (url.isBlank()) return
        val cm = getApplication<Application>()
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("url", url))
        showToast("Copied")
    }

    fun shareCurrentUrl() {
        val tab = activeTab ?: return
        val url = tab.url
        if (url.isBlank()) return
        val title = tab.title.ifBlank { hostOf(url) }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "$title\n$url")
            putExtra(Intent.EXTRA_TITLE, title)
        }
        val chooser = Intent.createChooser(send, "Share page").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            getApplication<Application>().startActivity(chooser)
        } catch (_: Throwable) {
            showToast("No app can share this page")
        }
    }

    fun openUrlExternally(url: String) = openExternal(url)

    /* ---------------------------------------------------------------- extension */

    private fun configureExtensions() {
        val controller = runtime.webExtensionController
        controller.promptDelegate = object : WebExtensionController.PromptDelegate {
            override fun onInstallPromptRequest(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
                dataCollectionPermissions: Array<String>,
            ): GeckoResult<WebExtension.PermissionPromptResponse>? {
                // Only one install question fits in browserPrompt. If another
                // install arrives while one is pending, deny the newcomer at
                // once instead of replacing the first prompt's UI and leaving
                // its GeckoResult stranded (nor its -100 from a sweep).
                if (extensionInstallResults.isNotEmpty()) {
                    showToast("Another add-on install is waiting — try again shortly")
                    return GeckoResult.fromValue(
                        WebExtension.PermissionPromptResponse(false, false, false),
                    )
                }
                clearShownPrompt()
                val id = nextPromptId++
                val result = GeckoResult<WebExtension.PermissionPromptResponse>()
                // Keep this id out of any later sweep too: completing it early
                // with a denial is what produced -100 before the user answered.
                extensionInstallResults[id] = result
                browserPrompt = BrowserPromptState.ExtensionInstall(
                    id = id,
                    name = extension.metaData?.name ?: "Add-on",
                    permissions = permissions?.toList().orEmpty(),
                    origins = origins?.toList().orEmpty(),
                    dataCollectionPermissions = dataCollectionPermissions?.toList().orEmpty(),
                    icon = null,
                )
                // Load the icon asynchronously so the prompt never blocks Gecko's thread.
                runCatching { extension.metaData?.icon?.getBitmap(64) }
                    .getOrNull()?.accept(
                        { bitmap ->
                            val current = browserPrompt as? BrowserPromptState.ExtensionInstall
                                ?: return@accept
                            if (current.id == id) {
                                browserPrompt = current.copy(icon = bitmap)
                            }
                        },
                        { /* icon stays a puzzle glyph */ },
                    )
                compactPill = false
                return result
            }

            override fun onUpdatePrompt(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
                dataCollectionPermissions: Array<String>,
            ): GeckoResult<AllowOrDeny>? = GeckoResult.allow()

            override fun onOptionalPrompt(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
                dataCollectionPermissions: Array<String>,
            ): GeckoResult<AllowOrDeny>? = GeckoResult.deny()
        }
        // GeckoView 161 only fills baseUrl/optionsPageUrl once an add-on has
        // fully started. Re-list on readiness so the Options action appears
        // without an app restart (otherwise its URL stays blank and the page
        // cannot be opened at all).
        controller.setAddonManagerDelegate(object : WebExtensionController.AddonManagerDelegate {
            override fun onReady(extension: WebExtension) = refreshExtensions()
            override fun onInstalled(extension: WebExtension) = refreshExtensions()
            override fun onUninstalled(extension: WebExtension) = refreshExtensions()
            override fun onEnabled(extension: WebExtension) = refreshExtensions()
            override fun onDisabled(extension: WebExtension) = refreshExtensions()
            override fun onOptionalPermissionsChanged(extension: WebExtension) = refreshExtensions()
        })
    }

    /** GV 161 routes runtime.openOptionsPage()/tabs.create here. */
    private val extensionTabDelegate = object : WebExtension.TabDelegate {
        override fun onNewTab(
            extension: WebExtension,
            details: WebExtension.CreateTabDetails,
        ): GeckoResult<GeckoSession> {
            val url = details.url.orEmpty()
            val id = addTab(url = url, title = hostOf(url))
            return GeckoResult.fromValue(tabsManager.session(id))
        }

        override fun onOpenOptionsPage(extension: WebExtension) {
            val item = extensions.firstOrNull { it.id == extension.id }
            if (item != null) {
                openExtensionOptions(item)
            } else {
                val url = runCatching { extension.metaData?.optionsPageUrl }.getOrNull().orEmpty()
                if (url.isBlank()) showToast("This add-on has no options page")
                else addTab(url = url, title = extension.metaData?.name ?: "Add-on")
            }
        }
    }

    private val extensionActionDelegate = object : WebExtension.ActionDelegate {
        override fun onBrowserAction(
            extension: WebExtension,
            session: GeckoSession?,
            action: WebExtension.Action,
        ) {
            if (session == null) defaultBrowserActions[extension.id] = action
            val default = defaultBrowserActions[extension.id]
            extensionActions[extension.id] =
                if (session != null && default != null) action.withDefault(default) else action
        }

        override fun onPageAction(
            extension: WebExtension,
            session: GeckoSession?,
            action: WebExtension.Action,
        ) {
            if (session == null) defaultPageActions[extension.id] = action
            val default = defaultPageActions[extension.id]
            extensionActions[extension.id] =
                if (session != null && default != null) action.withDefault(default) else action
        }

        override fun onOpenPopup(
            extension: WebExtension,
            action: WebExtension.Action,
        ): GeckoResult<GeckoSession> {
            extensionActions[extension.id] = action
            // GV tracks one popup at a time; reusing it avoids stacking sessions.
            val existing = extensionPopupSession
            if (popupExtensionId == extension.id && existing != null) {
                return GeckoResult.fromValue(existing)
            }
            return openExtensionPopup(extension, action)
        }

        override fun onTogglePopup(
            extension: WebExtension,
            action: WebExtension.Action,
        ): GeckoResult<GeckoSession>? {
            extensionActions[extension.id] = action
            if (popupExtensionId == extension.id && extensionPopupSession != null) {
                closeExtensionPopup()
                return null // @Nullable in GV 161: closing the popup means no session
            }
            return openExtensionPopup(extension, action)
        }
    }

    /** An add-on popup can call window.close(); dismiss our host with it. */
    private val extensionPopupContentDelegate = object : GeckoSession.ContentDelegate {
        override fun onCloseRequest(session: GeckoSession) {
            if (session === extensionPopupSession) closeExtensionPopup()
        }
    }

    /**
     * The app's entire contract with Gecko: hand it a fresh session. Gecko sets
     * the isExtensionPopup flag and loads the add-on's popup URI itself —
     * WebExtension.Action exposes no popupUri to us.
     */
    private fun openExtensionPopup(
        extension: WebExtension,
        action: WebExtension.Action,
    ): GeckoResult<GeckoSession> {
        // A popup is a new, topmost surface: tear down the mini menu and the
        // search sheet first so they can't sit behind or steal focus from it.
        val returnTo: Overlay
        if (overlay == Overlay.ExtensionMenu) {
            closeExtensionMenu()
            returnTo = Overlay.None
        } else if (overlay == Overlay.Search) {
            closeOverlay()
            searchExpanded = false
            returnTo = Overlay.None
        } else {
            returnTo = overlay
        }
        closeExtensionPopup(returnToPrevious = false)
        popupReturn = returnTo
        val session = GeckoSession(
            GeckoSessionSettings.Builder().usePrivateMode(activeTabIsPrivate).build(),
        )
        session.open(runtime)
        session.contentDelegate = extensionPopupContentDelegate
        extensionPopupSession = session
        popupExtensionId = extension.id
        extensionPopupTitle = action.title ?: extension.metaData?.name ?: "Extension"
        overlay = Overlay.ExtensionPopup
        compactPill = false
        android.util.Log.i("HZ-Ext", "openPopup ${extension.id} ${extension.metaData?.name}")
        return GeckoResult.fromValue(session)
    }

    fun closeExtensionPopup(returnToPrevious: Boolean = true) {
        extensionPopupSession?.close()
        extensionPopupSession = null
        popupExtensionId = null
        extensionPopupTitle = ""
        if (overlay == Overlay.ExtensionPopup) {
            overlay = if (returnToPrevious) popupReturn else Overlay.None
        }
        popupReturn = Overlay.None
        compactPill = false
    }

    /**
     * Gecko hands out add-on icons asynchronously via [org.mozilla.geckoview.Image.getBitmap];
     * refresh the list once each bitmap arrives so the rows can draw the real icon.
     */
    private fun loadExtensionIcons(items: List<ExtensionItem>) {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        items.forEach { item ->
            val extension = extensionObjects[item.id] ?: return@forEach
            val meta = extension.metaData ?: return@forEach
            val result = runCatching { meta.icon?.getBitmap(96) }.getOrNull() ?: return@forEach
            result.withHandler(handler).accept(
                { bitmap ->
                    if (bitmap != null) {
                        val current = extensions
                        extensions = current.map { if (it.id == item.id) it.copy(icon = bitmap) else it }
                    }
                },
                { /* keep the placeholder glyph */ },
            )
        }
    }

    fun refreshExtensions() {
        try {
            runtime.webExtensionController.list().accept(
                { list ->
                    val mapped = mutableListOf<ExtensionItem>()
                    extensionObjects.clear()
                    list.orEmpty().forEach { extension ->
                        extensionObjects[extension.id] = extension
                        runCatching { extension.setActionDelegate(extensionActionDelegate) }
                        runCatching { extension.setTabDelegate(extensionTabDelegate) }
                        tabsManager.all.values.forEach { session ->
                            runCatching {
                                session.webExtensionController.setActionDelegate(
                                    extension, extensionActionDelegate,
                                )
                            }
                        }
                        val meta = extension.metaData
                        val base = meta?.baseUrl.orEmpty()
                        val rawOptions = meta?.optionsPageUrl.orEmpty()
                        val optionsUrl = when {
                            rawOptions.isBlank() -> ""
                            rawOptions.startsWith("moz-extension") || rawOptions.startsWith("http") || rawOptions.startsWith("about:") -> rawOptions
                            base.isNotBlank() -> base.trimEnd('/') + "/" + rawOptions.trimStart('/')
                            else -> rawOptions
                        }
                        mapped += ExtensionItem(
                            id = extension.id,
                            name = meta?.name ?: extension.id,
                            version = meta?.version.orEmpty(),
                            description = meta?.description.orEmpty(),
                            enabled = meta?.enabled ?: true,
                            permissions = meta?.requiredPermissions?.toList().orEmpty(),
                            origins = meta?.requiredOrigins?.toList().orEmpty(),
                            optionalPermissions = meta?.optionalPermissions?.toList().orEmpty(),
                            optionalOrigins = meta?.optionalOrigins?.toList().orEmpty(),
                            grantedOptionalPermissions = meta?.grantedOptionalPermissions?.toList().orEmpty(),
                            grantedOptionalOrigins = meta?.grantedOptionalOrigins?.toList().orEmpty(),
                            updateDate = meta?.updateDate.orEmpty(),
                            amoListingUrl = meta?.amoListingUrl.orEmpty(),
                            homepageUrl = meta?.homepageUrl.orEmpty(),
                            optionsPageUrl = optionsUrl,
                            openOptionsPageInTab = meta?.openOptionsPageInTab != false,
                            allowedInPrivateBrowsing = meta?.allowedInPrivateBrowsing ?: false,
                            incognito = meta?.incognito.orEmpty(),
                            creatorName = meta?.creatorName.orEmpty(),
                            creatorUrl = meta?.creatorUrl.orEmpty(),
                            fullDescription = meta?.fullDescription.orEmpty(),
                            averageRating = meta?.averageRating ?: 0.0,
                            reviewCount = meta?.reviewCount ?: 0,
                            blocklistState = meta?.blocklistState ?: 0,
                            signedState = meta?.signedState ?: 0,
                            temporary = meta?.temporary ?: false,
                            requiredDataCollection = meta?.requiredDataCollectionPermissions?.toList().orEmpty(),
                            optionalDataCollection = meta?.optionalDataCollectionPermissions?.toList().orEmpty(),
                            grantedOptionalDataCollection = meta?.grantedOptionalDataCollectionPermissions?.toList().orEmpty(),
                        )
                    }
                    extensions = mapped
                    loadExtensionIcons(mapped)
                },
                { /* listing failures leave the last snapshot in place */ },
            )
        } catch (_: Throwable) {
            // Extensions are optional.
        }
    }

    fun installExtension(uri: Uri) {
        try {
            // GeckoView installs from a URL/file path, so stage the picked XPI in cache.
            val staged = File(application.cacheDir, "addon-${System.currentTimeMillis()}.xpi")
            application.contentResolver.openInputStream(uri)?.use { input ->
                staged.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IllegalStateException("Cannot read the chosen file")
            installFromUri(Uri.fromFile(staged))
        } catch (_: Throwable) {
            showToast("Add-on install failed")
        }
    }

    fun installExtensionFromUrl(url: String) {
        if (url.isBlank()) return
        installFromUri(Uri.parse(url))
    }

    private fun installFromUri(uri: Uri) {
        try {
            // Local XPI files need the file installation method; remote URLs go
            // through the normal install path.
            val local = uri.scheme == "file" || uri.scheme == "content"
            val result = if (local) {
                runtime.webExtensionController.install(
                    uri.toString(),
                    WebExtensionController.INSTALLATION_METHOD_FROM_FILE,
                )
            } else {
                runtime.webExtensionController.install(uri.toString())
            }
            result.accept(
                { ext ->
                    extensionBadge = true
                    refreshExtensions()
                    val name = ext?.metaData?.name.orEmpty()
                    val private = prefs.getBoolean("ext_private_$name", false)
                    ext?.let { installed ->
                        runCatching {
                            runtime.webExtensionController.setAllowedInPrivateBrowsing(installed, private)
                        }
                    }
                    showToast("Add-on installed")
                },
                { error ->
                    val code = (error as? WebExtension.InstallException)?.code
                    val detail = when (code) {
                        -100 -> " (cancelled by prompt)"
                        -5 -> " (unsigned add-on)"
                        null -> ""
                        else -> " ($code)"
                    }
                    android.util.Log.e("HZ-Ext", "install failed: ${error?.message ?: "unknown"}")
                    showToast("Add-on install failed$detail")
                },
            )
        } catch (t: Throwable) {
            android.util.Log.e("HZ-Ext", "install exception: ${t.message}", t)
            showToast("Add-on install failed")
        }
    }

    fun toggleExtension(item: ExtensionItem) {
        val extension = extensionObjects[item.id] ?: return
        val controller = runtime.webExtensionController
        val result = if (item.enabled) {
            controller.disable(extension, WebExtensionController.EnableSource.USER)
        } else {
            controller.enable(extension, WebExtensionController.EnableSource.USER)
        }
        result.accept(
            {
                refreshExtensions()
                showToast(if (item.enabled) "Add-on disabled" else "Add-on enabled")
            },
            { showToast("Couldn't change the add-on") },
        )
    }

    fun uninstallExtension(item: ExtensionItem) {
        val extension = extensionObjects[item.id] ?: return
        runtime.webExtensionController.uninstall(extension).accept(
            {
                extensionObjects.remove(item.id)
                refreshExtensions()
                showToast("Add-on removed")
            },
            { showToast("Couldn't remove the add-on") },
        )
    }

    /** GV may report enabled=false before onReady; actions still make it clickable. */
    fun hasAction(extensionId: String): Boolean =
        defaultBrowserActions.containsKey(extensionId) || extensionActions.containsKey(extensionId)

    fun updateExtension(item: ExtensionItem) {
        if (extensionUpdateMode(item.id) == 2) {
            showToast("Automatic updates are off")
            return
        }
        val extension = extensionObjects[item.id] ?: return
        runtime.webExtensionController.update(extension).accept(
            { updated ->
                if (updated != null) extensionObjects[item.id] = updated
                refreshExtensions()
                showToast("Add-on updated")
            },
            { showToast("Couldn't update the add-on") },
        )
    }

    fun updateAllExtensions() {
        val items = extensions.toList()
        if (items.isEmpty()) return
        showToast("Checking for updates…")
        items.forEach { updateExtension(it) }
    }

    fun openAmoListing(item: ExtensionItem) {
        val url = item.amoListingUrl.ifBlank { item.homepageUrl }
        if (url.isBlank()) {
            showToast("No listing page available")
            return
        }
        submit(url)
    }

    /** Opens the mini menu of enabled extensions from the main menu. */
    fun openExtensionMenu() {
        extensionReturn = when (overlay) {
            Overlay.Menu, Overlay.Settings -> overlay
            else -> Overlay.Menu
        }
        clearActiveLoading()
        cancelDownloadPrompt()
        dismissContextMenu()
        overlay = Overlay.ExtensionMenu
        compactPill = false
        refreshExtensions()
    }

    fun closeExtensionMenu() {
        if (overlay != Overlay.ExtensionMenu) return
        overlay = extensionReturn
        extensionReturn = Overlay.Menu
        compactPill = false
    }

    /**
     * Same as Fenix: clicking the add-on's action is ALL we do. Gecko decides
     * whether to call onTogglePopup (popup) or fire onClicked (no popup). We
     * must not guess a popup URL or run a timer that opens options and tears
     * down the popup Gecko is creating.
     */
    fun clickExtension(item: ExtensionItem) {
        if (activeTabIsPrivate &&
            extensionObjects[item.id]?.metaData?.allowedInPrivateBrowsing != true
        ) {
            showToast("${item.name} is not allowed in private tabs")
            return
        }
        // Fenix clicks the global browser action. A per-tab page-action
        // override (often enabled=false) must not suppress the click.
        val action = defaultBrowserActions[item.id]
            ?: extensionActions[item.id]
            ?: defaultPageActions[item.id]
        if (action == null) {
            showToast("${item.name} isn't ready yet")
            refreshExtensions()
            return
        }
        runCatching { action.click() }
            .onFailure { showToast("Could not open ${item.name}") }
    }

    /**
     * Opens the add-on's own options page in a tab. moz-extension:// is an
     * internal scheme (see INTERNAL_SCHEMES), so Gecko actually loads the page
     * instead of treating it as an external link and leaving a blank tab.
     * Add-ons that only declare an AMO listing fall back to that URL.
     */
    fun openExtensionOptions(item: ExtensionItem) {
        val live = extensionObjects[item.id]
        val meta = runCatching { live?.metaData }.getOrNull()
        val raw = item.optionsPageUrl.ifBlank { meta?.optionsPageUrl.orEmpty() }
        val base = meta?.baseUrl.orEmpty().trimEnd('/')
        val candidates = listOf(
            raw,
            if (base.isNotBlank() && raw.isNotBlank() && !raw.startsWith("moz-extension")) "$base/$raw" else "",
            if (base.isNotBlank()) "$base/options.html" else "",
            if (base.isNotBlank()) "$base/options/options.html" else "",
        )
        val url = candidates.firstOrNull { it.isNotBlank() } ?: item.amoListingUrl
        if (url.isBlank()) {
            showToast("This add-on has no options page")
            return
        }
        // An options document belongs to the add-on, not to a private session;
        // extensions that opted out of private browsing cannot load there.
        addTab(url = url, title = item.name.ifBlank { hostOf(url) }, privateTab = false)
        closeOverlay()
        expandPill()
    }

    /** Opens the Mozilla add-ons store in a new tab. */
    fun visitExtensionStore() {
        val id = addTab(url = "https://addons.mozilla.org/firefox/extensions/", title = "Add-ons store")
        closeOverlay()
        expandPill()
    }

    fun openExtensions() {
        extensionsReturn = when (overlay) {
            Overlay.Menu, Overlay.Settings -> overlay
            else -> Overlay.Menu
        }
        clearActiveLoading()
        extensionBadge = false
        cancelDownloadPrompt()
        dismissContextMenu()
        overlay = Overlay.Extensions
        compactPill = false
        refreshExtensions()
    }

    fun openAddonPicker() {
        addonPickerRequest.value = true
    }

    val addonPickerRequest = mutableStateOf(false)

    fun consumeAddonPickerRequest() {
        addonPickerRequest.value = false
    }

    /* ---------------------------------------------------------------- downloads */

    private var lastTapX = -1f
    private var lastTapY = -1f
    private var lastTapAt = 0L

    fun recordPageTap(x: Float, y: Float) {
        if (x < 0f || y < 0f) return
        lastTapX = x
        lastTapY = y
        lastTapAt = SystemClock.uptimeMillis()
    }

    private fun recentTapOrigin(): Pair<Float, Float>? {
        if (lastTapX < 0f || lastTapY < 0f) return null
        if (SystemClock.uptimeMillis() - lastTapAt > 10_000L) return null
        return lastTapX to lastTapY
    }

    private fun showContextMenu(
        element: GeckoSession.ContentDelegate.ContextElement,
        x: Float,
        y: Float,
    ) {
        if (overlay != Overlay.None) return
        val link = element.linkUri?.takeIf { it.isNotBlank() }
        val src = element.srcUri?.takeIf { it.isNotBlank() }
        if (link == null && src == null) return
        val image = element.type == GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE ||
            (src != null && link == null)
        contextMenu = ContextMenuState(
            link = link,
            src = src,
            isImage = image,
            title = element.title?.takeIf { it.isNotBlank() },
            alt = element.altText?.takeIf { it.isNotBlank() },
            text = element.linkText?.trim()?.take(70)?.takeIf { it.isNotBlank() },
            x = x,
            y = y,
        )
        compactPill = false
    }

    fun dismissContextMenu() {
        contextMenu = null
    }

    fun offerDownload(pending: PendingDownload) {
        pendingDownload?.body?.closeQuietly()
        pendingDownload = pending
    }

    fun cancelDownloadPrompt() {
        val p = pendingDownload ?: return
        p.body?.closeQuietly()
        pendingDownload = null
    }

    fun confirmDownloadPrompt() {
        val p = pendingDownload ?: return
        pendingDownload = null
        val id = (DownloadCenter.current().maxOfOrNull { it.id } ?: 0L).coerceAtLeast(nextDownloadId - 1) + 1
        nextDownloadId = id + 1
        val mime = p.mime.ifBlank { mimeFor(emptyMap(), p.name) }
        val item = DownloadItem(
            id = id,
            name = p.name,
            size = p.size.coerceAtLeast(0L),
            status = DownloadStatus.Downloading,
            host = p.host,
            url = p.url,
            mime = mime,
            started = System.currentTimeMillis(),
        )
        if (p.originX != null && p.originY != null) {
            flight = DownloadFlight(id, item.name, p.originX, p.originY)
        } else {
            chipPulse++
        }
        // Ask for the notification permission once; the transfer starts either way.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ensureRuntimePermissions(listOf(Manifest.permission.POST_NOTIFICATIONS)) { }
        }
        DownloadService.start(application, item, p.body)
    }

    /** Fetches a link from the context menu, then shows the same confirm prompt. */
    fun downloadLink(url: String, suggestedName: String?, originX: Float?, originY: Float?) {
        dismissContextMenu()
        if (url.isBlank() || !(url.startsWith("http://") || url.startsWith("https://"))) {
            showToast("This link can't be downloaded")
            return
        }
        try {
            webExecutor.fetch(WebRequest.Builder(url).method("GET").build()).accept(
                { response ->
                    val body = response?.body
                    if (body == null) {
                        showToast("Couldn't download this file")
                        return@accept
                    }
                    val name = if (!suggestedName.isNullOrBlank()) sanitizeName(suggestedName)
                    else fileNameFor(response.headers, response.uri)
                    offerDownload(
                        PendingDownload(
                            name = name,
                            size = sizeFor(response.headers),
                            mime = mimeFor(response.headers, name),
                            host = hostOf(response.uri),
                            url = response.uri.ifBlank { url },
                            body = body,
                            originX = originX,
                            originY = originY,
                        )
                    )
                },
                { showToast("Couldn't download this file") },
            )
        } catch (_: Throwable) {
            showToast("Couldn't download this file")
        }
    }

    fun cancelDownload(id: Long) {
        DownloadService.cancel(application, id)
    }

    fun pauseDownload(id: Long) {
        DownloadService.pause(application, id)
    }

    fun resumeDownload(id: Long) {
        val item = downloads.firstOrNull { it.id == id } ?: return
        if (item.status != DownloadStatus.Paused && item.status != DownloadStatus.Failed) return
        if (item.url.isBlank()) {
            showToast("This download can't be resumed")
            return
        }
        DownloadCenter.update(id) {
            it.copy(status = DownloadStatus.Downloading, localUri = null, ended = 0L)
        }
        DownloadService.resume(application, item.copy(done = item.done))
    }

    /** Swipe-up on the chip: cancel the newest transfer and clear its row. */
    fun cancelNewestDownload(): DownloadItem? {
        val item = activeDownloads.firstOrNull()
            ?: downloads.firstOrNull { it.status == DownloadStatus.Paused }
            ?: return null
        removeDownload(item.id)
        showToast("Canceled ${item.name}")
        return item
    }

    fun retryDownload(id: Long) {
        val item = downloads.firstOrNull { it.id == id } ?: return
        if (item.status == DownloadStatus.Downloading || item.status == DownloadStatus.Done) return
        if (item.url.isBlank()) {
            showToast("This download can't be retried")
            return
        }
        DownloadCenter.update(id) {
            it.copy(
                status = DownloadStatus.Downloading,
                done = 0L,
                ended = 0L,
                localUri = null,
                started = System.currentTimeMillis(),
            )
        }
        DownloadCenter.partFile(application, id).delete()
        DownloadService.resume(
            application,
            item.copy(done = 0L, status = DownloadStatus.Downloading),
        )
    }

    fun removeDownload(id: Long, deleteFile: Boolean = true) {
        val item = downloads.firstOrNull { it.id == id }
        DownloadService.cancel(application, id)
        DownloadService.forget(id)
        DownloadCenter.remove(id)
        DownloadCenter.persistAsync(application)
        DownloadCenter.partFile(application, id).delete()
        if (deleteFile) deleteStoredDownload(application, item?.localUri)
    }

    fun removeDownloads(ids: Set<Long>, deleteFile: Boolean) {
        ids.forEach { removeDownload(it, deleteFile) }
    }

    fun clearDownloads() {
        val items = downloads
        items.forEach {
            if (it.status == DownloadStatus.Downloading || it.status == DownloadStatus.Paused) {
                DownloadService.cancel(application, it.id)
                DownloadService.forget(it.id)
            }
            DownloadCenter.partFile(application, it.id).delete()
            deleteStoredDownload(application, it.localUri)
        }
        DownloadCenter.replaceAll(emptyList())
        DownloadCenter.persistAsync(application)
    }

    fun openDownload(id: Long) {
        val item = downloads.firstOrNull { it.id == id } ?: return
        val uri = item.localUri
        if (item.status != DownloadStatus.Done || uri.isNullOrBlank()) {
            showToast("This file isn't ready yet")
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(uri), item.mime.ifBlank { "*/*" })
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            getApplication<Application>().startActivity(intent)
        } catch (_: Throwable) {
            showToast("No app can open this file")
        }
    }

    fun finishFlight(id: Long) {
        val f = flight ?: return
        if (f.id != id) return
        flight = null
        chipPulse++
    }

    /* -------------------------------------------------------------- session api */

    fun onGeckoViewReady(view: GeckoView) {
        geckoView = view
    }

    fun captureActiveThumbnail() {
        val view = geckoView ?: return
        val tab = activeTab ?: return
        if (tab.isHome) return
        val id = tab.id
        runCatching {
            view.capturePixels().accept(
                { bitmap ->
                    if (bitmap != null) updateTab(id) { it.copy(thumbnail = bitmap) }
                },
                { /* capture can fail while the page is changing */ },
            )
        }
    }

    private fun recoverSession(id: Long) {
        val tab = tabs.firstOrNull { it.id == id } ?: return
        val now = SystemClock.uptimeMillis()
        val previous = lastRecoverAt[id] ?: 0L
        if (now - previous < 1500L) return
        lastRecoverAt[id] = now
        val state = stateBlobs[id]?.let {
            runCatching { GeckoSession.SessionState.fromString(it) }.getOrNull()
        }
        tabsManager.reopen(
            id, state, privateMode = isPrivateTab(id), attach = ::attachDelegates,
        )
        if (tab.desktopMode) applyDesktop(id, true)
        if (state == null && tab.url.isNotBlank() && !tab.isHome) {
            tabsManager.load(id, tab.url)
        }
        if (id == activeId) {
            showToast("Tab recovered")
        }
    }

    /* ------------------------------------------------------------------- tabs */

    fun newTab() {
        // No home tab: creating a tab happens only when a search is submitted.
        openNewTabSearch()
    }

    val activeTabIsPrivate: Boolean get() = isPrivateTab(activeId)

    val privateTabCount: Int get() = tabs.count { isPrivateTab(it.id) }

    /** Last time the page scrolled or changed; gates the low-rate pill snapshot. */
    var pageActivityAt by mutableLongStateOf(0L)
        private set

    fun notePageActivity() {
        pageActivityAt = SystemClock.uptimeMillis()
    }

    /** Firefox-style private notice; swipe-to-dismiss also closes private tabs. */
    var privateNotice by mutableStateOf(true)
        private set

    fun showPrivateNotice() {
        privateNotice = true
    }

    fun dismissPrivateNotice() {
        privateNotice = false
        // Swiping the notification away only hides the notice; tabs stay open.
    }

    var closePrivateConfirm by mutableStateOf(false)
        private set

    fun requestClosePrivateTabs() {
        closePrivateConfirm = true
    }

    fun cancelClosePrivateTabs() {
        closePrivateConfirm = false
    }

    fun confirmClosePrivateTabs() {
        closePrivateConfirm = false
        privateNotice = false
        closePrivateTabs()
    }

    private fun closePrivateTabs() {
        val ids = tabs.filter { isPrivateTab(it.id) }.map { it.id }
        ids.forEach { closeTab(it) }
    }

    var exitConfirm by mutableStateOf(false)
        private set

    fun requestExitWithPrivateTabs() {
        if (privateTabCount > 0) exitConfirm = true
    }

    fun cancelExit() {
        exitConfirm = false
    }

    fun confirmExitClosePrivate() {
        exitConfirm = false
        closePrivateTabs()
    }

    /** Privacy choice made in the search sheet, applied to the next search tab. */
    var pendingPrivateSearch by mutableStateOf(false)
        private set

    fun updatePendingPrivateSearch(value: Boolean) {
        pendingPrivateSearch = value
    }

    /** Makes the current tab private (or normal again) from the search sheet. */
    fun setActiveTabPrivate(private: Boolean) {
        val id = activeId
        if (id == 0L) return
        setPrivateTab(id, private)
        tabs = tabs.map { if (it.id == id) it.copy(isPrivate = private) else it }
        persistTabs()
    }

    /** Creates a real new tab, optionally private, and selects it. */
    fun createTab(privateTab: Boolean) {
        val id = addTab(privateTab = privateTab)
        if (privateTab) privateNotice = true
        selectTab(id)
        closeOverlay()
        expandPill()
        syncZoomForActive()
    }

    /** Clear-all confirmation owned by the VM so it can float above the pill. */
    var clearAllPrompt by mutableStateOf(false)
        private set

    fun showClearAllPrompt() {
        if (tabs.size > 2) clearAllPrompt = true
    }

    fun dismissClearAllPrompt() {
        clearAllPrompt = false
    }

    /** Closes every open tab and returns to the empty page. */
    fun clearAllTabs() {
        clearAllPrompt = false
        val ids = tabs.map { it.id }
        if (ids.isEmpty()) return
        ids.forEach { id ->
            dismissPromptsForTab(id)
            tabsManager.close(id)
        }
        privateTabs.clear()
        histories.clear()
        stateBlobs.clear()
        tabs = emptyList()
        activeId = 0
        closeOverlay()
        expandPill()
        persistTabs()
    }

    fun openNewTabSearch() = openSearch()

    fun selectTab(id: Long) {
        selectTabPrepared(id)
        closeOverlay()
        expandPill()
        persistTabs()
    }

    /**
     * Selects [id] without closing the overlay. Used by the card pull morph so
     * the hero can grow to full screen before the switcher unmounts - otherwise
     * the tab appears to unload instead of morphing.
     */
    fun selectTabPrepared(id: Long) {
        if (!tabsManager.ids.contains(id)) return
        if (id == activeId) return
        captureActiveThumbnail()
        dismissPromptsForTab(activeId)
        dismissPopupNotice()
        if (findOpen) closeFind()
        selectionObject?.let { runCatching { it.hide() } }
        selectionObject = null
        selectionState = null
        cancelDownloadPrompt()
        dismissContextMenu()
        tabSwitch = null
        exitFullscreen()
        // A tab that was still loading when we left it shouldn't throw the
        // loading glow back on screen just because we returned to it.
        if (tabs.firstOrNull { it.id == id }?.isLoading == true) {
            noLoadUi.add(id)
            clearLoadingNow(id)
        }
        loadZoomEnd++
        activeId = id
        markActiveWebExtensionTab(id)
        blockedCount = blockedByTab[id] ?: 0
        syncZoomForActive()
    }

    fun closeTab(id: Long) {
        val idx = tabs.indexOfFirst { it.id == id }
        if (idx < 0) return
        dismissPromptsForTab(id)
        dismissPopupNotice()
        if (id == activeId) closeFind()
        cancelDownloadPrompt()
        dismissContextMenu()
        tabsManager.close(id)
        privateTabs.remove(id)
        histories.remove(id)
        stateBlobs.remove(id)
        loadingJobs.remove(id)?.cancel()
        noLoadUi.remove(id)
        scrollY.remove(id)
        scrollAcc.remove(id)
        blockedByTab.remove(id)
        translations.remove(id)
        offlineJobs.remove(id)?.cancel()
        offlineRetries.remove(id)
        offlineFailedUrl.remove(id)

        val remaining = tabs.filterNot { it.id == id }
        if (remaining.isEmpty()) {
            // No home tab: closing the last tab returns to the empty logo page.
            tabs = emptyList()
            activeId = 0
            closeOverlay()
        } else {
            tabs = remaining
            if (activeId == id) {
                activeId = remaining[getSafeIndex(idx, remaining.size)].id
                markActiveWebExtensionTab(activeId)
            }
        }
        blockedCount = blockedByTab[activeId] ?: 0
        persistTabs()
        compactPill = false
        loadZoomEnd++
        syncZoomForActive()
    }

    private fun getSafeIndex(index: Int, size: Int) =
        (index - 1).coerceAtLeast(0).coerceAtMost(size - 1)

    fun openInNewTab(url: String) {
        if (url.isBlank()) return
        dismissContextMenu()
        addTab(url = url, title = hostOf(url))
        overlay = Overlay.None
        expandPill()
        syncZoomForActive()
    }

    /* ---------------------------------------------------------------- history */

    /** True when the tab's visits are private; nothing marks a tab yet. */
    fun isPrivateTab(id: Long): Boolean = id in privateTabs

    /** Private-tab hook: the tab's visits then never reach local history. */
    fun setPrivateTab(id: Long, private: Boolean) {
        if (private) privateTabs.add(id) else privateTabs.remove(id)
    }

    /**
     * Records a top-level visit. Redirects, error pages and anything that isn't a
     * web page stay out, and private tabs are skipped entirely.
     */
    private fun recordVisit(tabId: Long, url: String, title: String?, visitType: Int): Boolean {
        if (tabId in privateTabs) return false
        if (visitType != GeckoSession.HistoryDelegate.VISIT_TOP_LEVEL) return false
        val scheme = runCatching { Uri.parse(url).scheme?.lowercase(Locale.US) }.getOrNull()
        if (scheme != "http" && scheme != "https") return false
        historyStore.record(url, title)
        historyVersionState++
        return true
    }

    /** Changes whenever history is written to, so the sheet re-reads it. */
    val historyVersion: Int get() = historyVersionState

    fun historyItems(query: String): List<Visit> = historyStore.search(query)

    val historyCount: Int get() = historyStore.count

    fun deleteVisit(id: Long) {
        historyStore.remove(id)
        historyVersionState++
    }

    fun deleteVisits(ids: Set<Long>) {
        if (ids.isEmpty()) return
        ids.forEach { historyStore.remove(it) }
        historyVersionState++
    }

    /** Clears visits newer than [since]; `0` wipes the table. */
    fun clearHistory(since: Long) {
        historyStore.clear(since)
        historyVersionState++
    }

    /** Opens a history row in the active tab (or a new one) and closes the sheet. */
    fun openHistoryUrl(url: String) {
        if (url.isBlank()) return
        submit(url)
    }

    /* ---------------------------------------------------------------- overlays */

    private fun clearLoadingNow(id: Long) {
        loadingJobs.remove(id)?.cancel()
        updateTab(id) { it.copy(isLoading = false) }
    }

    private fun clearActiveLoading() {
        val tab = activeTab ?: return
        clearLoadingNow(tab.id)
    }

    fun closeOverlay() {
        if (overlay == Overlay.ExtensionPopup) closeExtensionPopup(returnToPrevious = false)
        cancelDownloadPrompt()
        dismissContextMenu()
        dismissPopupNotice()
        hideSelection()
        overlay = Overlay.None
        compactPill = false
    }

    fun openSearch(prefill: String? = null) {
        clearActiveLoading()
        cancelDownloadPrompt()
        dismissContextMenu()
        clearNavNotice()
        searchText = prefill.orEmpty()
        suggestions = emptyList()
        historySuggestions = if (historySuggestionsEnabled && searchText.isNotBlank()) {
            historyStore.suggest(searchText, 4)
        } else emptyList()
        pendingPrivateSearch = activeTabIsPrivate
        overlay = Overlay.Search
        compactPill = false
        requestSuggestions(searchText)
    }

    fun openMenu() {
        clearActiveLoading()
        captureActiveThumbnail()
        cancelDownloadPrompt()
        dismissContextMenu()
        overlay = Overlay.Menu
        compactPill = false
    }

    fun toggleMenu() {
        if (overlay == Overlay.Menu || overlay == Overlay.Settings ||
            overlay == Overlay.SiteSettings || overlay == Overlay.Account ||
            overlay == Overlay.Extensions
        ) {
            closeOverlay()
        } else {
            openMenu()
        }
    }

    fun openTabs() {
        clearActiveLoading()
        captureActiveThumbnail()
        cancelDownloadPrompt()
        dismissContextMenu()
        overlay = Overlay.Tabs
        compactPill = false
    }

    /** Expands the compact pill back to the three-button bar. */
    fun expandPill() {
        compactPill = false
    }

    fun toggleTabs() {
        if (overlay == Overlay.Tabs) closeOverlay() else openTabs()
    }

    fun openContainers() {
        updateSettingsRoute("containers")
        openSettings()
    }

    fun openSettings() {
        clearActiveLoading()
        cancelDownloadPrompt()
        dismissContextMenu()
        overlay = Overlay.Settings
        compactPill = false
    }

    fun openSiteSettings() {
        clearActiveLoading()
        cancelDownloadPrompt()
        overlay = Overlay.SiteSettings
        compactPill = false
    }

    fun openDownloads() {
        val current = overlay
        if (current == Overlay.Downloads) return
        downloadsReturn = when (current) {
            Overlay.Menu, Overlay.Settings, Overlay.SiteSettings, Overlay.Account -> current
            else -> Overlay.None
        }
        clearActiveLoading()
        cancelDownloadPrompt()
        dismissContextMenu()
        overlay = Overlay.Downloads
        compactPill = false
    }

    fun closeDownloads() {
        if (overlay != Overlay.Downloads) return
        overlay = downloadsReturn
        downloadsReturn = Overlay.Menu
        compactPill = false
    }

    fun openHistory() {
        val current = overlay
        if (current == Overlay.History) return
        historyReturn = when (current) {
            Overlay.Menu, Overlay.Settings, Overlay.SiteSettings, Overlay.Account -> current
            else -> Overlay.None
        }
        clearActiveLoading()
        cancelDownloadPrompt()
        dismissContextMenu()
        overlay = Overlay.History
        compactPill = false
        historyVersionState++
    }

    fun closeHistory() {
        if (overlay != Overlay.History) return
        overlay = historyReturn
        historyReturn = Overlay.Menu
        compactPill = false
    }

    fun openAccount() {
        clearActiveLoading()
        cancelDownloadPrompt()
        dismissContextMenu()
        accountReturn = when (overlay) {
            Overlay.Settings -> Overlay.Settings
            Overlay.Menu -> Overlay.Menu
            else -> Overlay.Menu
        }
        overlay = Overlay.Account
        compactPill = false
    }

    /** The one source of truth for what system back will do. */
    fun backTarget(): BackTarget = resolveBackTarget(
        BackTargetState(
            overlay = overlay,
            settingsRoute = settingsRoute,
            canGoBack = activeTab?.canGoBack == true,
            browserPrompt = browserPrompt != null,
            permissionPrompt = permissionPrompt != null,
            androidPermissionRequest = androidPermissionRequest != null,
            filePickerRequest = filePickerRequest != null,
            pendingDownload = pendingDownload != null,
            popupBlocked = popupBlocked != null,
            selection = selectionState != null,
            clearAllPrompt = clearAllPrompt,
            contextMenu = contextMenu != null,
            findOpen = findOpen,
            fullscreen = fullscreen,
            exitConfirm = exitConfirm,
            translatePicker = translatePicker != null,
            accountReturn = accountReturn,
            downloadsReturn = downloadsReturn,
            extensionsReturn = extensionsReturn,
            extensionReturn = extensionReturn,
            extensionDetailsReturn = extensionDetailsReturn,
            historyReturn = historyReturn,
            translateReturn = translateReturn,
            passwordReturn = passwordReturn,
            aboutReturn = aboutReturn,
            releaseNotesReturn = releaseNotesReturn,
            popupReturn = popupReturn,
        )
    )

    /** Handles the system back button; returns true when it was consumed. */
    fun onBackPressed(): Boolean = executeBackTarget(backTarget())

    private fun executeBackTarget(target: BackTarget): Boolean = when (target) {
        BackTarget.None -> false
        is BackTarget.Prompt -> {
            when (target.kind) {
                PromptKind.Browser -> cancelPrompt()
                PromptKind.Permission -> cancelPermissionPrompt()
                PromptKind.AndroidPermission -> onAndroidPermissionsCanceled()
                PromptKind.FilePicker -> filePickerRequest?.let { cancelFilePick(it.id) }
                PromptKind.Download -> cancelDownloadPrompt()
                PromptKind.PopupBlocked -> dismissPopupNotice()
                PromptKind.Selection -> hideSelection()
                PromptKind.ClearAll -> Unit
            }
            true
        }
        BackTarget.ContextMenu -> {
            dismissContextMenu()
            true
        }
        BackTarget.Find -> {
            closeFind()
            true
        }
        BackTarget.Fullscreen -> {
            exitFullscreen()
            true
        }
        BackTarget.ExitConfirm -> {
            cancelExit()
            true
        }
        is BackTarget.SheetClose -> {
            when (target.overlay) {
                Overlay.ExtensionPopup -> closeExtensionPopup(returnToPrevious = false)
                Overlay.ExtensionMenu -> closeExtensionMenu()
                else -> closeOverlay()
            }
            true
        }
        is BackTarget.SheetBack -> {
            when (target.overlay) {
                Overlay.Account -> overlay = accountReturn
                Overlay.Settings, Overlay.SiteSettings -> overlay = Overlay.Menu
                Overlay.Extensions -> overlay = extensionsReturn
                Overlay.ExtensionDetails -> closeExtensionDetails()
                Overlay.ExtensionPopup -> closeExtensionPopup()
                Overlay.ExtensionMenu -> closeExtensionMenu()
                Overlay.Downloads -> closeDownloads()
                Overlay.History -> closeHistory()
                Overlay.Translate -> {
                    if (translatePicker != null) translatePicker = null else closeTranslate()
                }
                Overlay.Passwords -> closePasswords()
                Overlay.About -> closeAbout()
                Overlay.ReleaseNotes -> closeReleaseNotes()
                else -> overlay = target.to
            }
            true
        }
        BackTarget.SettingsRouteUp -> {
            updateSettingsRoute("hub")
            true
        }
        BackTarget.TabsClose -> {
            overlay = Overlay.None
            true
        }
        BackTarget.PageHistory -> {
            goBack()
            true
        }
        BackTarget.Exit -> {
            requestExitWithPrivateTabs()
            false
        }
    }

    /** Sets the Downloads subfolder; blank resets to the Download root. */
    fun updateDownloadSubfolder(value: String) {
        val clean = sanitizeDownloadSubfolder(value)
        downloadSubfolder = clean
        scope.launch { withContext(Dispatchers.IO) { settingsStore.setDownloadSubfolder(clean) } }
    }

    fun updateOpenLinksMode(mode: String) {
        openLinksMode = mode
        prefs.edit().putString("open_links_mode", mode).apply()
        scope.launch { withContext(Dispatchers.IO) { settingsStore.setOpenLinksMode(mode) } }
    }

    fun updateAppearanceMode(mode: String) {
        appearanceMode = mode
        prefs.edit().putString("appearance_mode", mode).apply()
        syncWebColorScheme()
        scope.launch { withContext(Dispatchers.IO) { settingsStore.setAppearance(mode) } }
    }

    fun setAccent(key: String) {
        accentKey = key
        scope.launch { withContext(Dispatchers.IO) { settingsStore.setAccent(key) } }
    }



    /** True while an update check is in flight; used to keep the UI honest. */
    var updateChecking by mutableStateOf(false)
        private set

    /**
     * Fires a one-off check against GitHub; no-op while a check is already running.
     * [manual] is true only for the explicit "Check for updates" button: result toasts
     * (up to date / update available) fire only then, never from the launch path.
     */
    fun checkForUpdates(manual: Boolean = false) {
        if (updateInfo != null || updateProgress in 0f..1f || updateChecking) return
        updateChecking = true
        scope.launch {
            val info = try { AppUpdater.check(application) } catch (_: Throwable) { null }
            updateChecking = false
            if (info == null) {
                if (manual) showToast("horiZen is up to date")
            } else if (updateIgnored) {
                if (manual) showToast("Update available")
            } else {
                updateInfo = info
                if (manual) showToast("Update available")
            }
        }
    }

    /** Toggle haptic acknowledgements for gestures and actions. */
    fun toggleHapticFeedback() {
        val value = !hapticFeedback
        hapticFeedback = value
        scope.launch { withContext(Dispatchers.IO) { settingsStore.setHaptics(value) } }
    }

    /** Set the channel for OTA updates: "beta" or "stable". */
    fun updateUpdateChannel(channel: String) {
        if (channel != "beta" && channel != "stable") return
        updateChannel = channel
        prefs.edit().putString("update_channel", channel).apply()
        updateInfo = null
        updateIgnored = false
        toastMessage = "Update channel: ${channel.replaceFirstChar { it.uppercase() }}"
    }

    fun updateCheckOnLaunch(enabled: Boolean) {
        checkOnLaunch = enabled
        prefs.edit().putBoolean("check_on_launch", enabled).apply()
        if (enabled) checkForUpdates()
    }

    fun ignoreUpdate() {
        updateIgnored = true
        updateInfo = null
    }

    /** Downloads the pending update in-app and launches the system installer. */
    fun downloadAndInstallUpdate() {
        val info = updateInfo ?: return
        scope.launch {
            updateProgress = 0f
            val file = AppUpdater.download(application, info) { fraction ->
                // State writes off the main thread; safe because Compose snapshot reads are thread-agnostic.
                updateProgress = fraction
            }
            if (file != null) {
                val intent = AppUpdater.installIntent(application, file)
                runCatching { application.startActivity(intent) }
                updateInfo = null
            } else {
                showToast("Update download failed")
            }
            updateProgress = -1f
        }
    }

    fun toggleSearchSuggestions() {
        suggestionsEnabled = !suggestionsEnabled
        if (!suggestionsEnabled) suggestions = emptyList()
        val value = suggestionsEnabled
        scope.launch { withContext(Dispatchers.IO) { settingsStore.setSuggestions(value) } }
        requestSuggestions(searchText)
    }

    fun onSearchTextChange(value: String) {
        searchText = value
        // History is in memory, so this never waits on the network.
        historySuggestions = if (!historySuggestionsEnabled || value.isBlank()) {
            emptyList()
        } else historyStore.suggest(value, 4)
        requestSuggestions(value)
    }

    /** The inline completion for what has been typed, or null when nothing fits. */
    fun inlineCompletion(query: String): String? = historyStore.complete(query)

    fun onSettingsSearchChange(value: String) {
        settingsSearch = value
    }

    /* -------------------------------------------------------- search suggestions */

    private var suggestJob: Job? = null

    private fun requestSuggestions(query: String) {
        suggestJob?.cancel()
        if (!suggestionsEnabled || query.isBlank() || looksLikeUrl(query) ||
            currentEngine.suggestTemplate == null
        ) {
            suggestions = emptyList()
            return
        }
        val engineId = currentEngine.id
        suggestJob = scope.launch {
            delay(150)
            val found = withContext(Dispatchers.IO) {
                runCatching { fetchSuggestions(query) }.getOrDefault(emptyList())
            }
            // Drop a reply for an engine or a query the user has moved on from.
            if (searchText == query && searchEngineId == engineId) suggestions = found.take(6)
        }
    }

    private fun fetchSuggestions(query: String): List<String> {
        val template = currentEngine.suggestTemplate ?: return emptyList()
        val conn = URL(template.replace("%s", Uri.encode(query))).openConnection() as HttpURLConnection
        conn.connectTimeout = 4000
        conn.readTimeout = 4000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) horiZen")
        return try {
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            parseSuggestions(body, query)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Reads the suggestion payloads the built-in engines actually return:
     * OpenSearch (`["query", ["a", "b"], …]`, Google/Bing), DuckDuckGo's
     * `[{"phrase": "a"}, …]`, and a plain or wrapped string array. Anything
     * unexpected yields no suggestions rather than an error.
     */
    private fun parseSuggestions(body: String, query: String): List<String> {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return emptyList()
        val found = LinkedHashSet<String>()
        fun add(value: String?) {
            val phrase = value?.trim().orEmpty()
            if (phrase.isEmpty() || phrase.equals(query, ignoreCase = true)) return
            if (found.none { it.equals(phrase, ignoreCase = true) }) found.add(phrase)
        }
        fun collect(node: Any?) {
            when (node) {
                is JSONArray -> for (i in 0 until node.length()) collect(node.opt(i))
                is JSONObject -> {
                    add(node.optString("phrase"))
                    add(node.optString("text"))
                    add(node.optString("name"))
                    for (key in WRAPPED_SUGGESTION_KEYS) {
                        val nested = node.optJSONArray(key) ?: continue
                        for (i in 0 until nested.length()) collect(nested.opt(i))
                    }
                }
                is String -> add(node)
            }
        }
        runCatching { collect(JSONTokener(trimmed).nextValue()) }
        return found.take(6)
    }

    fun looksLikeUrl(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || t.any { it.isWhitespace() }) return false
        val lower = t.lowercase(Locale.US)
        if (lower.startsWith("http://") || lower.startsWith("https://") ||
            lower.startsWith("about:") || lower.startsWith("file:") ||
            lower.startsWith("data:") || lower.startsWith("javascript:") ||
            lower.startsWith("view-source:") || lower.startsWith("resource:")
        ) return true
        if (lower.contains("://")) return true

        // Judge only the authority: drop a path, query and any userinfo.
        val authority = t.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPart = authority.substringAfterLast('@')
        val bracketed = hostPart.startsWith("[")
        val host = if (bracketed) {
            hostPart.substringBefore(']').removePrefix("[").lowercase(Locale.US)
        } else {
            hostPart.substringBefore(':').lowercase(Locale.US)
        }
        if (host.isEmpty()) return false
        // A bracketed IPv6 literal, e.g. [::1].
        if (bracketed) return hostPart.contains(']') && host.contains(':')
        if (host == "localhost" || isIpv4(host)) return true

        // host.tld: at least two labels, a final label of letters, no empty labels.
        val labels = host.split('.')
        if (labels.size < 2 || labels.any { it.isEmpty() }) return false
        val tld = labels.last()
        return tld.length in 2..63 && tld.all { it.isLetter() }
    }

    private fun isIpv4(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            if (part.isEmpty() || part.length > 3 || !part.all { it.isDigit() }) return@all false
            val value = part.toIntOrNull() ?: return@all false
            value in 0..255
        }
    }

    /* ------------------------------------------------------------ search engines */

    fun selectEngine(id: String) {
        if (id == searchEngineId || computeOrderedEngines().none { it.id == id }) return
        searchEngineId = id
        prefs.edit().putString("search_engine", id).apply()
        scope.launch { withContext(Dispatchers.IO) { settingsStore.setEngine(id) } }
        // Drop the old engine's suggestions and ask the new one.
        suggestions = emptyList()
        requestSuggestions(searchText)
    }

    /** Adds and selects a custom engine. Returns false when the input is invalid. */
    fun addCustomEngine(name: String, template: String): Boolean {
        val label = name.trim()
        var url = template.trim()
        if (label.isEmpty() || !url.contains("%s")) return false
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
        val host = hostOfTemplate(url)
        if (host.isEmpty() || !host.contains(".")) return false
        val engine = SearchEngine(
            id = "custom-${System.currentTimeMillis()}",
            name = label,
            urlTemplate = url,
            host = host,
            color = 0xFF2F5C69,
            custom = true,
        )
        customEngines = customEngines + engine
        persistCustomEngines()
        selectEngine(engine.id)
        return true
    }

    private fun readCustomEngines(): List<SearchEngine> {
        val raw = prefs.getString("custom_engines", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    val name = o.optString("name")
                    val url = o.optString("url")
                    if (id.isBlank() || name.isBlank() || !url.contains("%s")) continue
                    add(
                        SearchEngine(
                            id = id,
                            name = name,
                            urlTemplate = url,
                            host = o.optString("host").ifBlank { hostOfTemplate(url) },
                            color = o.optLong("color", 0xFF2F5C69),
                            custom = true,
                        )
                    )
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun persistCustomEngines() {
        val arr = JSONArray()
        customEngines.forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("name", e.name)
                    put("url", e.urlTemplate)
                    put("host", e.host)
                    put("color", e.color)
                }
            )
        }
        prefs.edit().putString("custom_engines", arr.toString()).apply()
    }

    fun toUrl(input: String): String {
        val t = input.trim()
        val lower = t.lowercase(Locale.US)
        if (lower.startsWith("http://") || lower.startsWith("https://") ||
            lower.startsWith("about:") || lower.startsWith("file:") ||
            lower.startsWith("data:") || lower.startsWith("javascript:") ||
            lower.startsWith("view-source:")
        ) return t
        return if (looksLikeUrl(t)) "https://$t"
        else {
            // A blank/custom template used to produce an empty URL and hence a
            // blank tab. Always fall back to a real search endpoint.
            val template = currentEngine.urlTemplate
                .takeIf { it.startsWith("http") && it.contains("%s") }
                ?: "https://duckduckgo.com/?q=%s"
            template.replace("%s", Uri.encode(t))
        }
    }

    fun showToast(message: String) {
        // The manager shows live state; a floating toast on top of it only competes.
        if (overlay == Overlay.Downloads || overlay == Overlay.History) return
        toastMessage = message
    }

    fun copyText(value: String, message: String) {
        if (value.isBlank()) return
        val cm = getApplication<Application>()
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("link", value))
        showToast(message)
    }

    fun shareText(value: String) {
        if (value.isBlank()) return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, value)
        }
        val chooser = Intent.createChooser(send, "Share").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            getApplication<Application>().startActivity(chooser)
        } catch (_: Throwable) {
            showToast("No app can share this")
        }
    }

    fun clearToast() {
        toastMessage = null
    }

    /* ------------------------------------------------------------------ cleanup */

    override fun onCleared() {
        browserPrompt?.let { cancelPromptById(it.id) }
        browserPrompt = null
        // clearShownPrompt() deliberately leaves install results alone, so
        // deny them explicitly here to avoid stranding Gecko results.
        extensionInstallResults.values.forEach { result ->
            runCatching {
                result.complete(WebExtension.PermissionPromptResponse(false, false, false))
            }
        }
        extensionInstallResults.clear()
        popupBlocked?.let { answerPopup(it.id, allow = false) }
        popupBlocked = null
        popupDismissJobs.values.forEach { it.cancel() }
        popupDismissJobs.clear()
        offlineJobs.values.forEach { it.cancel() }
        offlineJobs.clear()
        permissionPrompt?.let {
            permissionTargets.remove(it.id)
        }
        permissionPrompt = null
        // Release anything still pending so a teardown can't leak GeckoResults.
        clearShownPrompt()
        answeringPromptIds.clear()
        pendingPermissionRequests.clear()
        runtimePermissionCallbacks.clear()
        pendingDownload?.body?.closeQuietly()
        pendingDownload = null
        filePickerRequest = null
        if (tabs.isNotEmpty()) {
            // Best-effort synchronous save on the way out; normal saves are async.
            runCatching {
                BrowserFiles.saveTabList(
                    application,
                    tabs.map { TabRecord(it.id, it.url, it.title, it.desktopMode, it.secure) },
                    activeId,
                )
            }
        }
        downloadFlightCleanup()
        closeExtensionPopup(returnToPrevious = false)
        stateBlobs.forEach { (id, blob) ->
            runCatching { BrowserFiles.saveSession(application, id, blob) }
        }
        scope.cancel()
        tabsManager.closeAll()
        super.onCleared()
    }

    private fun downloadFlightCleanup() {
        flight = null
    }

    companion object {
        const val EXTRA_OPEN_DOWNLOADS = "com.example.geckobrowser.OPEN_DOWNLOADS"
        private const val SETTINGS_SCHEMA = 1
        private const val LOADING_HOLD_MS = 1700L
        /** How long a blocked popup waits for an Allow before it is denied. */
        private const val POPUP_DWELL_MS = 6000L
        private const val OFFLINE_RETRY_MS = 5000L
        private const val MAX_OFFLINE_RETRIES = 4

        /* ---------------------- spaces / essentials / pins (unit-testable) */

        /** Folder-ancestor depth of [id] within [nodes] (top level = 0). */
        fun pinDepth(nodes: List<PinNode>, id: UUID?): Int {
            var depth = 0
            var parent = id
            while (parent != null) {
                depth++
                parent = nodes.firstOrNull { it.id == parent }?.parentId
            }
            return depth
        }

        /**
         * Phase 1 migration of legacy [PinRecord]s (pins.json) into the new model:
         * up to [Essential.MAX] become Essentials; the rest stay as PINs in the
         * default space. Pure and JVM-safe so it can be unit tested.
         */
        fun migrateLegacyPins(pins: List<PinRecord>): Pair<List<Essential>, List<PinNode>> {
            val seen = HashSet<String>()
            val promoted = mutableListOf<Essential>()
            val extras = mutableListOf<PinNode>()
            pins.forEach { p ->
                val key = p.key.ifBlank { p.url }.trim()
                if (key.isEmpty() || !seen.add(key)) return@forEach
                val url = p.url.trim()
                if (url.isEmpty()) return@forEach
                val title = p.title.ifBlank { url }
                if (promoted.size < Essential.MAX) {
                    promoted += Essential(UUID.randomUUID(), url, title)
                } else {
                    extras += PinNode(
                        id = UUID.randomUUID(),
                        spaceId = Space.PERSONAL_ID,
                        type = PinType.PIN,
                        url = url,
                        title = title,
                        sortIndex = extras.size,
                    )
                }
            }
            return promoted to extras
        }

        /** Tabs of a space (the tab switcher / search sheet use this). */
        fun tabsOfSpace(tabs: List<TabInfo>, spaceId: UUID): List<TabInfo> =
            tabs.filter { it.spaceId == spaceId }

        private val INTERNAL_SCHEMES = setOf(
            "http", "https", "about", "file", "data", "blob", "javascript",
            // Add-on options/config pages are moz-extension:// documents. Without
            // this they fall through to askExternalLink() and onLoadRequest denies
            // the navigation, leaving a blank tab.
            "moz-extension", "resource", "wyciwyg", "view-source",
        )

        /** Packages that are browsers; those never count as "the app for this link". */
        private val BROWSER_PACKAGES = setOf(
            "com.android.chrome",
            "com.sec.android.app.sbrowser",
            "org.mozilla.firefox",
            "org.mozilla.fenix",
            "com.example.geckobrowser",
            "com.google.android.apps.nbu.paisa",
            "com.brave.browser",
            "com.microsoft.emmx",
            "com.duckduckgo.mobile.android",
            "com.opera.browser",
        )

        /** Object keys some suggestion endpoints wrap the phrase array in. */
        private val WRAPPED_SUGGESTION_KEYS = listOf("suggestions", "phrases", "results")

        fun isBlankUrl(url: String): Boolean =
            url.isEmpty() || url == "about:blank" || url.startsWith("about:blank#")

        val BUILTIN_ENGINES = listOf(
            SearchEngine(
                "duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q=%s", "duckduckgo.com", 0xFFDE5833,
                suggestTemplate = "https://duckduckgo.com/ac/?q=%s&type=list",
            ),
            SearchEngine(
                "google", "Google", "https://www.google.com/search?q=%s", "google.com", 0xFF4285F4,
                suggestTemplate = "https://www.google.com/complete/search?client=firefox&q=%s",
            ),
            // Reddit's public search page accepts the query under ?q=%s.
            SearchEngine("reddit", "Reddit", "https://www.reddit.com/search/?q=%s", "reddit.com", 0xFFFF4500),
            SearchEngine(
                "brave", "Brave", "https://search.brave.com/search?q=%s", "search.brave.com", 0xFFFB542B,
                suggestTemplate = "https://search.brave.com/api/suggest?q=%s",
            ),
            // Startpage publishes no autocomplete API we can rely on.
            SearchEngine("startpage", "Startpage", "https://www.startpage.com/sp/search?query=%s", "startpage.com", 0xFF6573FF),
        )

        fun fileNameFor(headers: Map<String, String>, url: String): String {
            val disposition = headerOf(headers, "content-disposition")
            if (disposition != null) {
                val star = Regex("filename\\*\\s*=\\s*(?:UTF-8'')?([^;]+)", RegexOption.IGNORE_CASE)
                    .find(disposition)?.groupValues?.getOrNull(1)
                val plain = Regex("filename\\s*=\\s*\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)
                    .find(disposition)?.groupValues?.getOrNull(1)
                val raw = (star ?: plain)?.trim()
                if (!raw.isNullOrBlank()) {
                    val decoded = try {
                        java.net.URLDecoder.decode(raw.trim('"'), "UTF-8")
                    } catch (_: Throwable) {
                        raw
                    }
                    return sanitizeName(decoded)
                }
            }
            val last = Uri.parse(url).lastPathSegment
            return sanitizeName(last ?: "download.bin")
        }

        fun sanitizeName(value: String): String {
            val base = value.substringAfterLast('/').substringAfterLast('\\').trim().trim('"')
            val cleaned = base
                .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
                .trim()
                .trimEnd('.')
            return cleaned.ifBlank { "download.bin" }.take(120)
        }

        fun sizeFor(headers: Map<String, String>): Long {
            val length = headerOf(headers, "content-length")?.toLongOrNull()
            if (length != null && length > 0) return length
            val range = headerOf(headers, "content-range")
            val total = range?.substringAfterLast('/')?.toLongOrNull()
            return if (total != null && total > 0) total else 0L
        }

        fun mimeFor(headers: Map<String, String>, name: String): String {
            val type = headerOf(headers, "content-type")?.substringBefore(';')?.trim()
            if (!type.isNullOrBlank() && type.contains('/')) return type
            return when (downExt(name)) {
                "xpi" -> "application/x-xpinstall"
                "apk" -> "application/vnd.android.package-archive"
                "zip" -> "application/zip"
                "pdf" -> "application/pdf"
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                "svg" -> "image/svg+xml"
                "mp4" -> "video/mp4"
                "txt" -> "text/plain"
                "json" -> "application/json"
                else -> android.webkit.MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(downExt(name)) ?: "application/octet-stream"
            }
        }

        fun headerOf(headers: Map<String, String>, name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

        fun hostOfTemplate(template: String): String = try {
            Uri.parse(template.replace("%s", "")).host.orEmpty().removePrefix("www.")
        } catch (_: Throwable) {
            ""
        }

        fun hostOf(url: String): String {
            val cleaned = url.removePrefix("https://").removePrefix("http://")
            val host = cleaned.substringBefore('/').substringBefore('?').substringBefore('#')
            return host.ifBlank { "new tab" }
        }
    }
}

private fun InputStream.closeQuietly() {
    try {
        close()
    } catch (_: Throwable) {
        // Nothing left to close.
    }
}

private val DOWNLOAD_KINDS = mapOf(
    "zip" to "ZIP", "pdf" to "PDF", "png" to "PNG", "jpg" to "JPG", "jpeg" to "JPG",
    "gif" to "GIF", "webp" to "WEBP", "svg" to "SVG", "xpi" to "XPI", "apk" to "APK",
    "mp4" to "MP4", "txt" to "TXT", "json" to "JSON",
)

fun downExt(name: String): String {
    val m = Regex("\\.([a-zA-Z0-9]+)(?:[?#].*)?$").find(name) ?: return "bin"
    return m.groupValues[1].lowercase(Locale.US)
}

fun downKindLabel(name: String): String {
    val ext = downExt(name)
    return DOWNLOAD_KINDS[ext] ?: ext.take(3).uppercase(Locale.US)
}

fun formatBytes(bytes: Long): String {
    val value = bytes.coerceAtLeast(0L)
    return when {
        value >= 1_073_741_824L -> String.format(Locale.US, "%.1f GB", value / 1_073_741_824.0)
        value >= 1_048_576L -> String.format(Locale.US, "%.1f MB", value / 1_048_576.0)
        value >= 1024L -> "${(value + 512L) / 1024L} KB"
        else -> "$value B"
    }
}

fun formatWhen(timestamp: Long): String {
    if (timestamp <= 0L) return "just now"
    val seconds = ((System.currentTimeMillis() - timestamp) / 1000L).coerceAtLeast(0L)
    if (seconds < 20L) return "just now"
    if (seconds < 90L) return "$seconds sec ago"
    val minutes = Math.round(seconds / 60.0)
    if (minutes < 60L) return "$minutes min ago"
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))
}
