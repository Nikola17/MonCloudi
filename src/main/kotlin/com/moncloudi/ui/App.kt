package com.moncloudi.ui

import androidx.compose.ui.input.key.type

import androidx.compose.ui.input.key.key

import androidx.compose.ui.input.key.onKeyEvent

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private fun Tab.icon(selected: Boolean): ImageVector = when (this) {
    Tab.Home -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
    Tab.Search -> if (selected) Icons.Filled.Search else Icons.Outlined.Search
    Tab.Library -> if (selected) AppIcons.Folder else AppIcons.FolderOpen
    Tab.Downloads -> if (selected) AppIcons.Download else AppIcons.DownloadOutlined
    Tab.Addons -> AppIcons.Extension
    Tab.Settings -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
}

/** Set by Main: the single close path shared by the window's cross and the in-app cross. */
internal object AppCloseHandler {
    var onClose: (() -> Unit)? = null
}

@Composable
fun rememberNavigator(): Navigator {
    val scope = rememberCoroutineScope()
    return remember { Navigator(scope) }
}

@Composable
fun App(nav: Navigator) {
    val tabs = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()
    var showProfileSwitcher by remember { mutableStateOf(false) }
    var activeReminder by remember { mutableStateOf<com.moncloudi.core.ProgramReminder?>(null) }

    // Apply user-configured startup screen once on launch.
    LaunchedEffect(Unit) {
        when (com.moncloudi.core.Store.settings.startupScreen.lowercase()) {
            "guide" -> nav.push(Route.TvGuide)
            "sports" -> nav.push(Route.Sports)
            "calendar" -> nav.push(Route.Calendar)
            "library" -> nav.select(Tab.Library)
            "search" -> nav.select(Tab.Search)
        }
    }

    // Background Program Reminder checker (fires when a scheduled TV/Sports programme starts).
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            val now = System.currentTimeMillis()
            val reminders = com.moncloudi.core.Store.settings.programReminders
            val due = reminders.firstOrNull { now >= it.startMs && now - it.startMs < 15 * 60_000L }
            if (due != null) {
                com.moncloudi.core.Store.removeReminder(due.id)
                activeReminder = due
            }
            // Prune expired reminders (> 15 min past start)
            reminders.filter { now - it.startMs >= 15 * 60_000L }.forEach {
                com.moncloudi.core.Store.removeReminder(it.id)
            }
        }
    }

    CloudStreamTheme {
        CompositionLocalProvider(LocalNavigator provides nav) {
            val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
            Surface(
                // Keyboard / gamepad: the arrows move between posters, buttons and the sidebar (Enter opens).
                Modifier.fillMaxSize().onKeyEvent { event ->
                    if (event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onKeyEvent false
                    if (CommandPaletteState.open && event.key == androidx.compose.ui.input.key.Key.Escape) {
                        CommandPaletteState.open = false
                        return@onKeyEvent true
                    }
                    if (showProfileSwitcher && event.key == androidx.compose.ui.input.key.Key.Escape) {
                        showProfileSwitcher = false
                        return@onKeyEvent true
                    }
                    if (CommandPaletteState.open) return@onKeyEvent false
                    if (com.moncloudi.player.PlayerSurface.active && !com.moncloudi.player.PlayerSurface.panelOpen) return@onKeyEvent false
                    val direction = when (event.key) {
                        androidx.compose.ui.input.key.Key.DirectionLeft -> androidx.compose.ui.focus.FocusDirection.Left
                        androidx.compose.ui.input.key.Key.DirectionRight -> androidx.compose.ui.focus.FocusDirection.Right
                        androidx.compose.ui.input.key.Key.DirectionUp -> androidx.compose.ui.focus.FocusDirection.Up
                        androidx.compose.ui.input.key.Key.DirectionDown -> androidx.compose.ui.focus.FocusDirection.Down
                        else -> return@onKeyEvent false
                    }
                    // Nothing selected yet: start with the first element.
                    focusManager.moveFocus(direction) || focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Next)
                },
                color = CsColors.Background,
            ) {
                Box(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxSize()) {
                    if (!(HomeState.cinema && nav.tab == Tab.Home && nav.stack.isEmpty())) {
                        Sidebar(nav, onSwitchProfile = { showProfileSwitcher = true })
                    }
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        // The current tab stays composed under opened pages to keep its scroll position.
                        tabs.SaveableStateProvider(nav.tab) {
                            when (nav.tab) {
                                Tab.Home -> HomeScreen()
                                Tab.Search -> SearchScreen()
                                Tab.Library -> LibraryScreen()
                                Tab.Downloads -> DownloadsScreen()
                                Tab.Addons -> ExtensionsScreen()
                                Tab.Settings -> SettingsScreen()
                            }
                        }
                        nav.stack.lastOrNull()?.let { route ->
                            Surface(Modifier.fillMaxSize(), color = CsColors.Background) {
                                when (route) {
                                    is Route.Details -> DetailsScreen(route)
                                    is Route.Category -> CategoryScreen(route)
                                    is Route.Actor -> ActorScreen(route)
                                    is Route.Settings -> SettingsPageScreen(route.page)
                                    Route.TvGuide -> TvGuideScreen()
                                    Route.MultiLive -> MultiLiveScreen()
                                    Route.Stats -> StatsScreen()
                                    Route.Sports -> SportsScreen()
                                    Route.Calendar -> CalendarScreen()
                                }
                            }
                        }
                        PlaybackOverlays(Modifier.align(Alignment.BottomStart))
                        activeReminder?.let { rem ->
                            Row(
                                Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 18.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(CsColors.SurfaceHigh)
                                    .border(1.dp, CsColors.Primary, RoundedCornerShape(14.dp))
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(AppIcons.Notifications, null, tint = CsColors.Primary, modifier = Modifier.size(22.dp))
                                Column {
                                    Text("Rappel : ${rem.title}", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color.White)
                                    Text("Démarre maintenant sur ${rem.channelName}", fontSize = 12.sp, color = CsColors.TextMuted)
                                }
                                if (rem.channelUrl.isNotBlank() && rem.apiName.isNotBlank()) {
                                    Button(onClick = {
                                        activeReminder = null
                                        scope.launch {
                                            val prov = com.moncloudi.plugins.PluginManager.providers
                                                .filterIsInstance<com.moncloudi.providers.IptvProvider>()
                                                .firstOrNull { it.name == rem.apiName }
                                            val resp = prov?.let { runCatching { withContext(Dispatchers.IO) { it.load(rem.channelUrl) } }.getOrNull() }
                                            if (prov != null && resp != null) {
                                                com.moncloudi.player.PlayQueue.play(prov, resp, autoPlay = true)
                                            } else {
                                                nav.toast("Impossible d'ouvrir ${rem.channelName}")
                                            }
                                        }
                                    }) {
                                        Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(16.dp))
                                        Text(" Regarder")
                                    }
                                }
                                TextButton(onClick = { activeReminder = null }) { Text("Fermer") }
                            }
                        }
                        // Dark snackbar: the material3 default is a light bar in a dark theme,
                        // which showed as a white strip at the bottom of the screen.
                        SnackbarHost(nav.snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp)) { data ->
                            androidx.compose.material3.Snackbar(
                                data,
                                containerColor = CsColors.SurfaceHigh,
                                contentColor = Color.White,
                                actionColor = CsColors.Primary,
                                dismissActionContentColor = CsColors.TextMuted,
                            )
                        }
                    }
                }
                if (showProfileSwitcher) {
                    WhoIsWatchingScreen(
                        onSelected = { profile ->
                            switchToProfile(profile, nav)
                            showProfileSwitcher = false
                        },
                        onClose = { showProfileSwitcher = false },
                    )
                }
                // Ctrl+K Command Palette modal overlay
                CommandPaletteOverlay(nav)
                // The video inside the window, above everything (the pages stay as they were underneath).
                if (com.moncloudi.player.PlayerSurface.active) EmbeddedPlayer()
                }
            }
        }
    }
}

