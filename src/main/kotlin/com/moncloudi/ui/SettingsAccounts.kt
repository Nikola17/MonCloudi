package com.moncloudi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moncloudi.core.Backup
import com.moncloudi.core.IptvAccount
import com.moncloudi.core.IptvType
import com.moncloudi.core.MediaServerAccount
import com.moncloudi.core.MediaServerKind
import com.moncloudi.core.Profile
import com.moncloudi.core.Store
import com.moncloudi.core.Updates
import com.moncloudi.plugins.PluginManager
import com.moncloudi.providers.BuiltinProviders
import com.moncloudi.providers.IptvProvider
import com.moncloudi.providers.JellyfinClient
import com.moncloudi.providers.PlexClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

@Composable
fun UpdateSettings() {
    val s = Store.settings
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var update by remember { mutableStateOf<Updates.Release?>(null) }
    var availableRelease by remember { mutableStateOf<Updates.Release?>(null) }
    var checking by remember { mutableStateOf(false) }
    var checkMessage by remember { mutableStateOf<String?>(null) }
    var checkIsError by remember { mutableStateOf(false) }
    var logs by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf(false) }
    var androidImport by remember { mutableStateOf<com.moncloudi.core.AndroidImport.Imported?>(null) }

    fun runUpdateCheck() {
        if (checking) return
        checking = true
        checkMessage = "Vérification sur GitHub…"
        checkIsError = false
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { Updates.checkStatus(APP_VERSION) } }
            checking = false
            result.onFailure { err ->
                val msg = "Impossible de vérifier : ${err.message ?: err.javaClass.simpleName}"
                checkMessage = msg
                checkIsError = true
                nav.toast(msg)
            }.onSuccess { status ->
                val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
                if (status.update == null) {
                    availableRelease = null
                    checkMessage = "✓ MonCloudi $APP_VERSION est à jour (dernière version : v${status.latestVersion} · $time)"
                    checkIsError = false
                    nav.toast("MonCloudi $APP_VERSION est à jour")
                } else {
                    availableRelease = status.update
                    checkMessage = "Nouvelle version v${status.update.version} disponible !"
                    checkIsError = false
                    update = status.update
                }
            }
        }
    }

    SettingsCategory("Mises à jour de l'application")
    SettingsItem(
        title = "Vérifier les mises à jour",
        subtitle = buildString {
            append("Version installée : v$APP_VERSION")
            checkMessage?.let { append("  ·  ").append(it) }
        },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (checking) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else if (availableRelease != null) {
                    Button(onClick = { update = availableRelease }) {
                        Text("Installer v${availableRelease!!.version}")
                    }
                } else {
                    OutlinedButton(onClick = ::runUpdateCheck) { Text("Vérifier") }
                }
            }
        },
        onClick = ::runUpdateCheck,
    )
    if (checkIsError && checkMessage != null) {
        Text(
            checkMessage!!,
            color = CsColors.Error,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
    SettingsSwitch("Afficher les mises à jour de l'application", "Vérifie au démarrage", s.checkAppUpdates) { v ->
        Store.updateSettings { it.copy(checkAppUpdates = v) }
    }
    SettingsChoice(
        "Canal de mise à jour",
        listOf(
            "stable" to "Stable (recommandé)",
            "beta" to "Bêta (inclut les pré-versions)",
        ),
        s.updateChannel,
    ) { v -> Store.updateSettings { it.copy(updateChannel = v) } }

    SettingsCategory("Sauvegarde")
    SettingsItem("Sauvegarder les données", "Paramètres, profils, favoris, historique, comptes" +
        if (s.lastBackup > 0) " · dernière : ${DateFormat.getDateTimeInstance().format(Date(s.lastBackup))}" else "") {
        scope.launch {
            val file = runCatching { withContext(Dispatchers.IO) { Backup.create() } }.getOrElse {
                nav.toast("Échec : ${it.message}"); return@launch
            }
            nav.toast("Sauvegardé dans ${file.path}")
        }
    }
    SettingsChoice("Fréquence de sauvegarde", listOf(0 to "Désactivée", 1 to "Tous les jours", 7 to "Toutes les semaines"), s.backupFrequencyDays) { v ->
        Store.updateSettings { it.copy(backupFrequencyDays = v) }
    }
    SettingsItem("Importer depuis CloudStream (Android)", "Bibliothèque, favoris, titres en cours et dépôts d'une sauvegarde du téléphone (.json)") {
        val chooser = JFileChooser().apply { fileFilter = FileNameExtensionFilter("Sauvegarde CloudStream (.json)", "json") }
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            scope.launch {
                val imported = runCatching { withContext(Dispatchers.IO) { com.moncloudi.core.AndroidImport.read(chooser.selectedFile) } }
                    .getOrElse { nav.toast("Échec : ${it.message}"); return@launch }
                if (imported.isEmpty) {
                    nav.toast("Rien à importer dans ce fichier")
                } else {
                    androidImport = imported
                }
            }
        }
    }
    SettingsItem("Restaurer une sauvegarde", "Remplace les données actuelles") {
        val chooser = JFileChooser(Backup.folder).apply { fileFilter = FileNameExtensionFilter("Sauvegarde MonCloudi (.zip)", "zip") }
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        Backup.restore(chooser.selectedFile)
                        PluginManager.restoreMissing()
                        BuiltinProviders.sync()
                    }
                }.onSuccess { nav.toast("Sauvegarde restaurée") }.onFailure { nav.toast("Échec : ${it.message}") }
            }
        }
    }
    SettingsItem("Dossier des sauvegardes", Backup.folder.path) {
        val chooser = JFileChooser().apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY }
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            Store.updateSettings { it.copy(backupDir = chooser.selectedFile.absolutePath) }
        }
    }

    SettingsCategory("Extensions")
    SettingsSwitch("Mises à jour automatiques des extensions", null, s.autoUpdatePlugins) { v -> Store.updateSettings { it.copy(autoUpdatePlugins = v) } }
    SettingsItem("Mettre à jour les extensions") {
        scope.launch {
            val count = PluginManager.updateAll()
            nav.toast(if (count == 0) "Tout est à jour" else "$count extension(s) mise(s) à jour")
        }
    }

    SettingsCategory("Actions")
    SettingsItem("Afficher les journaux", "Utile pour signaler un problème") { logs = true }
    SettingsItem("Signaler un problème", "Ouvre un signalement GitHub avec le système et la fin du journal (sans mots de passe ni clés)") { report = true }
    SettingsItem("Refaire la configuration initiale") { Store.updateSettings { it.copy(firstLaunchDone = false) } }

    update?.let { release -> UpdateDialog(release) { update = null } }
    if (logs) LogViewerDialog { logs = false }
    if (report) ReportDialog { report = false }
    androidImport?.let { imported ->
        AlertDialog(
            onDismissRequest = { androidImport = null },
            title = { Text("Importer depuis CloudStream (Android)") },
            text = { Text(I18n.tr("À ajouter au profil actuel : {}.").replace("{}", imported.summary())) },
            confirmButton = {
                Button(onClick = {
                    com.moncloudi.core.AndroidImport.apply(imported)
                    androidImport = null
                    nav.toast(if (imported.repositories.isNotEmpty()) "Importé. Installez les extensions des dépôts ajoutés dans Extensions." else "Importé")
                }) { Text("Importer") }
            },
            dismissButton = { TextButton(onClick = { androidImport = null }) { Text("Annuler") } },
        )
    }
}

