package com.moncloudi

import androidx.compose.material3.AlertDialog
import com.moncloudi.ui.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import com.moncloudi.core.Backup
import com.moncloudi.core.Logger
import com.moncloudi.core.Store
import com.moncloudi.net.Network
import com.moncloudi.plugins.PluginManager
import com.moncloudi.providers.BuiltinProviders
import com.moncloudi.ui.CloudStreamTheme
import com.moncloudi.ui.StartupGate
import com.moncloudi.ui.rememberNavigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.AWTEvent
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.MouseEvent
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Mouse "back" button as Java numbers it: on Linux, 4 and 5 are the horizontal scroll of touchpads. */
private val backButton = if (System.getProperty("os.name").lowercase().contains("linux")) 6 else 4

/** Ensures only one MonCloudi instance runs at a time; a second launch activates the existing window. */
private object SingleInstance {
    @Volatile var onActivate: (() -> Unit)? = null
    private var server: ServerSocket? = null
    private val portFile get() = java.io.File(com.moncloudi.core.AppDirs.root, ".instance-port")

    /** Returns false if another instance is already running (and was just signaled to come to front). */
    fun acquire(): Boolean {
        val existingPort = runCatching { portFile.takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull() }.getOrNull()
        if (existingPort != null && existingPort in 1..65535) {
            val notified = runCatching {
                Socket(InetAddress.getLoopbackAddress(), existingPort).use { sock ->
                    sock.soTimeout = 1000
                    sock.getOutputStream().write("SHOW\n".toByteArray())
                    sock.getOutputStream().flush()
                }
                true
            }.getOrDefault(false)
            if (notified) return false
        }
        val bound = runCatching { ServerSocket(0, 4, InetAddress.getLoopbackAddress()) }.getOrNull() ?: return true
        server = bound
        runCatching { portFile.writeText(bound.localPort.toString()); portFile.deleteOnExit() }
        Thread({
            while (!bound.isClosed) {
                runCatching {
                    bound.accept().use { client ->
                        val line = client.getInputStream().bufferedReader().readLine()
                        if (line == "SHOW") onActivate?.invoke()
                    }
                }
            }
        }, "moncloudi-instance").apply { isDaemon = true }.start()
        return true
    }

    fun release() {
        runCatching { server?.close() }
        runCatching { portFile.delete() }
    }
}

