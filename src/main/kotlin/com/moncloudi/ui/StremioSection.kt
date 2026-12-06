package com.moncloudi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moncloudi.core.Store
import com.moncloudi.core.StremioAddonEntry
import com.moncloudi.providers.BuiltinProviders
import com.moncloudi.providers.StremioAccountClient
import com.moncloudi.providers.StremioAddon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private val StremioPurple = Color(0xFF7B61FF)

/** Stremio account sync card + manual manifest URL addons list. */
@Composable
fun StremioAddonsSection() {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val addons = Store.settings.stremioAddons
    val account = Store.settings.stremioAccount
    var url by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showEmailLogin by remember { mutableStateOf(false) }
    var showQrLogin by remember { mutableStateOf(false) }
    var showLogoutConfirm by remember { mutableStateOf(false) }

    fun save(list: List<StremioAddonEntry>) {
        Store.updateSettings { it.copy(stremioAddons = list) }
        busy = true
        scope.launch {
            BuiltinProviders.sync()
            HomeState.loadedFor = null
            busy = false
        }
    }

    fun add(manifestUrl: String) {
        busy = true
        scope.launch {
            try {
                val addon = withContext(Dispatchers.IO) { StremioAddon.fetch(manifestUrl) }
                val latest = Store.settings.stremioAddons
                if (latest.none { it.manifestUrl.equals(addon.manifestUrl, ignoreCase = true) }) {
                    save(latest + StremioAddonEntry(addon.manifestUrl, addon.name))
                    nav.toast("Addon « ${addon.name} » ajouté")
                } else {
                    busy = false
                    nav.toast("Addon « ${addon.name} » déjà installé")
                }
                url = ""
            } catch (t: Throwable) {
                nav.toast("Addon invalide : ${t.message}")
                busy = false
            }
        }
    }

    fun syncAccountNow() {
        val current = Store.settings.stremioAccount ?: return
        if (busy) return
        busy = true
        scope.launch {
            try {
                val res = StremioAccountClient.syncAccount(current)
                HomeState.loadedFor = null
                nav.toast("Compte Stremio synchronisé : ${res.totalRemote} addon(s)")
            } catch (t: Throwable) {
                nav.toast("Échec de la synchronisation : ${t.message}")
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.padding(horizontal = 24.dp)) {
        // --- Stremio Account Synchronization Card ---
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CsColors.Surface)
                .border(1.dp, StremioPurple.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(StremioPurple.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Extension, null, tint = StremioPurple, modifier = Modifier.size(20.dp))
                }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Compte Stremio", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        if (account?.connected == true) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(CsColors.Good.copy(alpha = 0.18f))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text("Connecté", color = CsColors.Good, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    if (account?.connected == true) {
                        val syncedCount = addons.count { it.fromAccount }
                        val lastSync = if (account.lastSyncAt > 0) {
                            " · dernière synchro : ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(account.lastSyncAt))}"
                        } else ""
                        Text(
                            "${account.email} · $syncedCount addon(s) synchronisé(s)$lastSync",
                            color = CsColors.TextMuted,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Text(
                            "Connectez votre compte Stremio pour importer et synchroniser automatiquement tous vos addons (catalogues, flux et sous-titres).",
                            color = CsColors.TextMuted,
                            fontSize = 13.sp,
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (account?.connected == true) {
                    Button(enabled = !busy, onClick = ::syncAccountNow) {
                        Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Synchroniser maintenant")
                    }
                    OutlinedButton(enabled = !busy, onClick = { showLogoutConfirm = true }) {
                        Text("Déconnecter")
                    }
                } else {
                    Button(enabled = !busy, onClick = { showEmailLogin = true }) {
                        Text("Connexion par e-mail")
                    }
                    FilledTonalButton(enabled = !busy, onClick = { showQrLogin = true }) {
                        Text("Connexion rapide (QR / Code)")
                    }
                }
                if (busy) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        // --- Manual Addon URL Input ---
        Text(
            "Ajouter un addon Stremio manuellement (lien manifest.json ou stremio://…). Les flux torrent passent par le moteur torrent intégré.",
            color = CsColors.TextMuted, fontSize = 13.sp,
        )
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                url,
                { url = it },
                singleLine = true,
                placeholder = { Text("https://…/manifest.json ou stremio://…") },
                modifier = Modifier.weight(1f).onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter) && url.isNotBlank() && !busy) {
                        add(url)
                        true
                    } else false
                },
            )
            Spacer(Modifier.width(12.dp))
            Button(enabled = url.isNotBlank() && !busy, onClick = { add(url) }) { Text("Ajouter") }
        }

        Spacer(Modifier.height(14.dp))

        addons.forEach { entry ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(CsColors.Surface).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(AppIcons.Extension, null, tint = StremioPurple)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(entry.name.ifBlank { entry.manifestUrl }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (entry.fromAccount) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(StremioPurple.copy(alpha = 0.18f))
                                    .padding(horizontal = 7.dp, vertical = 1.dp),
                            ) {
                                Text("Synchronisé", color = StremioPurple, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    Text(entry.manifestUrl, color = CsColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Switch(entry.enabled, { v -> save(addons.map { if (it == entry) it.copy(enabled = v) else it }) })
                IconButton(onClick = { save(addons - entry) }) { Icon(Icons.Default.Delete, "Supprimer") }
            }
        }
    }

    if (showEmailLogin) {
        StremioEmailLoginDialog(
            onDismiss = { showEmailLogin = false },
            onSynced = { email, count ->
                showEmailLogin = false
                HomeState.loadedFor = null
                nav.toast("Connecté à $email · $count addon(s) synchronisé(s)")
            },
        )
    }

    if (showQrLogin) {
        StremioQrLoginDialog(
            onDismiss = { showQrLogin = false },
            onSynced = { email, count ->
                showQrLogin = false
                HomeState.loadedFor = null
                nav.toast("Connecté à $email · $count addon(s) synchronisé(s)")
            },
        )
    }

    if (showLogoutConfirm) {
        var removeSynced by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            title = { Text("Déconnecter le compte Stremio") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Vous allez vous déconnecter de ${account?.email ?: "votre compte Stremio"}.",
                        color = CsColors.TextMuted,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = removeSynced, onCheckedChange = { removeSynced = it })
                        Text("Supprimer aussi les addons synchronisés de ce compte", fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    showLogoutConfirm = false
                    busy = true
                    scope.launch {
                        StremioAccountClient.logout(removeSyncedAddons = removeSynced)
                        HomeState.loadedFor = null
                        busy = false
                        nav.toast("Compte Stremio déconnecté")
                    }
                }) { Text("Déconnecter") }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) { Text("Annuler") }
            },
        )
    }
}

