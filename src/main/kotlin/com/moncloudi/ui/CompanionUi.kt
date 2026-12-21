package com.moncloudi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moncloudi.core.Store
import com.moncloudi.sync.CompanionClient
import com.moncloudi.sync.CompanionServer
import com.moncloudi.sync.HealthMonitor
import com.moncloudi.sync.WatchParty
import kotlinx.coroutines.launch

/** "MonCloudi Sync & Pont PC": LAN sync, .cs3/torrent bridge for TVs, watch party, health. */
@Composable
fun CompanionItem() {
    val s = Store.settings
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var showPairing by remember { mutableStateOf(false) }
    var showPeer by remember { mutableStateOf(false) }
    var showWatchParty by remember { mutableStateOf(false) }
    var showHealth by remember { mutableStateOf(false) }

    SettingsSwitch(
        "MonCloudi Sync & Pont PC (réseau local)",
        if (s.companionEnabled) "Actif · sync entre ordinateurs, pont .cs3/torrents pour les TV, watch party"
        else "Partage bibliothèque et sources avec vos autres écrans (même Wi-Fi)",
        s.companionEnabled,
    ) { v ->
        Store.updateSettings { it.copy(companionEnabled = v) }
        CompanionServer.applySettings()
        if (v) showPairing = true
    }
    if (s.companionEnabled) {
        SettingsItem("Code QR d'appairage et adresse du pont", CompanionServer.address()) { showPairing = true }
        SettingsItem(
            "Ordinateur à synchroniser",
            s.companionPeerUrl.ifBlank { "Aucun — cliquez pour scanner ou saisir l'autre PC" },
        ) { showPeer = true }
        SettingsItem("Watch Party (même film au même moment)", watchPartySubtitle()) { showWatchParty = true }
        SettingsItem("Synchroniser maintenant", null) {
            scope.launch {
                val status = runCatching {
                    CompanionClient.syncWith(s.companionPeerUrl, s.companionPeerToken)
                }.getOrElse { it.message ?: "Échec de la synchronisation" }
                nav.toast(status)
            }
        }
        SettingsItem("État du système", "Serveurs, IPTV, pont, cache") { showHealth = true }
    }
    if (showPairing) CompanionPairingDialog { showPairing = false }
    if (showPeer) PeerDialog { showPeer = false }
    if (showWatchParty) WatchPartyDialog { showWatchParty = false }
    if (showHealth) HealthDialog { showHealth = false }
}

private fun watchPartySubtitle(): String = when {
    WatchParty.hosting != null -> "Héberge le salon « ${WatchParty.hosting} »"
    WatchParty.joining != null -> "Rejoint le salon « ${WatchParty.joining} »"
    else -> "Hébergez ou rejoignez un salon"
}