fun main(args: Array<String>) {
    // Headless on-demand CloudStream (.cs3) worker mode for the lightweight Rust Windows client.
    // Skips Compose / Swing / Skia completely so JVM only runs when .cs3 extensions are requested.
    if ("--cs3-worker" in args) {
        Logger.install()
        Network.apply(Network.chosen())
        com.moncloudi.plugins.PluginManager.configureLibrary()
        val preferredPort = args.firstOrNull { it.startsWith("--port=") }?.substringAfter("=")?.toIntOrNull() ?: 8799
        kotlinx.coroutines.runBlocking {
            PluginManager.loadInstalled()
        }
        val port = com.moncloudi.sync.CompanionServer.start(preferredPort) ?: return
        val token = Store.settings.companionToken
        println("MONCLOUDI_CS3_READY $port $token")
        System.out.flush()
        // Exit automatically when parent process closes stdin.
        runCatching { while (System.`in`.read() != -1) {} }
        runCatching { com.moncloudi.sync.CompanionServer.stop() }
        return
    }
    val startHidden = com.moncloudi.core.Autostart.HIDDEN_ARG in args
    val smokeDir = args.firstOrNull { it.startsWith("--smoke-test=") }?.substringAfter("=")?.let { java.io.File(it) }
    if (smokeDir == null && !SingleInstance.acquire()) {
        return
    }
    Logger.install()
    com.moncloudi.core.CrashReport.install()
    com.moncloudi.core.CrashReport.collectJvmCrashes()
    Runtime.getRuntime().addShutdownHook(Thread {
        runCatching { com.moncloudi.player.PlayerSurface.stopBlocking() }
        runCatching { com.moncloudi.player.LiveRelay.close() }
        runCatching { com.moncloudi.core.Store.flushLibrary() }
        runCatching { SingleInstance.release() }
        runCatching { com.moncloudi.net.ChromiumBrowser.shutdown() }
    })
    Network.apply(Network.chosen())
    com.moncloudi.plugins.PluginManager.configureLibrary()

    // Objects holding Compose state are created here, before any background thread can create them
    // while the window is composing (Compose refuses to read a state born after its snapshot).
    listOf(
        com.moncloudi.player.PlaybackManager, com.moncloudi.player.PlayerController, com.moncloudi.cast.CastManager,
        com.moncloudi.core.Taste, com.moncloudi.ui.ImageLoader,
        com.moncloudi.plugins.ExtensionHealth, com.moncloudi.player.PlayerSurface, com.moncloudi.core.Parental,
    )

    appScope.launch {
        // Plugins first, alone: the home screen waits for them, so nothing may compete with
        // their disk/CPU. The account syncs run in parallel on their own coroutine.
        launch { PluginManager.loadInstalled() }
        launch {
            delay(1500) // let plugin loading have the disk first
            Store.settings.stremioAccount?.takeIf { it.connected }?.let { acc ->
                runCatching { com.moncloudi.providers.StremioAccountClient.syncAccount(acc) }
                    .onFailure { Logger.error("Synchronisation compte Stremio", it) }
            }
            BuiltinProviders.sync()
        }
        // Cheap, input-related starters stay immediate.
        com.moncloudi.player.RemoteControl.applySettings()
        com.moncloudi.sync.CompanionServer.applySettings()
        com.moncloudi.ui.GamepadInput.start()
        // Everything else waits until the first frames are on screen: updates, watchers and
        // syncs used to compete with the startup and made the launch feel slow.
        launch {
            delay(8000)
            if (Store.settings.autoUpdatePlugins) {
                runCatching { PluginManager.updateAll() }.onFailure { Logger.error("Mise à jour des extensions", it) }
            }
            com.moncloudi.core.EpisodeWatcher.start()
            com.moncloudi.core.Availability.start()
            com.moncloudi.plugins.ExtensionHealth.checkIfDue()
            com.moncloudi.sync.FolderSync.start()
            Backup.autoBackupIfDue()
            if (Store.settings.recommendationsEnabled) com.moncloudi.providers.TasteEnricher.enrichSoon()
        }
    }

    application {
        val state = rememberWindowState(width = 1360.dp, height = 860.dp, placement = WindowPlacement.Maximized)
        com.moncloudi.player.PlayerSurface.window = state
        val nav = rememberNavigator()
        var confirmExit by remember { mutableStateOf(false) }

        // Desktop notifications for new episodes, through the system tray.
        val trayState = rememberTrayState()
        DisposableEffect(Unit) {
            com.moncloudi.core.EpisodeWatcher.onNewEpisode = { release ->
                trayState.sendNotification(
                    Notification(com.moncloudi.ui.I18n.tr("Nouvel épisode disponible"), "${release.item.name} · ${release.label}", Notification.Type.Info),
                )
            }
            com.moncloudi.core.Availability.onAvailable = { item, provider ->
                trayState.sendNotification(
                    Notification(
                        com.moncloudi.ui.I18n.tr("Maintenant disponible"),
                        "${item.name} — ${provider}",
                        Notification.Type.Info,
                    ),
                )
            }
            onDispose {
                com.moncloudi.core.EpisodeWatcher.onNewEpisode = null
                com.moncloudi.core.Availability.onAvailable = null
            }
        }
        // Hidden in the notification area: started with the computer, or window closed with "keep running".
        var windowVisible by remember { mutableStateOf(!(startHidden && isTraySupported)) }
        fun show() {
            windowVisible = true
            state.isMinimized = false
        }
        DisposableEffect(Unit) {
            SingleInstance.onActivate = { javax.swing.SwingUtilities.invokeLater(::show) }
            onDispose { SingleInstance.onActivate = null }
        }
        val inTray = isTraySupported && (Store.settings.newEpisodeNotifications || Store.settings.closeToTray || !windowVisible)
        if (inTray) {
            Tray(
                icon = painterResource("icon.png"),
                state = trayState,
                tooltip = "MonCloudi",
                onAction = {
                    show()
                    if (com.moncloudi.core.Store.library.newEpisodes.isNotEmpty()) nav.select(com.moncloudi.ui.Tab.Library)
                },
                menu = {
                    Item(com.moncloudi.ui.I18n.tr("Ouvrir MonCloudi"), onClick = ::show)
                    Item(com.moncloudi.ui.I18n.tr("Quitter"), onClick = ::exitApplication)
                },
            )
        }
        // A crash of the window: report saved, offered to the user, then the app closes cleanly.
        @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.window.LocalWindowExceptionHandlerFactory provides
                androidx.compose.ui.window.WindowExceptionHandlerFactory { window ->
                    androidx.compose.ui.window.WindowExceptionHandler { error ->
                        Logger.error("Plantage de la fenêtre", error)
                        showCrashDialog(window, error)
                        window.dispose()
                        kotlin.system.exitProcess(1)
                    }
                },
        ) {
        // One close path for the window's own cross and the in-app cross on the home screen.
        val requestClose: () -> Unit = {
            when {
                Store.settings.closeToTray && isTraySupported -> {
                    // Never leave an integrated video playing invisibly with audio in the tray.
                    if (com.moncloudi.player.PlayerSurface.active) com.moncloudi.player.PlayerSurface.stop()
                    windowVisible = false
                    if (!Store.settings.backgroundHintShown) {
                        Store.updateSettings { it.copy(backgroundHintShown = true) }
                        trayState.sendNotification(
                            Notification(
                                "MonCloudi",
                                com.moncloudi.ui.I18n.tr("MonCloudi continue en arrière-plan. Pour quitter : clic droit sur son icône → Quitter."),
                                Notification.Type.Info,
                            ),
                        )
                    }
                }
                Store.settings.confirmExit -> confirmExit = true
                else -> {
                    if (com.moncloudi.player.PlayerSurface.active) com.moncloudi.player.PlayerSurface.stopBlocking()
                    exitApplication()
                }
            }
        }
        Window(
            visible = windowVisible,
            onCloseRequest = requestClose,
            state = state,
            // Picture in picture: the small player stays above the other windows.
            alwaysOnTop = com.moncloudi.player.PlayerSurface.pip,
            title = "MonCloudi",
            icon = painterResource("icon.png"),
            onPreviewKeyEvent = { event ->
                val isEsc = event.key == Key.Escape
                val isBack = isEsc || (event.isAltPressed && event.key == Key.DirectionLeft)
                val isBackspace = event.key == Key.Backspace
                val surface = com.moncloudi.player.PlayerSurface
                when {
                    event.type != KeyEventType.KeyDown -> false
                    // Ctrl+K Command Palette (anywhere outside active video playback)
                    !surface.active && event.isCtrlPressed && event.key == Key.K -> true.also {
                        com.moncloudi.ui.CommandPaletteState.toggle()
                    }
                    !surface.active && com.moncloudi.ui.CommandPaletteState.open && isEsc -> true.also {
                        com.moncloudi.ui.CommandPaletteState.open = false
                    }
                    // Let uosc popup menus handle Escape (close menu) and Backspace (menu search) instead of killing playback.
                    surface.active && surface.menuOpen && isEsc -> true.also { surface.key("ESC") }
                    surface.active && surface.menuOpen && isBackspace -> true.also { surface.key("BS") }
                    // Close the embedded side panel (Subtitles/Audio/Sources/Episodes/EPG) first on Escape.
                    surface.active && surface.panelOpen && isEsc -> true.also {
                        surface.panelOpen = false
                        surface.epgOverlayOpen = false
                    }
                    surface.active && surface.panelOpen && isBackspace -> false
                    surface.active && isBackspace -> true.also { surface.stop() }
                    surface.active && event.key == Key.F11 -> true.also { surface.switchFullscreen(!surface.fullscreen, hideControlsImmediately = !surface.fullscreen) }
                    // Live TV transparent EPG overlay (G) & Last Channel (L) & quick Subtitles toggle (V).
                    // Never intercept bare letters when PiP, a side panel, or the EPG search overlay is open (avoids eating typing!).
                    surface.active && !surface.pip && !surface.panelOpen && !surface.epgOverlayOpen && !surface.menuOpen &&
                        event.key == Key.G && com.moncloudi.player.PlaybackManager.nowPlaying?.request?.isLive == true -> true.also {
                        surface.epgOverlayOpen = true
                        surface.showControlsNow()
                    }
                    surface.active && !surface.pip && !surface.panelOpen && !surface.epgOverlayOpen && !surface.menuOpen &&
                        event.key == Key.L &&
                        com.moncloudi.player.PlaybackManager.nowPlaying?.request?.isLive == true &&
                        com.moncloudi.player.PlaybackManager.canZapLastChannel -> true.also {
                        com.moncloudi.player.PlaybackManager.zapToLastChannel()
                        surface.showControlsNow()
                    }
                    surface.active && !surface.pip && !surface.panelOpen && !surface.epgOverlayOpen && !surface.menuOpen &&
                        event.key == Key.V &&
                        com.moncloudi.player.PlaybackManager.nowPlaying?.request?.isLive != true -> true.also {
                        com.moncloudi.player.PlayerController.toggleSubtitles()
                        surface.showControlsNow()
                    }
                    // Netflix / myCANAL player shortcuts: work even when a bar button or slider has focus (never while in PiP or side panel/EPG).
                    surface.active && !surface.pip && !surface.panelOpen && !surface.epgOverlayOpen && !surface.menuOpen && event.key == Key.F -> true.also {
                        surface.switchFullscreen(!surface.fullscreen, hideControlsImmediately = !surface.fullscreen)
                    }
                    surface.active && !surface.pip && !surface.panelOpen && !surface.epgOverlayOpen && !surface.menuOpen && event.key == Key.Spacebar -> true.also {
                        com.moncloudi.player.PlayerController.togglePause()
                        surface.showControlsNow()
                    }
                    surface.active && !surface.pip && !surface.panelOpen && !surface.epgOverlayOpen && !surface.menuOpen && event.key == Key.M -> true.also {
                        com.moncloudi.player.PlayerController.toggleMute()
                        surface.showControlsNow()
                    }
                    surface.active && !surface.pip && !surface.panelOpen && !surface.epgOverlayOpen && !surface.menuOpen && event.key == Key.DirectionLeft -> true.also {
                        val delta = when {
                            event.isCtrlPressed -> -300.0
                            event.isShiftPressed -> -60.0
                            else -> -10.0
                        }
                        com.moncloudi.player.PlayerController.seekBy(delta)
                        surface.showControlsNow()
                    }
                    surface.active && !surface.panelOpen && !surface.menuOpen && event.key == Key.DirectionRight -> true.also {
                        val delta = when {
                            event.isCtrlPressed -> 300.0
                            event.isShiftPressed -> 60.0
                            else -> 10.0
                        }
                        com.moncloudi.player.PlayerController.seekBy(delta)
                        surface.showControlsNow()
                    }
                    surface.active && !surface.panelOpen && !surface.menuOpen && event.key == Key.DirectionUp -> true.also {
                        com.moncloudi.player.PlayerController.changeVolume(com.moncloudi.player.PlayerController.volume + 5)
                        surface.showControlsNow()
                    }
                    surface.active && !surface.panelOpen && !surface.menuOpen && event.key == Key.DirectionDown -> true.also {
                        com.moncloudi.player.PlayerController.changeVolume(com.moncloudi.player.PlayerController.volume - 5)
                        surface.showControlsNow()
                    }
                    !isBack -> false
                    // Escape leaves full screen / picture in picture first, then closes the video cleanly.
                    surface.fullscreen -> true.also { surface.switchFullscreen(false) }
                    surface.pip -> true.also { surface.switchPip(false) }
                    surface.active -> true.also { surface.stop() }
                    else -> nav.back()
                }
            },
        ) {
            // Expose the native AWT/Compose window so PlayerSurface can perform true borderless fullscreen on Windows.
            DisposableEffect(window) {
                com.moncloudi.player.PlayerSurface.awtWindow = window
                onDispose {
                    if (com.moncloudi.player.PlayerSurface.awtWindow === window) {
                        com.moncloudi.player.PlayerSurface.awtWindow = null
                    }
                }
            }
            // Mouse "back" button (button 4) navigates back, like in a browser.
            DisposableEffect(Unit) {
                val listener = AWTEventListener { e ->
                    if (e is MouseEvent && e.id == MouseEvent.MOUSE_RELEASED && e.button == backButton && !com.moncloudi.player.PlayerSurface.active) nav.back()
                }
                Toolkit.getDefaultToolkit().addAWTEventListener(listener, AWTEvent.MOUSE_EVENT_MASK)
                onDispose { Toolkit.getDefaultToolkit().removeAWTEventListener(listener) }
            }
            StartupGate(nav)
            com.moncloudi.ui.AppCloseHandler.onClose = requestClose
            if (smokeDir != null) com.moncloudi.ui.SmokeTest(window, nav, smokeDir) { exitApplication() }
            if (confirmExit) {
                CloudStreamTheme {
                    AlertDialog(
                        onDismissRequest = { confirmExit = false },
                        title = { Text("Quitter MonCloudi ?") },
                        confirmButton = { TextButton(onClick = ::exitApplication) { Text("Quitter") } },
                        dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("Annuler") } },
                    )
                }
            }
        }
        }
    }
}