@Composable
fun AccountSettings() {
    val s = Store.settings
    val nav = LocalNavigator.current
    var pinDialog by remember { mutableStateOf(false) }
    SettingsCategory("Comptes")
    SettingsItem("Profils", s.profiles.joinToString(", ") { it.name }) { nav.push(Route.Settings(SettingsPage.Profiles)) }
    SettingsSwitch("Choisir le profil au démarrage", "Affiche « Qui regarde ? » quand il y a plusieurs profils", s.askProfileAtStartup) { v ->
        Store.updateSettings { it.copy(askProfileAtStartup = v) }
    }
    SettingsItem(
        "Addons (CloudStream, Stremio, IPTV)",
        "${s.installedPlugins.size} CloudStream · ${s.stremioAddons.size} Stremio · ${s.iptvAccounts.size} IPTV",
    ) { nav.select(Tab.Addons) }
    SettingsItem(
        "Compte Stremio",
        s.stremioAccount?.takeIf { it.connected }?.let { "Connecté : ${it.email} · ${s.stremioAddons.count { a -> a.fromAccount }} addon(s) synchronisé(s)" }
            ?: "Connecter un compte Stremio pour synchroniser automatiquement vos addons",
    ) { nav.select(Tab.Addons) }
    SettingsItem(
        "Suivi et synchronisation",
        com.moncloudi.sync.Trackers.connected().joinToString(", ") { it.name }.ifBlank { "AniList, MyAnimeList, Simkl, Trakt, synchronisation entre PC" } +
            if (s.syncDir != null) " · dossier partagé" else "",
    ) { nav.push(Route.Settings(SettingsPage.Tracking)) }

    SettingsCategory("Sécurité")
    SettingsItem(
        "Verrouiller l'application",
        if (s.appPin != null) "Code demandé au démarrage" else "Désactivé",
    ) { pinDialog = true }
    if (pinDialog) {
        PinSetupDialog(
            current = s.appPin,
            onDismiss = { pinDialog = false },
            onSave = { pin -> Store.updateSettings { it.copy(appPin = pin) }; pinDialog = false },
        )
    }
    var parentalDialog by remember { mutableStateOf(false) }
    SettingsItem(
        "Code parental",
        if (s.parentalPin != null) "Demandé pour quitter un profil enfant et ouvrir ses paramètres"
        else "Pas encore défini (il se règle en créant un profil enfant)",
    ) { parentalDialog = true }
    if (parentalDialog) {
        PinSetupDialog(
            current = s.parentalPin,
            onDismiss = { parentalDialog = false },
            onSave = { pin -> Store.updateSettings { it.copy(parentalPin = pin) }; parentalDialog = false },
        )
    }
}