@Composable
fun CompanionPairingDialog(onDismiss: () -> Unit) {
    if (!CompanionServer.running) CompanionServer.start()
    val address = CompanionServer.address()
    val uri = CompanionServer.pairingUri()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Appairer un autre écran") },
        text = {
            Column(
                Modifier.width(420.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (address == null || uri == null) {
                    Text("Aucun réseau local trouvé : connectez l'ordinateur au Wi-Fi ou au réseau de la box.", color = CsColors.TextMuted)
                } else {
                    Text("Sur l'autre ordinateur : Paramètres → Général → MonCloudi Sync & Pont PC, puis scannez ce code (ou saisissez l'adresse et le jeton) :", color = CsColors.TextMuted, fontSize = 14.sp)
                    QrImage(uri, Modifier.size(240.dp))
                    SelectionContainer { Text(address, fontWeight = FontWeight.SemiBold) }
                    SelectionContainer { Text(Store.settings.companionToken, fontSize = 12.sp, color = CsColors.TextMuted) }
                    Text(
                        "Le jeton ne quitte jamais le réseau local et n'apparaît dans aucun journal. Windows peut demander d'autoriser MonCloudi : acceptez pour les réseaux privés.",
                        color = CsColors.TextMuted, fontSize = 12.sp,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}

@Composable
private fun PeerDialog(onDismiss: () -> Unit) {
    val s = Store.settings
    var url by remember { mutableStateOf(s.companionPeerUrl) }
    var token by remember { mutableStateOf(s.companionPeerToken) }
    var pasted by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ordinateur à synchroniser") },
        text = {
            Column(Modifier.width(460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sur l'autre PC, ouvrez le code QR d'appairage et scannez-le avec l'appareil photo, ou copiez l'URI qu'il contient :", color = CsColors.TextMuted, fontSize = 13.sp)
                androidx.compose.material3.OutlinedTextField(
                    pasted, { pasted = it }, singleLine = true,
                    label = { Text("URI d'appairage (moncloudi://…)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(onClick = {
                    CompanionClient.parsePairing(pasted.trim())?.let { (parsedUrl, parsedToken) ->
                        url = parsedUrl
                        token = parsedToken
                    }
                }) { Text("Remplir depuis l'URI") }
                androidx.compose.material3.OutlinedTextField(
                    url, { url = it }, singleLine = true,
                    label = { Text("Adresse (http://192.168.x.x:8787)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                androidx.compose.material3.OutlinedTextField(
                    token, { token = it }, singleLine = true,
                    label = { Text("Jeton de l'autre ordinateur") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                Store.updateSettings { it.copy(companionPeerUrl = url.trim().trimEnd('/'), companionPeerToken = token.trim()) }
                onDismiss()
            }) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

@Composable
private fun WatchPartyDialog(onDismiss: () -> Unit) {
    val s = Store.settings
    var room by remember { mutableStateOf("salon") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Watch Party") },
        text = {
            Column(Modifier.width(460.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Les deux ordinateurs doivent avoir le même titre en lecture. L'hôte publie sa position ; l'invité corrige la sienne (seek, pause) quand l'écart dépasse 1,5 s.",
                    color = CsColors.TextMuted, fontSize = 13.sp,
                )
                androidx.compose.material3.OutlinedTextField(
                    room, { room = it }, singleLine = true,
                    label = { Text("Nom du salon") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Hôte : ce PC publie sa lecture. Invité : ce PC suit le salon de l'autre PC (configuré dans « Ordinateur à synchroniser »).", color = CsColors.TextMuted, fontSize = 12.sp)
                Text(
                    when {
                        WatchParty.hosting != null -> "Héberge actuellement « ${WatchParty.hosting} »"
                        WatchParty.joining != null -> "Suit actuellement « ${WatchParty.joining} »"
                        else -> "Aucun salon actif"
                    },
                    fontWeight = FontWeight.SemiBold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        if (!CompanionServer.running) CompanionServer.start()
                        WatchParty.host(room.trim().ifBlank { "salon" })
                    }) { Text("Héberger ici") }
                    OutlinedButton(onClick = {
                        WatchParty.join(s.companionPeerUrl, s.companionPeerToken, room.trim().ifBlank { "salon" })
                    }) { Text("Rejoindre") }
                    OutlinedButton(onClick = { WatchParty.stopAll() }) { Text("Arrêter") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}

@Composable
private fun HealthDialog(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<HealthMonitor.Item>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    suspend fun refresh() {
        loading = true
        items = runCatching { HealthMonitor.check() }.getOrDefault(emptyList())
        loading = false
    }
    LaunchedEffect(Unit) { refresh() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("État du système") },
        text = {
            Column(Modifier.width(480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (loading && items.isEmpty()) Text("Vérification en cours…", color = CsColors.TextMuted)
                items.forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        androidx.compose.foundation.layout.Box(
                            Modifier.size(10.dp).clip(CircleShape)
                                .background(if (item.ok) Color(0xFF4CAF50) else Color(0xFFE5484D)),
                        )
                        Column {
                            Text(item.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(item.detail, color = CsColors.TextMuted, fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { scope.launch { refresh() } }) { Text("Revérifier") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}
