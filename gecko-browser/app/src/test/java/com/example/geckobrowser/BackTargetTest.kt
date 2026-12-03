package com.example.geckobrowser

import org.junit.Assert.assertEquals
import org.junit.Test

class BackTargetTest {
    private fun target(
        overlay: Overlay,
        route: String = "hub",
        canGoBack: Boolean = false,
        translatePicker: Boolean = false,
        popupReturn: Overlay = Overlay.None,
        extensionReturn: Overlay = Overlay.Menu,
    ) = resolveBackTarget(
        BackTargetState(
            overlay = overlay,
            settingsRoute = route,
            canGoBack = canGoBack,
            translatePicker = translatePicker,
            popupReturn = popupReturn,
            extensionReturn = extensionReturn,
        )
    )

    @Test fun everyOverlayResolves() {
        assertEquals(BackTarget.Exit, target(Overlay.None))
        assertEquals(BackTarget.PageHistory, target(Overlay.None, canGoBack = true))
        assertEquals(BackTarget.SheetClose(Overlay.Search), target(Overlay.Search))
        assertEquals(BackTarget.SheetClose(Overlay.Menu), target(Overlay.Menu))
        assertEquals(BackTarget.TabsClose, target(Overlay.Tabs))
        assertEquals(BackTarget.SheetBack(Overlay.Settings, Overlay.Menu), target(Overlay.Settings))
        assertEquals(BackTarget.SettingsRouteUp, target(Overlay.Settings, route = "look"))
        assertEquals(BackTarget.SheetBack(Overlay.SiteSettings, Overlay.Menu), target(Overlay.SiteSettings))
        assertEquals(BackTarget.SheetBack(Overlay.Account, Overlay.Menu), target(Overlay.Account))
        assertEquals(BackTarget.SheetBack(Overlay.Downloads, Overlay.Menu), target(Overlay.Downloads))
        assertEquals(BackTarget.SheetBack(Overlay.Extensions, Overlay.Menu), target(Overlay.Extensions))
        assertEquals(
            BackTarget.SheetBack(Overlay.ExtensionDetails, Overlay.Extensions),
            target(Overlay.ExtensionDetails),
        )
        assertEquals(
            BackTarget.SheetBack(Overlay.ExtensionPopup, Overlay.Menu),
            target(Overlay.ExtensionPopup, popupReturn = Overlay.Menu),
        )
        assertEquals(
            BackTarget.SheetClose(Overlay.ExtensionPopup),
            target(Overlay.ExtensionPopup, popupReturn = Overlay.None),
        )
        assertEquals(BackTarget.SheetBack(Overlay.History, Overlay.Menu), target(Overlay.History))
        assertEquals(BackTarget.SheetBack(Overlay.Translate, Overlay.Menu), target(Overlay.Translate))
        assertEquals(
            BackTarget.SheetBack(Overlay.Translate, Overlay.Translate),
            target(Overlay.Translate, translatePicker = true),
        )
        assertEquals(BackTarget.SheetBack(Overlay.Passwords, Overlay.Menu), target(Overlay.Passwords))
        assertEquals(BackTarget.SheetBack(Overlay.About, Overlay.Settings), target(Overlay.About))
        assertEquals(
            BackTarget.SheetBack(Overlay.ExtensionMenu, Overlay.Menu),
            target(Overlay.ExtensionMenu),
        )
        assertEquals(
            BackTarget.SheetClose(Overlay.ExtensionMenu),
            target(Overlay.ExtensionMenu, extensionReturn = Overlay.None),
        )
        assertEquals(
            BackTarget.SheetBack(Overlay.ReleaseNotes, Overlay.Settings),
            target(Overlay.ReleaseNotes),
        )
    }

    @Test fun promptsWinInTheOldOrder() {
        val base = BackTargetState(
            overlay = Overlay.Menu,
            settingsRoute = "hub",
            canGoBack = true,
            browserPrompt = true,
            permissionPrompt = true,
            androidPermissionRequest = true,
            filePickerRequest = true,
            pendingDownload = true,
            popupBlocked = true,
            selection = true,
            clearAllPrompt = true,
            contextMenu = true,
            findOpen = true,
            fullscreen = true,
        )
        assertEquals(BackTarget.Prompt(PromptKind.Browser), resolveBackTarget(base))
        assertEquals(
            BackTarget.Prompt(PromptKind.Permission),
            resolveBackTarget(base.copy(browserPrompt = false)),
        )
        assertEquals(
            BackTarget.Prompt(PromptKind.AndroidPermission),
            resolveBackTarget(base.copy(browserPrompt = false, permissionPrompt = false)),
        )
        assertEquals(
            BackTarget.Prompt(PromptKind.FilePicker),
            resolveBackTarget(
                base.copy(browserPrompt = false, permissionPrompt = false, androidPermissionRequest = false)
            ),
        )
        assertEquals(
            BackTarget.Prompt(PromptKind.Download),
            resolveBackTarget(
                base.copy(
                    browserPrompt = false,
                    permissionPrompt = false,
                    androidPermissionRequest = false,
                    filePickerRequest = false,
                )
            ),
        )
        assertEquals(
            BackTarget.Prompt(PromptKind.PopupBlocked),
            resolveBackTarget(
                base.copy(
                    browserPrompt = false,
                    permissionPrompt = false,
                    androidPermissionRequest = false,
                    filePickerRequest = false,
                    pendingDownload = false,
                )
            ),
        )
        assertEquals(
            BackTarget.Prompt(PromptKind.Selection),
            resolveBackTarget(
                base.copy(
                    browserPrompt = false,
                    permissionPrompt = false,
                    androidPermissionRequest = false,
                    filePickerRequest = false,
                    pendingDownload = false,
                    popupBlocked = false,
                )
            ),
        )
        assertEquals(
            BackTarget.Prompt(PromptKind.ClearAll),
            resolveBackTarget(
                base.copy(
                    browserPrompt = false,
                    permissionPrompt = false,
                    androidPermissionRequest = false,
                    filePickerRequest = false,
                    pendingDownload = false,
                    popupBlocked = false,
                    selection = false,
                )
            ),
        )
        assertEquals(
            BackTarget.ContextMenu,
            resolveBackTarget(
                base.copy(
                    browserPrompt = false,
                    permissionPrompt = false,
                    androidPermissionRequest = false,
                    filePickerRequest = false,
                    pendingDownload = false,
                    popupBlocked = false,
                    selection = false,
                    clearAllPrompt = false,
                )
            ),
        )
    }

    @Test fun exitConfirmWinsOverPageHistory() {
        assertEquals(
            BackTarget.ExitConfirm,
            resolveBackTarget(
                BackTargetState(
                    overlay = Overlay.None,
                    settingsRoute = "hub",
                    canGoBack = true,
                    exitConfirm = true,
                )
            ),
        )
    }

    @Test fun sheetBackKeepsTheOverlayOpen() {
        val t = target(Overlay.Settings, route = "look") as BackTarget.SettingsRouteUp
        assertEquals(BackTarget.SettingsRouteUp, t)
        val back = target(Overlay.Account) as BackTarget.SheetBack
        assertEquals(Overlay.Account, back.overlay)
        assertEquals(Overlay.Menu, back.to)
    }
}
