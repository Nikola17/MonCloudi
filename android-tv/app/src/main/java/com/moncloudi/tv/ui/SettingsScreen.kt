package com.moncloudi.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moncloudi.tv.BuildConfig
import com.moncloudi.tv.core.TvAppUpdate
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.TvTrackerAccount
import com.moncloudi.tv.core.TvUpdates
import com.moncloudi.tv.player.formatAudioDelayMs
import com.moncloudi.tv.plugins.TvPluginManager
import com.moncloudi.tv.providers.TrackerDeviceCode
import com.moncloudi.tv.providers.TvEnrichment
import com.moncloudi.tv.providers.TvLanSetupServer
import com.moncloudi.tv.providers.TvTrackers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Exact PC `SettingsScreen` mirror:
 * - Profile banner card at top (72 dp avatar + name + "Changer ou gérer les profils")
 * - Exact 7 category rows with right chevrons
 * - Version footer matching PC
 * - Parental PIN gate if active profile is a Kids profile with a parental PIN set
 */
@Composable
fun TvSettingsScreen(
    onOpenSub: (TvSettingsPage) -> Unit,
    onSwitchProfiles: () -> Unit,
    onToast: (String) -> Unit,
) {
    val profile = TvStore.profile
    val parentalPin = TvStore.settings.parentalPin?.takeIf { it.isNotBlank() }
    var unlocked by remember(profile.id) { mutableStateOf(!profile.kids || parentalPin == null) }
    var showPinPrompt by remember { mutableStateOf(false) }

    if (!unlocked) {
        MessageBox(
            "Paramètres protégés (Profil Enfant)",
            "Entrez le code PIN parental pour accéder aux paramètres.",
        ) {
            TvButton("Déverrouiller", primary = true, onClick = { showPinPrompt = true }) { fg ->
                Icon(Icons.Default.Lock, null, tint = fg, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
        }
        if (showPinPrompt && parentalPin != null) {
            TvPinDialog(
                title = "Code PIN parental",
                expectedPin = parentalPin,
                onSuccess = { showPinPrompt = false; unlocked = true },
                onDismiss = { showPinPrompt = false },
            )
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 36.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Profile card (exact PC SettingsScreen header)
        TvFocusBox(
            onClick = onSwitchProfiles,
            shape = RoundedCornerShape(14.dp),
            containerColor = Color.Transparent,
            focusedColor = CsColors.SurfaceHigh,
            unfocusedBorderColor = Color.Transparent,
            focusScale = 1.02f,
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                ProfileAvatarTile(profile.avatar, profile.color, profile.name, 68, cornerPercent = 18)
                Column(Modifier.padding(start = 18.dp)) {
                    Text(profile.name, style = MaterialTheme.typography.headlineMedium, color = Color.White)
                    Text("Changer ou gérer les profils", fontSize = 13.sp, color = CsColors.TextMuted)
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        TvSettingsPage.entries.forEach { page ->
            TvFocusBox(
                onClick = { onOpenSub(page) },
                shape = RoundedCornerShape(10.dp),
                containerColor = Color.Transparent,
                focusedColor = CsColors.SurfaceHigh,
                unfocusedBorderColor = Color.Transparent,
                focusScale = 1.015f,
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp, horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(page.title, fontSize = 21.sp, fontWeight = FontWeight.Medium, color = Color.White, modifier = Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Color.White, modifier = Modifier.size(28.dp))
                }
            }
        }

        Text(
            "MonCloudi ${BuildConfig.APP_VERSION}  •  CloudStream library 4846fba  •  Android TV",
            color = Color(0xFFCCCCCC),
            fontSize = 15.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvSettingsSubScreen(
    page: TvSettingsPage,
    onBack: () -> Unit,
    onOpenProfiles: () -> Unit,
    onToast: (String) -> Unit,
) {
    val s = TvStore.settings
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(page.title, onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 36.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (page) {
                TvSettingsPage.General -> {
                    SettingsSectionCard("Langue de l'interface", "S'applique immédiatement sur toute l'application (avec inversion RTL pour l'arabe).") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            TvI18n.languages.forEach { (code, label) ->
                                TvFilterPill(label, selected = s.language == code, onClick = {
                                    TvStore.updateSettings { it.copy(language = code) }
                                })
                            }
                        }
                    }
                    SettingsSectionCard("Écran de démarrage", "Choisissez l'écran ouvert automatiquement au lancement de MonCloudi TV.") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                "home" to "Accueil",
                                "guide" to "Guide TV",
                                "sports" to "Sports Trak",
                                "calendar" to "Calendrier",
                                "library" to "Bibliothèque",
                                "downloads" to "Téléch. / DVR",
                                "search" to "Recherche",
                            ).forEach { (id, label) ->
                                TvFilterPill(label, selected = s.startupScreen == id, onClick = {
                                    TvStore.updateSettings { it.copy(startupScreen = id) }
                                })
                            }
                        }
                    }
                    SettingsToggleRow(
                        title = "Enregistrer l'historique de recherche",
                        subtitle = "Affiche vos recherches récentes dans l'onglet Recherche",
                        checked = s.searchHistoryEnabled,
                        onChange = { v -> TvStore.updateSettings { it.copy(searchHistoryEnabled = v) } },
                    )
                    SettingsToggleRow(
                        title = "Mettre à jour les extensions au démarrage",
                        subtitle = "Actualise automatiquement les plugins CloudStream (.cs3)",
                        checked = s.autoUpdatePlugins,
                        onChange = { v -> TvStore.updateSettings { it.copy(autoUpdatePlugins = v) } },
                    )
                    SettingsSectionCard("Cache de l'application", "Libère les caches d'images, de métadonnées et du guide EPG.") {
                        TvButton("Vider le cache", onClick = {
                            TvStore.clearCaches()
                            TvDetailsCache.clear()
                            TvEnrichment.clear()
                            onToast("Cache vidé")
                        })
                    }
                }

                TvSettingsPage.Player -> {
                    SettingsSectionCard("Qualité vidéo préférée") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(null to "Meilleure", 2160 to "4K", 1080 to "1080p", 720 to "720p", 480 to "480p").forEach { (q, lbl) ->
                                TvFilterPill(lbl, selected = s.preferredQuality == q, onClick = {
                                    TvStore.updateSettings { it.copy(preferredQuality = q) }
                                })
                            }
                        }
                    }
                    SettingsToggleRow(
                        title = "Lancer directement la meilleure source",
                        subtitle = "Sinon affiche la liste des serveurs avant la lecture",
                        checked = s.autoPlayBestSource,
                        onChange = { v -> TvStore.updateSettings { it.copy(autoPlayBestSource = v) } },
                    )
                    SettingsToggleRow(
                        title = "Reprendre la lecture là où je m'étais arrêté",
                        subtitle = "Sauvegarde automatique de la position par profil",
                        checked = s.resumePlayback,
                        onChange = { v -> TvStore.updateSettings { it.copy(resumePlayback = v) } },
                    )
                    SettingsToggleRow(
                        title = "Lecture automatique de l'épisode suivant",
                        subtitle = "Compte à rebours de 10 s à la fin d'un épisode",
                        checked = s.autoPlayNextEpisode,
                        onChange = { v -> TvStore.updateSettings { it.copy(autoPlayNextEpisode = v) } },
                    )
                    SettingsToggleRow(
                        title = "Préférence Binge Group",
                        subtitle = "Sélectionne automatiquement la même source / team sur l'épisode suivant et pré-charge 45 s avant la fin",
                        checked = s.preferBingeGroup,
                        onChange = { v -> TvStore.updateSettings { it.copy(preferBingeGroup = v) } },
                    )
                    SettingsSectionCard("« Vous regardez toujours ? »", "Met en pause automatiquement après N épisodes enchaînés (0 = désactivé).") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(0 to "Désactivé", 2 to "2 ép.", 3 to "3 ép.", 4 to "4 ép.", 5 to "5 ép.", 6 to "6 ép.").forEach { (count, lbl) ->
                                TvFilterPill(lbl, selected = s.stillWatchingEpisodes == count, onClick = {
                                    TvStore.updateSettings { it.copy(stillWatchingEpisodes = count) }
                                })
                            }
                        }
                    }
                    SettingsSectionCard("Tampon réseau (Buffer ExoPlayer)", "Ajuste le pré-chargement mémoire selon votre connexion Wi-Fi ou Ethernet.") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                "low" to "Faible (3–10 s)",
                                "balanced" to "Équilibré (15–50 s)",
                                "large" to "Large (30–120 s)",
                            ).forEach { (preset, lbl) ->
                                TvFilterPill(lbl, selected = s.networkBufferPreset == preset, onClick = {
                                    TvStore.updateSettings { it.copy(networkBufferPreset = preset) }
                                })
                            }
                        }
                    }
                    SettingsSectionCard("Synchro audio (Lip-Sync)", "Décalage actuel : ${formatAudioDelayMs(s.audioDelayMs)} (aussi réglable en direct dans Audio).") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TvButton("−50 ms", onClick = { TvStore.updateSettings { it.copy(audioDelayMs = (it.audioDelayMs - 50L).coerceIn(-2_000L, 2_000L)) } }, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
                            TvButton("0 ms", primary = s.audioDelayMs == 0L, onClick = { TvStore.updateSettings { it.copy(audioDelayMs = 0L) } }, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
                            TvButton("+50 ms", onClick = { TvStore.updateSettings { it.copy(audioDelayMs = (it.audioDelayMs + 50L).coerceIn(-2_000L, 2_000L)) } }, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
                        }
                    }
                    SettingsToggleRow(
                        title = "Saut auto des chaînes TV HS",
                        subtitle = "Passe automatiquement à la chaîne suivante si un flux live échoue",
                        checked = s.autoSkipDeadChannels,
                        onChange = { v -> TvStore.updateSettings { it.copy(autoSkipDeadChannels = v) } },
                    )
                    SettingsToggleRow(
                        title = "Mode Nuit Audio (voix boostées)",
                        subtitle = "Amplifie les dialogues et limite les pics sonores",
                        checked = s.nightAudioMode,
                        onChange = { v -> TvStore.updateSettings { it.copy(nightAudioMode = v) } },
                    )
                    SettingsToggleRow(
                        title = "AFR (fréquence d'affichage auto)",
                        subtitle = "Adapte la TV au 23.976 / 24 / 50 / 60 Hz natif du flux",
                        checked = s.autoFrameRate,
                        onChange = { v -> TvStore.updateSettings { it.copy(autoFrameRate = v) } },
                    )
                    SettingsToggleRow(
                        title = "Stats for Nerds",
                        subtitle = "Affiche résolution, FPS, codec, débit et buffer dans le lecteur",
                        checked = s.statsForNerds,
                        onChange = { v -> TvStore.updateSettings { it.copy(statsForNerds = v) } },
                    )
                    SettingsSectionCard("Smart Source Picker", "Priorise automatiquement vos serveurs locaux et filtre les mauvaises copies.") {
                        SettingsToggleRow("Serveurs Plex / Jellyfin en priorité", "Direct Play LAN avant les sources web (+100)", s.sourcePreferences.preferLocalServers) { v ->
                            TvStore.updateSettings { it.copy(sourcePreferences = it.sourcePreferences.copy(preferLocalServers = v)) }
                        }
                        SettingsToggleRow("Exclure les copies CAM / TS", "Déclasse fortement les rips cinéma (-100)", s.sourcePreferences.excludeCamTs) { v ->
                            TvStore.updateSettings { it.copy(sourcePreferences = it.sourcePreferences.copy(excludeCamTs = v)) }
                        }
                        SettingsToggleRow("Pré-charger les sources sur les fiches", "Démarrage quasi instantané au clic Lecture", s.sourcePreferences.prefetchOnDetailsOpen) { v ->
                            TvStore.updateSettings { it.copy(sourcePreferences = it.sourcePreferences.copy(prefetchOnDetailsOpen = v)) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(0.0 to "Taille illimitée", 10.0 to "10 Go max", 20.0 to "20 Go max", 40.0 to "40 Go max").forEach { (gb, lbl) ->
                                TvFilterPill(lbl, selected = s.sourcePreferences.maxFileSizeGb == gb, onClick = {
                                    TvStore.updateSettings { it.copy(sourcePreferences = it.sourcePreferences.copy(maxFileSizeGb = gb)) }
                                })
                            }
                        }
                    }
                    SettingsSectionCard("Vitesse de lecture par défaut") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                                TvFilterPill("${spd}×", selected = s.playbackSpeed == spd, onClick = {
                                    TvStore.updateSettings { it.copy(playbackSpeed = spd) }
                                })
                            }
                        }
                    }
                    // Subtitle style customization (exact PC SubtitleStyle parity!)
                    SettingsSectionCard("Style des sous-titres", "Appliqué en temps réel dans ExoPlayer sur vos sous-titres internes et externes.") {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.Black)
                                .padding(vertical = 18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            androidx.compose.material3.Text(
                                "Exemple de sous-titre sur votre TV",
                                color = Color(s.subtitleColor),
                                fontSize = (s.subtitleSize * 0.36f).sp,
                                fontWeight = if (s.subtitleBold) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color.Black.copy(alpha = s.subtitleBackground / 100f))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("Taille", color = CsColors.TextMuted, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(40 to "Petit", 55 to "Normal", 68 to "Grand", 80 to "Très grand").forEach { (sz, lbl) ->
                                TvFilterPill(lbl, selected = s.subtitleSize == sz, onClick = { TvStore.updateSettings { it.copy(subtitleSize = sz) } })
                            }
                        }
                        Text("Couleur", color = CsColors.TextMuted, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(0xFFFFFFFF to "Blanc", 0xFFFFEB3B to "Jaune", 0xFF80DEEA to "Cyan", 0xFFA5D6A7 to "Vert").forEach { (c, lbl) ->
                                TvFilterPill(lbl, selected = s.subtitleColor == c, onClick = { TvStore.updateSettings { it.copy(subtitleColor = c) } })
                            }
                        }
                        Text("Fond sombre", color = CsColors.TextMuted, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(0 to "Aucun", 45 to "Léger", 80 to "Opaque").forEach { (bg, lbl) ->
                                TvFilterPill(lbl, selected = s.subtitleBackground == bg, onClick = { TvStore.updateSettings { it.copy(subtitleBackground = bg) } })
                            }
                        }
                        SettingsToggleRow("Sous-titres en gras", "Améliore la lisibilité à distance sur téléviseur", s.subtitleBold) { v ->
                            TvStore.updateSettings { it.copy(subtitleBold = v) }
                        }
                    }
                }

                TvSettingsPage.Providers -> {
                    SettingsToggleRow(
                        title = "Afficher les sources adultes (NSFW)",
                        subtitle = "Toujours masqué dans les profils Enfants",
                        checked = s.nsfw,
                        onChange = { v ->
                            TvStore.updateSettings { it.copy(nsfw = v) }
                            TvHomeState.reset()
                        },
                    )
                    val allProviders = TvPluginManager.providers
                    val hidden = TvStore.profile.hiddenProviders
                    SettingsSectionCard(
                        "Fournisseurs actifs pour le profil « ${TvStore.profile.name} »",
                        "Masquez un addon pour ce profil sans le désinstaller pour les autres membres.",
                    ) {
                        if (allProviders.isEmpty()) {
                            Text("Aucun fournisseur chargé.", color = CsColors.TextMuted, fontSize = 13.sp)
                        } else {
                            allProviders.forEach { api ->
                                val visible = api.name !in hidden
                                SettingsToggleRow(api.name, "Langue : ${api.lang.uppercase()}", visible) { show ->
                                    TvStore.updateActiveProfile { p ->
                                        p.copy(hiddenProviders = if (show) p.hiddenProviders - api.name else p.hiddenProviders + api.name)
                                    }
                                    TvHomeState.reset()
                                }
                            }
                        }
                    }
                }

                TvSettingsPage.Layout -> {
                    // Exact 6 PC Themes!
                    SettingsSectionCard("Thème de fond", "Identique aux 6 thèmes de la version PC.") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CsColors.themeChoices.forEach { (id, label) ->
                                TvFilterPill(label, selected = s.theme == id, onClick = { TvStore.updateSettings { it.copy(theme = id) } })
                            }
                        }
                    }
                    // Exact 10 PC Primary Accent Colors!
                    SettingsSectionCard("Couleur d'accentuation") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            CsColors.primaryChoices.forEach { (hex, label) ->
                                val selected = s.primaryColor == hex
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TvFocusBox(
                                        onClick = { TvStore.updateSettings { it.copy(primaryColor = hex) } },
                                        shape = CircleShape,
                                        containerColor = Color(hex),
                                        focusedColor = Color(hex),
                                        borderWidth = 3.dp,
                                        modifier = Modifier.size(46.dp),
                                    ) {
                                        if (selected) Icon(Icons.Default.Check, null, tint = Color.White, modifier = Modifier.size(22.dp))
                                    }
                                    Text(label, fontSize = 11.sp, color = if (selected) Color.White else CsColors.TextMuted)
                                }
                            }
                        }
                    }
                    SettingsToggleRow(
                        title = "Afficher la grande bannière d'accueil (Hero)",
                        subtitle = "Carrousel cinéma plein bord en haut de l'accueil",
                        checked = s.showHero,
                        onChange = { v -> TvStore.updateSettings { it.copy(showHero = v) } },
                    )
                    SettingsToggleRow(
                        title = "Ambient Glow (halo coloré)",
                        subtitle = "Halo immersif derrière le Hero et les fiches détails",
                        checked = s.ambientGlow,
                        onChange = { v -> TvStore.updateSettings { it.copy(ambientGlow = v) } },
                    )
                    SettingsToggleRow(
                        title = "Barre rapide des sources sur l'accueil",
                        subtitle = "Affiche les boutons pour basculer de fournisseur sous la bannière",
                        checked = s.showSourceSwitcher,
                        onChange = { v -> TvStore.updateSettings { it.copy(showSourceSwitcher = v) } },
                    )
                    SettingsToggleRow(
                        title = "Afficher les acteurs et la distribution",
                        subtitle = "Portraits d'acteurs et filmographie cliquable sur les fiches",
                        checked = s.showCast,
                        onChange = { v -> TvStore.updateSettings { it.copy(showCast = v) } },
                    )
                }

                TvSettingsPage.Updates -> {
                    var checking by remember { mutableStateOf(false) }
                    var foundUpdate by remember { mutableStateOf<TvAppUpdate?>(null) }
                    var downloading by remember { mutableStateOf(false) }
                    var dlProgress by remember { mutableFloatStateOf(0f) }
                    var confirmUnverifiedUpdate by remember { mutableStateOf<TvAppUpdate?>(null) }

                    fun startDownload(upd: TvAppUpdate) {
                        downloading = true
                        dlProgress = 0f
                        scope.launch {
                            val res = TvUpdates.downloadAndInstall(context, upd) { dlProgress = it }
                            downloading = false
                            res.onFailure { onToast("Erreur mise à jour : ${it.message}") }
                        }
                    }

                    SettingsSectionCard(
                        "Canal de mise à jour",
                        "Choisissez « Bêta » pour recevoir les pré-versions en avant-première.",
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TvFilterPill("Stable (recommandé)", selected = s.updateChannel != "beta", onClick = {
                                TvStore.updateSettings { it.copy(updateChannel = "stable") }
                            })
                            TvFilterPill("Bêta (pré-versions)", selected = s.updateChannel == "beta", onClick = {
                                TvStore.updateSettings { it.copy(updateChannel = "beta") }
                            })
                        }
                    }

                    SettingsSectionCard(
                        "Mise à jour de MonCloudi TV (actuelle : v${BuildConfig.APP_VERSION})",
                        "Télécharge directement la dernière version officielle Android TV depuis GitHub (vérifiée par SHA-256). Code Downloader permanent : 6457919.",
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            TvButton(if (checking) "Vérification…" else "Vérifier les mises à jour", primary = true, onClick = {
                                if (checking) return@TvButton
                                checking = true
                                scope.launch {
                                    val upd = runCatching { TvUpdates.check(channel = TvStore.settings.updateChannel) }.getOrNull()
                                    checking = false
                                    foundUpdate = upd
                                    if (upd == null) onToast("MonCloudi TV v${BuildConfig.APP_VERSION} est déjà à jour !")
                                    else onToast("Version ${upd.version}${if (upd.isPrerelease) " (Bêta)" else ""} disponible !")
                                }
                            })
                            if (foundUpdate != null && !downloading) {
                                TvButton("Installer v${foundUpdate!!.version}", primary = true, onClick = {
                                    val upd = foundUpdate ?: return@TvButton
                                    // Sans empreinte SHA-256 publiée, on demande une confirmation explicite avant d'installer.
                                    if (upd.sha256.isNullOrBlank()) confirmUnverifiedUpdate = upd else startDownload(upd)
                                })
                            }
                        }
                        if (downloading) {
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { dlProgress },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                                color = CsColors.Primary,
                            )
                            Text("Téléchargement : ${(dlProgress * 100).toInt()} %", color = CsColors.TextMuted, fontSize = 12.sp)
                        }
                    }

                    var lanUrl by remember { mutableStateOf(TvLanSetupServer.webUrl()) }
                    var lanCode by remember { mutableStateOf(TvLanSetupServer.syncCode) }
                    SettingsSectionCard(
                        "Configuration Téléphone (QR LAN) & Code Sync 6 chiffres",
                        "Scannez le QR code avec votre smartphone pour configurer cette TV ou transférer vos paramètres chiffrés AES-GCM.",
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TvButton(if (lanUrl != null) "Arrêter le serveur QR" else "Afficher le QR Code & Code 6 chiffres", primary = lanUrl == null, onClick = {
                                if (lanUrl != null) {
                                    TvLanSetupServer.stop()
                                    lanUrl = null
                                } else {
                                    lanUrl = TvLanSetupServer.start()
                                    lanCode = TvLanSetupServer.syncCode
                                }
                            })
                            if (lanUrl != null) {
                                TvButton("Nouveau code", onClick = { lanCode = TvLanSetupServer.regenerateCode() })
                            }
                        }
                        if (lanUrl != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                                TvQrImage(lanUrl!!, Modifier.size(140.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(lanUrl!!, color = CsColors.Primary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    Text("Code Sync : $lanCode", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 4.sp)
                                }
                            }
                        }
                    }

                    SettingsSectionCard(
                        "Sauvegarde locale",
                        "Sauvegardez ou restaurez vos paramètres, profils, favoris, collections et addons.",
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            TvButton("Sauvegarder maintenant", onClick = {
                                scope.launch {
                                    val f = withContext(Dispatchers.IO) { TvStore.exportBackupFile() }
                                    onToast("Sauvegarde créée : ${f.name}")
                                }
                            })
                            TvButton("Restaurer la sauvegarde", onClick = {
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) { TvStore.importBackupFile() }
                                    onToast(if (ok) "Sauvegarde restaurée !" else "Aucune sauvegarde trouvée")
                                }
                            })
                        }
                    }

                    // Avertissement explicite si l'APK n'a pas d'empreinte SHA-256 publiée.
                    confirmUnverifiedUpdate?.let { upd ->
                        AlertDialog(
                            onDismissRequest = { confirmUnverifiedUpdate = null },
                            title = { Text("Installation sans vérification SHA-256") },
                            text = {
                                Text("Aucune empreinte SHA-256 n'est publiée pour MonCloudi TV v${upd.version}. L'APK sera installé SANS contrôle d'intégrité. Continuer ?")
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    confirmUnverifiedUpdate = null
                                    startDownload(upd)
                                }) { Text("Installer quand même") }
                            },
                            dismissButton = {
                                TextButton(onClick = { confirmUnverifiedUpdate = null }) { Text("Annuler") }
                            },
                        )
                    }
                }

                TvSettingsPage.Accounts -> {
                    var pinInput by remember(s.parentalPin) { mutableStateOf(s.parentalPin.orEmpty()) }
                    var tmdbInput by remember(s.tmdbApiKey) { mutableStateOf(s.tmdbApiKey) }
                    var traktClientId by remember(s.traktAccount?.clientId) { mutableStateOf(s.traktAccount?.clientId.orEmpty()) }
                    var traktClientSecret by remember(s.traktAccount?.clientSecret) { mutableStateOf(s.traktAccount?.clientSecret.orEmpty()) }
                    var simklClientId by remember(s.simklAccount?.clientId) { mutableStateOf(s.simklAccount?.clientId.orEmpty()) }
                    var showTraktPairing by remember { mutableStateOf(false) }
                    var showSimklPairing by remember { mutableStateOf(false) }
                    var syncingTracker by remember { mutableStateOf(false) }

                    SettingsSectionCard("Profils utilisateurs (${s.profiles.size})", "Chaque membre dispose de son avatar, ses favoris, collections et reprises.") {
                        TvButton("Ouvrir « Qui regarde ? »", primary = true, onClick = onOpenProfiles)
                    }

                    // Trakt Tracker (Device-Code OAuth + Scrobbling + Sync Now)
                    val traktAcc = s.traktAccount
                    SettingsSectionCard(
                        "Trakt (Scrobbling & Synchronisation)",
                        if (traktAcc?.connected == true) "Connecté : ${traktAcc.userName ?: "Compte Trakt"} · scrobbling automatique actif"
                        else "Scrobblez automatiquement vos films et séries sur Trakt via un code appareil TV + QR code.",
                    ) {
                        if (traktAcc?.connected == true) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                TvButton(if (syncingTracker) "Synchronisation…" else "Synchroniser maintenant", primary = true, onClick = {
                                    if (syncingTracker) return@TvButton
                                    syncingTracker = true
                                    scope.launch {
                                        runCatching { TvTrackers.syncTraktNow(traktAcc) }
                                            .onSuccess { onToast(it) }
                                            .onFailure { onToast("Trakt : ${it.message}") }
                                        syncingTracker = false
                                    }
                                }) { fg ->
                                    Icon(Icons.Default.Refresh, null, tint = fg, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(5.dp))
                                }
                                TvButton("Déconnecter", onClick = {
                                    TvStore.updateSettings { it.copy(traktAccount = null) }
                                    onToast("Trakt déconnecté")
                                })
                            }
                        } else {
                            OutlinedTextField(traktClientId, { traktClientId = it }, label = { Text("Trakt Client ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(traktClientSecret, { traktClientSecret = it }, label = { Text("Trakt Client Secret") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                            TvButton("Connecter Trakt (QR / Code TV)", primary = true, onClick = {
                                if (traktClientId.isBlank() || traktClientSecret.isBlank()) {
                                    onToast("Saisissez votre Client ID et Client Secret Trakt")
                                } else {
                                    showTraktPairing = true
                                }
                            }) { fg ->
                                Icon(Icons.Default.QrCode2, null, tint = fg, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                        }
                    }

                    // Simkl Tracker (PIN OAuth + Scrobbling + Sync Now)
                    val simklAcc = s.simklAccount
                    SettingsSectionCard(
                        "Simkl (Films, Séries & Animés)",
                        if (simklAcc?.connected == true) "Connecté : ${simklAcc.userName ?: "Compte Simkl"} · scrobbling automatique actif"
                        else "Connectez Simkl par code PIN + QR code pour synchroniser votre suivi.",
                    ) {
                        if (simklAcc?.connected == true) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                TvButton(if (syncingTracker) "Synchronisation…" else "Synchroniser maintenant", primary = true, onClick = {
                                    if (syncingTracker) return@TvButton
                                    syncingTracker = true
                                    scope.launch {
                                        runCatching { TvTrackers.syncSimklNow(simklAcc) }
                                            .onSuccess { onToast(it) }
                                            .onFailure { onToast("Simkl : ${it.message}") }
                                        syncingTracker = false
                                    }
                                }) { fg ->
                                    Icon(Icons.Default.Refresh, null, tint = fg, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(5.dp))
                                }
                                TvButton("Déconnecter", onClick = {
                                    TvStore.updateSettings { it.copy(simklAccount = null) }
                                    onToast("Simkl déconnecté")
                                })
                            }
                        } else {
                            OutlinedTextField(simklClientId, { simklClientId = it }, label = { Text("Simkl Client ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            TvButton("Connecter Simkl (QR / Code PIN)", primary = true, onClick = {
                                if (simklClientId.isBlank()) onToast("Saisissez votre Client ID Simkl")
                                else showSimklPairing = true
                            }) { fg ->
                                Icon(Icons.Default.QrCode2, null, tint = fg, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                        }
                    }

                    if (showTraktPairing) {
                        TvTrackerDeviceCodeDialog(
                            providerTitle = "Connexion Trakt",
                            startAuth = { TvTrackers.startTraktDeviceAuth(traktClientId) },
                            pollAuth = { code -> TvTrackers.pollTraktDeviceToken(traktClientId, traktClientSecret, code.deviceCode) },
                            onConnected = { acc ->
                                TvStore.updateSettings { it.copy(traktAccount = acc) }
                                showTraktPairing = false
                                onToast("Trakt connecté (${acc.userName ?: "OK"})")
                            },
                            onDismiss = { showTraktPairing = false },
                        )
                    }

                    if (showSimklPairing) {
                        TvTrackerDeviceCodeDialog(
                            providerTitle = "Connexion Simkl",
                            startAuth = { TvTrackers.startSimklPinAuth(simklClientId) },
                            pollAuth = { code -> TvTrackers.pollSimklPinToken(simklClientId, code.userCode) },
                            onConnected = { acc ->
                                TvStore.updateSettings { it.copy(simklAccount = acc) }
                                showSimklPairing = false
                                onToast("Simkl connecté (${acc.userName ?: "OK"})")
                            },
                            onDismiss = { showSimklPairing = false },
                        )
                    }
                    val stAcc = s.stremioAccount
                    SettingsSectionCard(
                        "Compte Stremio",
                        if (stAcc?.connected == true) "Connecté : ${stAcc.email} · ${s.stremioAddons.count { it.fromAccount }} addon(s) synchronisé(s)"
                        else "Connectez votre compte Stremio dans l'onglet Addons → Stremio (par QR code ou e-mail) pour synchroniser vos addons automatiquement.",
                    ) {
                        if (stAcc?.connected == true) {
                            TvButton("Synchroniser les addons maintenant", primary = true, onClick = {
                                scope.launch {
                                    runCatching { com.moncloudi.tv.providers.TvStremioAccountClient.syncAccount(stAcc) }
                                        .onSuccess { TvHomeState.reset(); onToast("${it.totalRemote} addon(s) Stremio synchronisé(s)") }
                                        .onFailure { onToast("Erreur : ${it.message}") }
                                }
                            })
                        }
                    }
                    SettingsToggleRow(
                        title = "Demander le profil au démarrage",
                        subtitle = "Affiche l'écran « Qui regarde ? » quand plusieurs profils existent",
                        checked = s.askProfileAtStartup,
                        onChange = { v -> TvStore.updateSettings { it.copy(askProfileAtStartup = v) } },
                    )
                    SettingsSectionCard("Code PIN parental", "Demandé pour quitter un profil Enfant ou ouvrir les Paramètres depuis un profil Enfant.") {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = pinInput,
                                onValueChange = { pinInput = it.filter(Char::isDigit).take(6) },
                                placeholder = { Text("4 chiffres (vide = désactivé)") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.weight(1f),
                            )
                            TvButton("Enregistrer", primary = true, onClick = {
                                TvStore.updateSettings { it.copy(parentalPin = pinInput.trim().ifBlank { null }) }
                                onToast(if (pinInput.isBlank()) "Code parental désactivé" else "Code parental enregistré")
                            })
                        }
                    }
                    SettingsSectionCard(
                        "Clé API TMDB (facultative)",
                        "Les fiches, photos d'acteurs et titres similaires fonctionnent déjà sans clé TMDB.",
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(tmdbInput, { tmdbInput = it }, singleLine = true, placeholder = { Text("Optionnel") }, modifier = Modifier.weight(1f))
                            TvButton("Enregistrer", primary = true, onClick = {
                                TvStore.updateSettings { it.copy(tmdbApiKey = tmdbInput.trim()) }
                                TvEnrichment.clear()
                                onToast("Clé TMDB enregistrée")
                            })
                        }
                    }
                }

                TvSettingsPage.Addons -> Unit
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    subtitle: String? = null,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CsColors.Surface)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White)
        if (!subtitle.isNullOrBlank()) {
            Text(subtitle, color = CsColors.TextMuted, fontSize = 13.sp)
        }
        content()
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    TvFocusBox(
        onClick = { onChange(!checked) },
        shape = RoundedCornerShape(12.dp),
        containerColor = CsColors.Surface,
        focusedColor = CsColors.SurfaceHigh,
        focusScale = 1.015f,
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f).padding(end = 16.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White)
                Text(subtitle, color = CsColors.TextMuted, fontSize = 12.sp)
            }
            Switch(checked = checked, onCheckedChange = onChange)
        }
    }
}