/** CloudStream's TV-style side bar with 1-click Netflix profile switcher at the top. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Sidebar(nav: Navigator, onSwitchProfile: () -> Unit) {
    val profile = com.moncloudi.core.Store.profile
    val profileInteraction = remember { MutableInteractionSource() }
    val profileHovered by profileInteraction.collectIsActiveAsState()

    Column(
        Modifier.width(88.dp).fillMaxHeight().background(CsColors.Sidebar).padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 1-click Netflix-style profile switcher button right in the sidebar.
        TooltipArea(
            tooltip = {
                Text(
                    "Profil : ${profile.name} · Changer",
                    fontSize = 13.sp,
                    color = Color.White,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(CsColors.SurfaceHigh)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            },
            delayMillis = 300,
        ) {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .hoverable(profileInteraction)
                    .clickable(profileInteraction, indication = null, onClick = onSwitchProfile)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(percent = 20))
                        .border(
                            if (profileHovered) 2.5.dp else 1.5.dp,
                            if (profileHovered) Color.White else Color.White.copy(alpha = 0.22f),
                            RoundedCornerShape(percent = 20),
                        ),
                ) {
                    ProfileAvatarTile(
                        avatarId = profile.avatar,
                        fallbackColor = profile.color,
                        fallbackName = profile.name,
                        sizeDp = 46,
                        cornerPercent = 20,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    profile.name,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (profileHovered) Color.White else CsColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
        Tab.entries.forEach { tab ->
            val selected = nav.tab == tab
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsActiveAsState()
            TooltipArea(
                tooltip = {
                    Text(
                        tab.label, fontSize = 13.sp, color = Color.White,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(CsColors.SurfaceHigh)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                },
                delayMillis = 400,
            ) {
                Box(
                    Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                selected -> CsColors.Primary.copy(alpha = 0.18f)
                                hovered -> Color.White.copy(alpha = 0.08f)
                                else -> Color.Transparent
                            }
                        )
                        .hoverable(interaction)
                        .clickable(interaction, indication = null) { nav.select(tab) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        tab.icon(selected), tab.label,
                        tint = if (selected) CsColors.Primary else Color.White,
                        modifier = Modifier.size(30.dp),
                    )
                    // New episodes of followed series.
                    val count = if (tab == Tab.Library) com.moncloudi.core.Store.library.newEpisodes.size else 0
                    if (count > 0) {
                        Box(
                            Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp).size(20.dp)
                                .clip(CircleShape).background(CsColors.Error),
                            contentAlignment = Alignment.Center,
                        ) { Text(if (count > 9) "9+" else "$count", fontSize = 11.sp, color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) }
                    }
                }
            }
        }
        }
        // Subtle Ctrl+K quick launcher pill at the bottom of the sidebar.
        TooltipArea(
            tooltip = {
                Text(
                    "Palette rapide (Ctrl+K)", fontSize = 13.sp, color = Color.White,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(CsColors.SurfaceHigh)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            },
            delayMillis = 300,
        ) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                    .clickable { CommandPaletteState.open = true }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Ctrl+K", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = CsColors.TextMuted)
            }
        }
    }
}
