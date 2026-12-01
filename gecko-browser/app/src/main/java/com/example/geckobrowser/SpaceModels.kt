package com.example.geckobrowser

import androidx.compose.ui.graphics.Color
import java.util.UUID

/* ---------------------------------------------------------- spaces (phase 1) */

/**
 * User-created space. Open tabs carry a spaceId; spaces appear as avatars on
 * the nav pill. [updatedAt] drives the "sorted by recently used" default; the
 * user may override ordering via [sortIndex].
 */
data class Space(
    val id: UUID,
    val name: String,
    /** Avatar initial, shown when there is no favicon/letter to load. */
    val letter: String,
    /** Avatar gradient start (ARGB). */
    val colorA: Long,
    /** Avatar gradient end (ARGB). */
    val colorB: Long,
    val sortIndex: Int = 0,
    /**
     * Icon key: a bundled Zen MPL-2.0 SVG name, a Unicode emoji, or
     * [SpaceIconNone] ("") for no icon (name then occupies the space).
     * Old Lucide keys are still read for backward compatibility but no longer
     * offered in the picker.
     */
    val icon: String = SpaceIconNone,
    /** Firefox container association (metadata only under GeckoView). */
    val container: String = "none",
    /** Pins start collapsed (v5 mockup), expanded by tapping the header. */
    val collapsed: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis(),
    /** Soft-delete timestamp; non-null = tombstoned. */
    val deletedAt: Long? = null,
    // Zen parity (defaults keep old spaces valid; no schema break)
    /** Unicode emoji override; when set it wins over [icon]. Zen `workspace.icon`. */
    val emoji: String? = null,
    /** Third gradient stop (ARGB); null = 2-way gradient. Zen allows up to 3. */
    val colorC: Long? = null,
    /** Gradient angle in degrees (Zen `zen-gradient-generator`). */
    val gradientAngle: Float = 0f,
    /** Background blur amount 0..1 (Zen space theme `blur`). */
    val blur: Float = 0f,
    /** Film-grain intensity 0..1 (Zen space theme `texture`/grain). */
    val grain: Float = 0f,
    /** Named theme preset id, when picked from presets. */
    val themePreset: String? = null,
) {
    companion object {
        /**
         * Fixed id of the default "Personal" space. Chosen as a constant so the
         * backfill in `BrowserViewModel` can recreate it and so any pre-spaces
         * tab can be stamped onto it without needing the spaces list loaded.
         */
        val PERSONAL_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000001")
    }
}

/**
 * Space icons. Zen uses one picker: Unicode emoji OR a bundled MPL-2.0 SVG
 * (`SVG_ICONS`, files `zen-icons/selectable/<name>`), `allowNone` → letter/dot.
 */
val SpaceIcons = listOf(
    "airplane.svg", "american-football.svg", "baseball.svg", "basket.svg",
    "bed.svg", "bell.svg", "bookmark.svg", "book.svg", "briefcase.svg", "brush.svg",
    "bug.svg", "build.svg", "cafe.svg", "call.svg", "card.svg", "chat.svg",
    "checkbox.svg", "circle.svg", "cloud.svg", "code.svg", "coins.svg", "construct.svg",
    "cutlery.svg", "egg.svg", "extension-puzzle.svg", "eye.svg", "fast-food.svg", "fish.svg",
    "flag.svg", "flame.svg", "flask.svg", "folder.svg", "game-controller.svg", "globe-1.svg",
    "globe.svg", "grid-2x2.svg", "grid-3x3.svg", "heart.svg", "ice-cream.svg", "image.svg",
    "inbox.svg", "key.svg", "layers.svg", "leaf.svg", "lightning.svg", "location.svg",
    "lock-closed.svg", "logo-rss.svg", "logo-usd.svg", "mail.svg", "map.svg", "megaphone.svg",
    "moon.svg", "music.svg", "navigate.svg", "nuclear.svg", "page.svg", "palette.svg",
    "paw.svg", "people.svg", "pizza.svg", "planet.svg", "present.svg", "rocket.svg",
    "school.svg", "shapes.svg", "shirt.svg", "skull.svg", "squares.svg", "square.svg",
    "star-1.svg", "star.svg", "stats-chart.svg", "sun.svg", "tada.svg", "terminal.svg",
    "ticket.svg", "time.svg", "trash.svg", "triangle.svg", "video.svg", "volume-high.svg",
    "wallet.svg", "warning.svg", "water.svg", "weight.svg",
)

/** Sentinel for "no icon"; name then occupies where the icon would be. */
const val SpaceIconNone: String = ""

/** @deprecated old Lucide keys; still read, never offered. */
val DeprecatedSpaceIcons = listOf(
    "plus", "globe", "tabs", "folder", "sparkles", "lightbulb", "palette", "shield", "mask", "gear",
)

/** Firefox contextual-identity presets (association only — GeckoView has no cookie jars). */
data class ContainerPreset(val key: String, val label: String, val color: Long, val icon: String)