@Composable
private fun TvTrackerDeviceCodeDialog(
    providerTitle: String,
    startAuth: suspend () -> TrackerDeviceCode,
    pollAuth: suspend (TrackerDeviceCode) -> TvTrackerAccount?,
    onConnected: (TvTrackerAccount) -> Unit,
    onDismiss: () -> Unit,
) {
    var codeSession by remember { mutableStateOf<TrackerDeviceCode?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        try {
            val started = startAuth()
            codeSession = started
            val deadline = System.currentTimeMillis() + started.expiresInSec * 1000L
            while (System.currentTimeMillis() < deadline) {
                delay(started.intervalSec * 1000L)
                val acc = pollAuth(started)
                if (acc != null) {
                    onConnected(acc)
                    return@LaunchedEffect
                }
            }
            error = "Code expiré — réessayez."
        } catch (t: Throwable) {
            error = t.message ?: "Erreur d'authentification"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(providerTitle) },
        text = {
            Column(
                Modifier.width(460.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val sess = codeSession
                when {
                    error != null -> Text(error!!, color = CsColors.Error, fontSize = 14.sp)
                    sess == null -> {
                        CircularProgressIndicator(Modifier.size(30.dp))
                        Text("Génération du code d'activation…", color = CsColors.TextMuted, fontSize = 13.sp)
                    }
                    else -> {
                        Text("Scannez ce QR code ou ouvrez ${sess.verificationUrl} et saisissez :", color = CsColors.TextMuted, fontSize = 13.sp)
                        TvQrImage(sess.verificationUrl, Modifier.size(180.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(10.dp)).background(CsColors.SurfaceHigh)
                                .padding(horizontal = 24.dp, vertical = 8.dp),
                        ) {
                            Text(sess.userCode, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 6.sp, color = Color.White)
                        }
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}