/** Swing dialog (Compose may be broken at this point): report saved, copied or posted on GitHub. */
private fun showCrashDialog(parent: java.awt.Window?, error: Throwable) {
    val tr = com.moncloudi.ui.I18n::tr
    val report = com.moncloudi.core.CrashReport.build(com.moncloudi.ui.APP_VERSION, error)
    val file = runCatching { com.moncloudi.core.CrashReport.save(report) }.getOrNull()
    val options = arrayOf(tr("Signaler sur GitHub"), tr("Copier le rapport"), tr("Fermer"))
    val message = tr("MonCloudi a rencontré un problème et doit se fermer.") + "\n" +
        (file?.let { tr("Rapport enregistré dans {}").replace("{}", it.path) + "\n" } ?: "") +
        tr("Le rapport ne contient ni mots de passe ni clés.")
    val choice = javax.swing.JOptionPane.showOptionDialog(
        parent, message, "MonCloudi", javax.swing.JOptionPane.DEFAULT_OPTION, javax.swing.JOptionPane.ERROR_MESSAGE,
        null, options, options[0],
    )
    when (choice) {
        0 -> runCatching {
            val title = "Plantage : ${error.javaClass.simpleName}: ${error.message.orEmpty().take(80)}"
            java.awt.Desktop.getDesktop().browse(java.net.URI(com.moncloudi.core.CrashReport.issueUrl(title, report)))
        }
        1 -> runCatching {
            java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(report), null)
            javax.swing.JOptionPane.showMessageDialog(parent, tr("Rapport copié"), "MonCloudi", javax.swing.JOptionPane.INFORMATION_MESSAGE)
        }
    }
}