val ContainerPresets = listOf(
    ContainerPreset("none", "No container", 0xFF9AA0A6, "plus"),
    ContainerPreset("personal", "Personal", 0xFF4F93A8, "person"),
    ContainerPreset("work", "Work", 0xFF2E6B4F, "briefcase"),
    ContainerPreset("banking", "Banking", 0xFFB3672D, "shield"),
    ContainerPreset("shopping", "Shopping", 0xFFB34D6B, "palette"),
)

/** A user-managed container; GeckoView treats it as metadata only. */
data class BrowserContainer(
    val key: String,
    val name: String,
    val color: Long,
    val icon: String = "person",
)

val DefaultContainers: List<BrowserContainer> = ContainerPresets.map {
    BrowserContainer(it.key, it.label, it.color, it.icon)
}

/**
 * Page pinned globally by URL (the hardened shape of the existing `PinRecord`).
 * Hard cap [MAX] per the spec.
 */
data class Essential(
    val id: UUID,
    /** Canonical URL (`pinKeyOf`), unique among active essentials in the space. */
    val url: String,
    val title: String,
    /** Space this shortcut belongs to (per-space Essentials). */
    val spaceId: UUID = Space.PERSONAL_ID,
    val faviconUrl: String? = null,
    val sortIndex: Int = 0,
    val updatedAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
) {
    companion object {
        /** Maximum number of active essentials at once. */
        const val MAX = 12
    }
}

enum class PinType { PIN, FOLDER }

/**
 * A node in a space's pinned tree. A `PIN` is a page; a `FOLDER` nests other
 * nodes. Folders nest to at most [MAX_DEPTH] below the space's top level
 * (depth 0).
 */
data class PinNode(
    val id: UUID,
    val spaceId: UUID,
    /** Null = top level of the space. */
    val parentId: UUID? = null,
    val type: PinType,
    /** PIN only: the canonical URL being pinned. Folders leave it empty. */
    val url: String = "",
    val title: String = "",
    val faviconUrl: String? = null,
    val sortIndex: Int = 0,
    /** FOLDER only: collapsed state. */
    val collapsed: Boolean = false,
    /** 0 = top level; enforced <= MAX_DEPTH. */
    val depth: Int = 0,
    val updatedAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
    /** Folder/pin icon override (Zen pinned-folder icon; emoji or SVG key). */
    val icon: String? = null,
) {
    companion object {
        const val MAX_DEPTH = 3
    }
}

/* -------------------------------------------------- default space palette */

/** The mockup's named palettes, used when creating a space ("+" long-press). */
data class SpacePalette(val name: String, val letter: String, val c1: Long, val c2: Long)

val SpacePalettes = listOf(
    SpacePalette("Dusk", "D", 0xFF2F4C6A, 0xFF5B3D7A),
    SpacePalette("Moss", "M", 0xFF2E6B4F, 0xFF8C7A3A),
    SpacePalette("Rose", "R", 0xFFB34D6B, 0xFF7A2D4F),
    SpacePalette("Amber", "A", 0xFFB3672D, 0xFF8C4D0A),
    SpacePalette("Slate", "S", 0xFF4A5568, 0xFF2D3748),
    SpacePalette("Cyan", "C", 0xFF0F9C9E, 0xFF1F6F73),
    SpacePalette("Violet", "V", 0xFF7F3FB5, 0xFF41247B),
)

/**
 * Sheet-glass tokens used when no space is selected yet; spaces override
 * them via [BrowserViewModel.spaceC1]/[spaceC2] and they animate on switch.
 */
val DEFAULT_SPACE_C1: Long = 0xFF2F4C6A
val DEFAULT_SPACE_C2: Long = 0xFF5B3D7A

/* -------------------------------------------- persistence (BrowserFiles v2) */

// Room is NOT available (app/build.gradle has no room deps), so the app's
// JSON-file style is the migration path:
//
// New files under filesDir/browser/, written with BrowserFiles.writeText's
// atomic tmp+rename pattern:
//   spaces.json     -> JSONArray of Space (id, name, letter, colorA, colorB,
//                      sortIndex, updatedAt, deletedAt)
//   pin-nodes.json  -> JSONArray of PinNode (id, spaceId, parentId, type, url,
//                      title, faviconUrl, sortIndex, collapsed, depth, updatedAt,
//                      deletedAt) — supersedes pins.json
//   essentials.json -> JSONArray of Essential (id, url, title, faviconUrl,
//                      sortIndex, updatedAt, deletedAt)
//   tabs.json       -> version bumped 1 -> 2; each tab gains "spaceId".
//
// Backfill on VM init (before restoreTabs):
//   1. spaces = loadSpaces(app); if empty -> create Personal.
//   2. loadTabList: TabRecord.spaceId defaults to Space.PERSONAL_ID, so every
//      pre-spaces tab lands in the default space.
//
// New-space creation: Space(id = UUID.randomUUID(), ...) persisted via
// saveSpaces(spaces + it); new essential: Essential(id = UUID.randomUUID(), ...)
// capped by checking `essentials.count { it.deletedAt == null } < Essential.MAX`.
//
// Depth rule: a FOLDER's parent depth + 1 must be <= PinNode.MAX_DEPTH (3);
// enforced in the VM when adding a node.