@Composable
private fun StremioEmailLoginDialog(
    onDismiss: () -> Unit,
    onSynced: (email: String, count: Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit() {
        if (loading || email.isBlank() || password.isBlank()) return
        loading = true
        error = null
        scope.launch {
            try {
                val acc = StremioAccountClient.login(email, password)
                val res = StremioAccountClient.syncAccount(acc)
                onSynced(acc.email, res.totalRemote)
            } catch (t: Throwable) {
                error = t.message ?: "Connexion impossible"
                loading = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!loading) onDismiss() },
        title = { Text("Connexion au compte Stremio") },
        text = {
            Column(Modifier.width(420.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Votre mot de passe n'est jamais enregistré : seul le jeton de session Stremio est conservé pour synchroniser vos addons.",
                    color = CsColors.TextMuted,
                    fontSize = 13.sp,
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it; error = null },
                    label = { Text("Adresse e-mail Stremio") },
                    singleLine = true,
                    enabled = !loading,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    label = { Text("Mot de passe") },
                    singleLine = true,
                    enabled = !loading,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)) {
                            submit()
                            true
                        } else false
                    },
                )
                if (error != null) {
                    Text(error!!, color = CsColors.Error, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            Button(enabled = !loading && email.isNotBlank() && password.isNotBlank(), onClick = ::submit) {
                if (loading) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (loading) "Synchronisation…" else "Se connecter & synchroniser")
            }
        },
        dismissButton = {
            TextButton(enabled = !loading, onClick = onDismiss) { Text("Annuler") }
        },
    )
}

@Composable
private fun StremioQrLoginDialog(
    onDismiss: () -> Unit,
    onSynced: (email: String, count: Int) -> Unit,
) {
    var session by remember { mutableStateOf<StremioAccountClient.LinkSession?>(null) }
    var status by remember { mutableStateOf("Génération du code Stremio…") }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(attempt) {
        session = null
        error = null
        status = "Génération du code Stremio…"
        try {
            val created = StremioAccountClient.createLinkCode()
            session = created
            status = "En attente de validation sur link.stremio.com…"
            repeat(75) { // ~5 minutes polling
                delay(4000)
                val authKey = StremioAccountClient.pollLinkCode(created.code)
                if (authKey != null) {
                    status = "Connexion confirmée ! Synchronisation des addons…"
                    val acc = StremioAccountClient.fetchUser(authKey)
                    val res = StremioAccountClient.syncAccount(acc)
                    onSynced(acc.email, res.totalRemote)
                    return@LaunchedEffect
                }
            }
            error = "Le code a expiré. Cliquez sur « Nouveau code »."
        } catch (t: Throwable) {
            error = t.message ?: "Impossible de contacter link.stremio.com"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connexion rapide Stremio") },
        text = {
            Column(
                Modifier.width(420.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val s = session
                if (error != null) {
                    Text(error!!, color = CsColors.Error, fontSize = 14.sp)
                    OutlinedButton(onClick = { attempt++ }) { Text("Nouveau code") }
                } else if (s == null) {
                    CircularProgressIndicator(Modifier.size(32.dp))
                    Text(status, color = CsColors.TextMuted, fontSize = 13.sp)
                } else {
                    Text(
                        "1. Scannez ce QR code avec votre téléphone ou ouvrez l'adresse ci-dessous.\n2. Connectez-vous à votre compte Stremio puis validez.",
                        color = CsColors.TextMuted,
                        fontSize = 13.sp,
                    )
                    QrImage(s.link, Modifier.size(210.dp))
                    SelectionContainer {
                        Text(s.link, fontWeight = FontWeight.SemiBold, color = StremioPurple, fontSize = 14.sp)
                    }
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(CsColors.SurfaceHigh)
                            .padding(horizontal = 24.dp, vertical = 10.dp),
                    ) {
                        Text(s.code, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 8.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(StremioPurple))
                        Text(status, color = CsColors.TextMuted, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Fermer") }
        },
    )
}