@Composable
private fun PinSetupDialog(current: String?, onDismiss: () -> Unit, onSave: (String?) -> Unit) {
    var pin by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Code de verrouillage") },
        text = {
            OutlinedTextField(
                pin, { pin = it.filter(Char::isDigit).take(8) }, label = { Text("Nouveau code (4 à 8 chiffres)") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            )
        },
        confirmButton = { TextButton(enabled = pin.length >= 4, onClick = { onSave(pin) }) { Text("Enregistrer") } },
        dismissButton = {
            Row {
                if (current != null) TextButton(onClick = { onSave(null) }) { Text("Désactiver") }
                TextButton(onClick = onDismiss) { Text("Annuler") }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileSettings() {
    val s = Store.settings
    val nav = LocalNavigator.current
    var editing by remember { mutableStateOf<Profile?>(null) }
    var editingIsNew by remember { mutableStateOf(false) }
    var unlocking by remember { mutableStateOf<Profile?>(null) }
    SettingsCategory("Profils")
    Text(
        "Chaque profil dispose de son propre compte comme sur Netflix : favoris, historique, reprises, statistiques et recommandations indépendants.",
        color = CsColors.TextMuted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
    )
    SettingsSwitch("Choisir le profil au démarrage", "Affiche l'écran « Qui regarde ? » dès qu'il y a plusieurs profils", s.askProfileAtStartup) { v ->
        Store.updateSettings { it.copy(askProfileAtStartup = v) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.padding(8.dp)) {
        s.profiles.forEach { profile ->
            val isActive = profile.id == s.currentProfile
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(134.dp)) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(percent = 18))
                        .border(3.dp, if (isActive) Color.White else Color.White.copy(alpha = 0.08f), RoundedCornerShape(percent = 18))
                        .clickable {
                            if (isActive) return@clickable
                            if (com.moncloudi.core.Parental.codeFor(profile) != null) unlocking = profile else {
                                switchToProfile(profile, nav)
                            }
                        },
                ) { Avatar(profile, 100) }
                Text(
                    profile.name,
                    fontSize = 16.sp,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.padding(top = 8.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row {
                    IconButton(onClick = { editing = profile; editingIsNew = false }) { Icon(Icons.Default.Edit, "Modifier", tint = CsColors.TextMuted) }
                    if (profile.id != "default" && !isActive) {
                        IconButton(onClick = { Store.deleteProfile(profile.id) }) { Icon(Icons.Default.Delete, "Supprimer", tint = CsColors.TextMuted) }
                    }
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(134.dp)) {
            Box(
                Modifier.size(100.dp).clip(RoundedCornerShape(percent = 18)).background(CsColors.SurfaceHigh)
                    .clickable {
                        val next = ProfileAvatars.pickUnused(s.profiles)
                        editing = Profile(id = UUID.randomUUID().toString().take(8), name = "", color = next.bgTop, avatar = next.id)
                        editingIsNew = true
                    },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Default.Add, "Ajouter", modifier = Modifier.size(40.dp)) }
            Text("Ajouter", fontSize = 16.sp, modifier = Modifier.padding(top = 8.dp))
        }
    }
    editing?.let { profile ->
        val canDelete = !editingIsNew && profile.id != "default" && profile.id != s.currentProfile
        ProfileEditDialog(
            profile = profile,
            isNew = editingIsNew,
            canDelete = canDelete,
            onDismiss = { editing = null },
            onDelete = if (canDelete) { { Store.deleteProfile(profile.id); editing = null } } else null,
        ) { updated ->
            Store.updateSettings { st ->
                val exists = st.profiles.any { it.id == updated.id }
                val newList = if (exists) st.profiles.map { if (it.id == updated.id) updated else it } else st.profiles + updated
                st.copy(
                    profiles = newList,
                    askProfileAtStartup = if (!exists && newList.size >= 2) true else st.askProfileAtStartup,
                )
            }
            editing = null
        }
    }
    unlocking?.let { profile ->
        PinCheckDialog(com.moncloudi.core.Parental.codeFor(profile)!!, "Code du profil ${profile.name}", onDismiss = { unlocking = null }) {
            switchToProfile(profile, nav)
            unlocking = null
        }
    }
}

@Composable
fun PinCheckDialog(expected: String, title: String, onDismiss: (() -> Unit)?, onSuccess: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { onDismiss?.invoke() },
        title = { Text(title) },
        text = {
            OutlinedTextField(
                pin,
                {
                    pin = it.filter(Char::isDigit).take(8)
                    wrong = false
                    if (pin == expected) onSuccess()
                },
                label = { Text("Code") }, singleLine = true, isError = wrong,
                visualTransformation = PasswordVisualTransformation(),
                supportingText = { if (wrong) Text("Code incorrect") },
            )
        },
        confirmButton = { TextButton(onClick = { if (pin == expected) onSuccess() else wrong = true }) { Text("Valider") } },
        dismissButton = { if (onDismiss != null) TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

@Composable
fun IptvSettings() {
    val s = Store.settings
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<IptvAccount?>(null) }
    var syncing by remember { mutableStateOf(false) }

    fun save(accounts: List<IptvAccount>) {
        Store.updateSettings { it.copy(iptvAccounts = accounts) }
        syncing = true
        scope.launch {
            BuiltinProviders.sync()
            HomeState.loadedFor = null
            syncing = false
        }
    }

    SettingsCategory("Comptes IPTV")
    Text(
        "Ajoutez un abonnement Xtream Codes, une playlist M3U ou un portail Stalker / Ministra (adresse MAC). " +
            "Chaque compte apparaît comme un fournisseur avec ses chaînes TV, films et séries, triés par catégorie.",
        color = CsColors.TextMuted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
    )
    s.iptvAccounts.forEach { account ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(CsColors.Surface).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(AppIcons.Tv, null, tint = CsColors.Primary, modifier = Modifier.size(32.dp))
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(account.name, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text(
                    when (account.type) {
                        IptvType.XTREAM -> "Xtream Codes · ${account.username} · "
                        IptvType.M3U -> "Playlist M3U · "
                        IptvType.STALKER -> "Stalker / Ministra · ${account.macAddress} · "
                    } + account.url +
                        " · " + listOfNotNull(
                            if (account.showLive) "TV" else null,
                            if (account.showMovies) "Films" else null,
                            if (account.showSeries) "Séries" else null,
                        ).joinToString(" + ").ifBlank { "aucun contenu" },
                    color = CsColors.TextMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                accountInfoLine(account)?.let { Text(it, color = CsColors.TextMuted, fontSize = 13.sp) }
            }
            Switch(account.enabled, { v -> save(s.iptvAccounts.map { if (it.id == account.id) it.copy(enabled = v) else it }) })
            IconButton(onClick = { editing = account }) { Icon(Icons.Default.Edit, "Modifier") }
            IconButton(onClick = { save(s.iptvAccounts - account) }) { Icon(Icons.Default.Delete, "Supprimer") }
        }
    }
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = { editing = IptvAccount(id = UUID.randomUUID().toString().take(8)) }) {
            Icon(Icons.Default.Add, null)
            Text(" Ajouter un compte IPTV")
        }
        if (syncing) {
            Spacer(Modifier.width(16.dp))
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text("  Chargement des catalogues…", color = CsColors.TextMuted)
        }
    }
    editing?.let { account ->
        IptvAccountDialog(account, onDismiss = { editing = null }) { saved ->
            val exists = s.iptvAccounts.any { it.id == saved.id }
            save(if (exists) s.iptvAccounts.map { if (it.id == saved.id) saved else it } else s.iptvAccounts + saved)
            editing = null
            nav.toast("Compte « ${saved.name} » enregistré")
        }
    }
    MediaServerAccountsSection()
}

@Composable
private fun IptvAccountDialog(account: IptvAccount, onDismiss: () -> Unit, onSave: (IptvAccount) -> Unit) {
    var type by remember { mutableStateOf(account.type) }
    var name by remember { mutableStateOf(account.name) }
    var url by remember { mutableStateOf(account.url) }
    var user by remember { mutableStateOf(account.username) }
    var pass by remember { mutableStateOf(account.password) }
    var mac by remember { mutableStateOf(account.macAddress) }
    var userAgent by remember { mutableStateOf(account.userAgent) }
    var showLive by remember { mutableStateOf(account.showLive) }
    var showMovies by remember { mutableStateOf(account.showMovies) }
    var showSeries by remember { mutableStateOf(account.showSeries) }
    var hiddenKeywords by remember { mutableStateOf(account.hiddenKeywords) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun current() = account.copy(
        type = type,
        name = name.trim().ifBlank {
            when (type) {
                IptvType.XTREAM -> "Xtream"
                IptvType.M3U -> "M3U"
                IptvType.STALKER -> "Stalker"
            }
        },
        url = url.trim().let { if (it.isNotEmpty() && !it.startsWith("http")) "http://$it" else it },
        username = user.trim(),
        password = pass,
        macAddress = mac.trim().uppercase(),
        userAgent = userAgent.trim(),
        showLive = showLive,
        showMovies = showMovies,
        showSeries = showSeries,
        hiddenKeywords = hiddenKeywords.trim(),
    )
    val valid = url.isNotBlank() && when (type) {
        IptvType.M3U -> true
        IptvType.XTREAM -> user.isNotBlank() && pass.isNotBlank()
        IptvType.STALKER -> mac.isNotBlank()
    } && (showLive || showMovies || showSeries)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (account.url.isEmpty()) "Ajouter un compte IPTV" else "Modifier le compte IPTV") },
        text = {
            Column(Modifier.width(480.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(type == IptvType.XTREAM, { type = IptvType.XTREAM }, { Text("Xtream Codes") })
                    FilterChip(type == IptvType.M3U, { type = IptvType.M3U }, { Text("Playlist M3U") })
                    FilterChip(type == IptvType.STALKER, { type = IptvType.STALKER }, { Text("Stalker / Ministra") })
                }
                OutlinedTextField(name, { name = it }, label = { Text("Nom du compte") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    url, { url = it },
                    label = {
                        Text(
                            when (type) {
                                IptvType.XTREAM -> "Adresse du serveur (http://serveur:port)"
                                IptvType.M3U -> "Lien de la playlist M3U"
                                IptvType.STALKER -> "Adresse du portail (http://portail/c/ ou portal.php)"
                            },
                        )
                    },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                if (type == IptvType.XTREAM) {
                    OutlinedTextField(user, { user = it }, label = { Text("Nom d'utilisateur") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        pass, { pass = it }, label = { Text("Mot de passe") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (type == IptvType.STALKER) {
                    OutlinedTextField(
                        mac, { mac = it }, label = { Text("Adresse MAC (00:1A:79:XX:XX:XX)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                }
                UserAgentChoice(userAgent) { userAgent = it }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Contenu proposé par ce compte", fontSize = 13.sp, color = CsColors.TextMuted)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(showLive, { showLive = !showLive }, { Text("Chaînes TV") })
                        FilterChip(showMovies, { showMovies = !showMovies }, { Text("Films") })
                        FilterChip(showSeries, { showSeries = !showSeries }, { Text("Séries") })
                    }
                }
                OutlinedTextField(
                    hiddenKeywords, { hiddenKeywords = it },
                    label = { Text("Masquer (mots-clés, séparés par des virgules)") },
                    supportingText = {
                        Text("Catégories et titres contenant un de ces mots sont cachés (accueil, recherche, guide).")
                    },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(enabled = valid && !testing, onClick = {
                        testing = true
                        testResult = null
                        scope.launch {
                            testResult = runCatching { withContext(Dispatchers.IO) { IptvProvider.test(current()) } }
                                .fold({ "✓ $it" }, { "✗ ${it.message ?: it.javaClass.simpleName}" })
                            testing = false
                        }
                    }) { Text("Tester la connexion") }
                    if (testing) {
                        Spacer(Modifier.width(12.dp))
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                }
                testResult?.let {
                    Text(it, color = if (it.startsWith("✓")) CsColors.Good else CsColors.Error, fontSize = 14.sp)
                }
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { onSave(current()) }) { Text("Enregistrer") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}


/** Identities some IPTV panels require (they only answer the players they know). */
private val userAgentPresets = listOf(
    "" to "Automatique",
    "VLC/3.0.21 LibVLC/3.0.21" to "VLC",
    "IPTVSmartersPro" to "IPTV Smarters",
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36" to "Navigateur",
)

@Composable
private fun UserAgentChoice(value: String, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Se présenter comme", fontSize = 13.sp, color = CsColors.TextMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            userAgentPresets.forEach { (ua, label) -> FilterChip(value == ua, { onChange(ua) }, { Text(label) }) }
        }
        OutlinedTextField(value, onChange, singleLine = true, label = { Text("User-Agent") }, modifier = Modifier.fillMaxWidth())
    }
}

/** "Expire le 12/01/2027 · 1 connexion simultanée" from what the server said. */
private fun accountInfoLine(account: IptvAccount): String? {
    val info = com.moncloudi.player.LiveTv.iptvProviders().firstOrNull { it.account.id == account.id }?.info ?: return null
    val parts = mutableListOf<String>()
    info.expiresAt?.let {
        val date = java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        parts += I18n.tr("Expire le {}").replace("{}", date.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")))
    }
    info.maxConnections?.let { parts += I18n.tr(if (it > 1) "{} connexions simultanées" else "{} connexion simultanée").replace("{}", "$it") }
    info.status?.takeIf { !it.equals("Active", true) }?.let { parts += it }
    return parts.joinToString(" · ").ifBlank { null }
}

// ----- Serveurs multimédias (Plex / Jellyfin) -----

@Composable
private fun MediaServerAccountsSection() {
    val s = Store.settings
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var syncing by remember { mutableStateOf(false) }
    var plexDialog by remember { mutableStateOf(false) }
    var jellyfinDialogKind by remember { mutableStateOf<MediaServerKind?>(null) }

    fun save(accounts: List<MediaServerAccount>) {
        Store.updateSettings { it.copy(mediaServerAccounts = accounts) }
        syncing = true
        scope.launch {
            BuiltinProviders.sync()
            HomeState.loadedFor = null
            syncing = false
        }
    }

    SettingsCategory("Serveurs multimédias (Plex / Jellyfin / Emby)")
    Text(
        "Connectez vos serveurs Plex, Jellyfin ou Emby : leurs bibliothèques apparaissent comme des fournisseurs " +
            "(accueil, recherche, fiches, lecture Direct Play avec repli transcodé).",
        color = CsColors.TextMuted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
    )
    s.mediaServerAccounts.forEach { account ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(CsColors.Surface).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(AppIcons.VideoLibrary, null, tint = CsColors.Primary, modifier = Modifier.size(32.dp))
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(account.name, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text(
                    when (account.kind) {
                        MediaServerKind.PLEX -> "Plex"
                        MediaServerKind.JELLYFIN -> "Jellyfin"
                        MediaServerKind.EMBY -> "Emby"
                    } + " · ${account.userName} · ${account.serverUrl}",
                    color = CsColors.TextMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(account.enabled, { v -> save(s.mediaServerAccounts.map { if (it.id == account.id) it.copy(enabled = v) else it }) })
            IconButton(onClick = { save(s.mediaServerAccounts - account) }) { Icon(Icons.Default.Delete, "Supprimer") }
        }
    }
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = { plexDialog = true }) {
            Icon(Icons.Default.Add, null)
            Text(" Ajouter Plex")
        }
        OutlinedButton(onClick = { jellyfinDialogKind = MediaServerKind.JELLYFIN }) {
            Icon(Icons.Default.Add, null)
            Text(" Ajouter Jellyfin")
        }
        OutlinedButton(onClick = { jellyfinDialogKind = MediaServerKind.EMBY }) {
            Icon(Icons.Default.Add, null)
            Text(" Ajouter Emby")
        }
        if (syncing) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text("Connexion des serveurs…", color = CsColors.TextMuted)
        }
    }
    if (plexDialog) {
        PlexLinkDialog(
            onDismiss = { plexDialog = false },
            onSave = { account ->
                save(s.mediaServerAccounts + account)
                plexDialog = false
                nav.toast("Serveur Plex « ${account.name} » connecté")
            },
        )
    }
    jellyfinDialogKind?.let { kind ->
        val label = if (kind == MediaServerKind.EMBY) "Emby" else "Jellyfin"
        JellyfinAccountDialog(
            kind = kind,
            onDismiss = { jellyfinDialogKind = null },
            onSave = { account ->
                save(s.mediaServerAccounts + account)
                jellyfinDialogKind = null
                nav.toast("Serveur $label « ${account.name} » connecté")
            },
        )
    }
}

/** Plex link flow: generate a PIN, show the 4-character code, poll until validated, then pick the server. */
@Composable
private fun PlexLinkDialog(onDismiss: () -> Unit, onSave: (MediaServerAccount) -> Unit) {
    val scope = rememberCoroutineScope()
    val clientId = remember { UUID.randomUUID().toString() }
    var step by remember { mutableStateOf("start") } // start | code | servers
    var pinId by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var token by remember { mutableStateOf("") }
    var userName by remember { mutableStateOf("") }
    var servers by remember { mutableStateOf<List<PlexClient.Server>>(emptyList()) }
    var selected by remember { mutableStateOf<PlexClient.Server?>(null) }

    // While the code is displayed, poll plex.tv every 3 s until the user validates it.
    LaunchedEffect(step) {
        if (step != "code") return@LaunchedEffect
        while (true) {
            delay(3000)
            val found = runCatching { PlexClient.pollPin(clientId, pinId) }.getOrNull()
            if (!found.isNullOrBlank()) {
                token = found
                servers = runCatching { PlexClient.servers(found, clientId) }.getOrDefault(emptyList())
                userName = runCatching { PlexClient.userName(found, clientId) }.getOrNull().orEmpty()
                selected = servers.firstOrNull()
                step = "servers"
                break
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connecter Plex") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (step) {
                    "start" -> {
                        Text("Un code à 4 caractères va être généré. Saisissez-le sur plex.tv/link avec votre compte Plex, puis revenez ici : vos serveurs seront détectés automatiquement.")
                        error?.let { Text(it, color = CsColors.Primary) }
                    }
                    "code" -> {
                        Text("Scannez le QR code ou saisissez ce code sur plex.tv/link :", fontSize = 14.sp)
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            QrImage("https://plex.tv/link/?pin=$code", Modifier.size(180.dp))
                        }
                        Text(
                            code, fontSize = 36.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("  En attente de la validation sur plex.tv/link…", color = CsColors.TextMuted, fontSize = 13.sp)
                        }
                    }
                    else -> {
                        if (servers.isEmpty()) {
                            Text("Aucun serveur trouvé sur ce compte Plex. Vérifiez que votre serveur est allumé et connecté à plex.tv.", color = CsColors.TextMuted)
                        } else {
                            Text("Choisissez le serveur à connecter :", fontSize = 14.sp)
                            servers.forEach { server ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                        .background(if (selected == server) CsColors.Primary.copy(alpha = 0.18f) else CsColors.Surface)
                                        .clickable { selected = server }
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(server.name, fontWeight = FontWeight.SemiBold)
                                        Text(server.url + if (server.local) " · local" else "", color = CsColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (selected == server) Icon(Icons.Default.Check, null, tint = CsColors.Primary)
                                }
                            }
                        }
                        error?.let { Text(it, color = CsColors.Primary) }
                    }
                }
            }
        },
        confirmButton = {
            when (step) {
                "start" -> TextButton(onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        runCatching { PlexClient.createPin(clientId) }
                            .onSuccess { pin -> pinId = pin.id; code = pin.code; step = "code" }
                            .onFailure { error = it.message ?: "Impossible de contacter plex.tv" }
                        busy = false
                    }
                }, enabled = !busy) { Text(if (busy) "Contact de plex.tv…" else "Générer mon code") }
                "servers" -> TextButton(onClick = {
                    val server = selected ?: return@TextButton
                    onSave(
                        MediaServerAccount(
                            id = UUID.randomUUID().toString().take(8),
                            kind = MediaServerKind.PLEX,
                            name = server.name,
                            serverUrl = server.url,
                            alternateUrls = server.alternateUrls,
                            accessToken = token,
                            userName = userName,
                            clientId = clientId,
                        ),
                    )
                }, enabled = selected != null) { Text("Connecter") }
                else -> Unit
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

/** Jellyfin / Emby: LAN UDP auto-discovery + passwordless Quick Connect (Jellyfin) OR username/password login. */
@Composable
private fun JellyfinAccountDialog(
    kind: MediaServerKind = MediaServerKind.JELLYFIN,
    onDismiss: () -> Unit,
    onSave: (MediaServerAccount) -> Unit,
) {
    val isEmby = kind == MediaServerKind.EMBY
    val brand = if (isEmby) "Emby" else "Jellyfin"
    val scope = rememberCoroutineScope()
    val clientId = remember { UUID.randomUUID().toString() }
    var url by remember { mutableStateOf("http://") }
    var mode by remember { mutableStateOf(if (isEmby) "password" else "quickconnect") } // quickconnect | password
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var discovering by remember { mutableStateOf(false) }
    var discovered by remember { mutableStateOf<List<JellyfinClient.DiscoveredServer>>(emptyList()) }
    var qcSession by remember { mutableStateOf<JellyfinClient.QuickConnectSession?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun finish(auth: JellyfinClient.Auth) {
        onSave(
            MediaServerAccount(
                id = UUID.randomUUID().toString().take(8),
                kind = kind,
                name = listOf(auth.serverName, auth.userName).filter { it.isNotBlank() }.joinToString(" · "),
                serverUrl = url.trim().trimEnd('/'),
                accessToken = auth.token,
                userId = auth.userId,
                userName = auth.userName,
                clientId = clientId,
            ),
        )
    }

    LaunchedEffect(Unit) {
        discovering = true
        discovered = JellyfinClient.discoverLanServers(isEmby = isEmby)
        if (url == "http://" && discovered.isNotEmpty()) url = discovered.first().address
        discovering = false
    }

    LaunchedEffect(qcSession) {
        val session = qcSession ?: return@LaunchedEffect
        while (true) {
            delay(3_000)
            val auth = runCatching { JellyfinClient.pollQuickConnect(url, clientId, session.secret) }.getOrNull()
            if (auth != null) {
                finish(auth)
                break
            }
        }
    }

    fun connectPassword() {
        busy = true
        error = null
        scope.launch {
            runCatching { JellyfinClient.authenticate(url, clientId, user, pass, isEmby = isEmby) }
                .onSuccess { auth -> busy = false; finish(auth) }
                .onFailure { busy = false; error = it.message ?: "Connexion impossible" }
        }
    }

    fun startQuickConnect() {
        busy = true
        error = null
        scope.launch {
            runCatching { JellyfinClient.quickConnectInitiate(url, clientId) }
                .onSuccess { session -> busy = false; qcSession = session }
                .onFailure { busy = false; error = it.message ?: "Quick Connect indisponible" }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connecter $brand") },
        text = {
            Column(Modifier.width(460.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        url, { url = it; qcSession = null }, singleLine = true,
                        label = { Text("Adresse du serveur (http://192.168.x.x:8096)") },
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(enabled = !discovering, onClick = {
                        scope.launch {
                            discovering = true
                            discovered = JellyfinClient.discoverLanServers(isEmby = isEmby)
                            if (discovered.isNotEmpty()) url = discovered.first().address
                            discovering = false
                        }
                    }) { Text(if (discovering) "Scan…" else "Détecter") }
                }
                if (discovered.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        discovered.forEach { srv ->
                            FilterChip(
                                selected = url.trimEnd('/') == srv.address,
                                onClick = { url = srv.address; qcSession = null },
                                label = { Text("${srv.name} (${srv.address.removePrefix("http://").removePrefix("https://")})", fontSize = 11.sp) },
                            )
                        }
                    }
                }
                if (!isEmby) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(mode == "quickconnect", { mode = "quickconnect"; error = null }, { Text("Quick Connect (code)") })
                        FilterChip(mode == "password", { mode = "password"; qcSession = null; error = null }, { Text("Identifiant / Mot de passe") })
                    }
                }
                if (mode == "quickconnect") {
                    val session = qcSession
                    if (session == null) {
                        Text(
                            "Connectez-vous sans saisir de mot de passe : générez un code à 6 chiffres et validez-le dans votre interface Jellyfin (Paramètres → Connexion rapide).",
                            color = CsColors.TextMuted, fontSize = 13.sp,
                        )
                    } else {
                        Text("Saisissez ce code dans Jellyfin (Connexion rapide) :", fontSize = 13.sp, color = CsColors.TextMuted)
                        Text(
                            session.code, fontSize = 36.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("  En attente de validation Quick Connect…", color = CsColors.TextMuted, fontSize = 13.sp)
                        }
                    }
                } else {
                    OutlinedTextField(user, { user = it }, singleLine = true, label = { Text("Identifiant") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(pass, { pass = it }, singleLine = true, label = { Text("Mot de passe") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                }
                error?.let { Text(it, color = CsColors.Error, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            if (mode == "quickconnect") {
                if (qcSession == null) {
                    TextButton(onClick = ::startQuickConnect, enabled = !busy && url.length > 7) {
                        Text(if (busy) "Demande…" else "Générer le code")
                    }
                }
            } else {
                TextButton(onClick = ::connectPassword, enabled = !busy && url.length > 7 && user.isNotBlank()) {
                    Text(if (busy) "Connexion…" else "Connecter")
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}
