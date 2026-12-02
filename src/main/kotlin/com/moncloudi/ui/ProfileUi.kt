package com.moncloudi.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.moncloudi.core.Parental
import com.moncloudi.core.Profile
import com.moncloudi.core.Store
import com.moncloudi.player.PlaybackManager
import java.util.UUID

internal val profileFallbackColors = listOf(
    0xFF3D50FA, 0xFFE91E63, 0xFF10B981, 0xFFF59E0B,
    0xFF8B5CF6, 0xFF06B6D4, 0xFFEF4444, 0xFF64748B,
)

/**
 * Switches to [profile] and clears cross-profile UI state (search results, cached details,
 * home sections, pending playback overlays) so each person gets a completely separate account.
 */
fun switchToProfile(profile: Profile, nav: Navigator? = null) {
    val changed = Store.settings.currentProfile != profile.id
    Store.switchProfile(profile.id)
    if (changed) {
        SearchState.job?.cancel()
        SearchState.results.clear()
        SearchState.query = ""
        SearchState.lastQuery = ""
        DetailsCache.clear()
        PlaybackManager.clearPending()
        HomeState.loadedFor = null
        nav?.select(Tab.Home)
        nav?.toast("Profil : ${profile.name}")
    }
}

/**
 * Full-screen Netflix-style "Qui regarde ?" picker, used both at startup (when 2+ profiles exist)
 * and as a 1-click overlay from the Sidebar to switch accounts, create a profile, or edit avatars.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WhoIsWatchingScreen(
    onSelected: (Profile) -> Unit,
    onClose: (() -> Unit)? = null,
) {
    val settings = Store.settings
    var manageMode by remember { mutableStateOf(false) }
    var unlocking by remember { mutableStateOf<Profile?>(null) }
    var editing by remember { mutableStateOf<Profile?>(null) }
    var editingIsNew by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CsColors.Background)
            .background(
                Brush.radialGradient(
                    colors = listOf(CsColors.Primary.copy(alpha = 0.14f), Color.Transparent),
                    radius = 900f,
                ),
            ),
    ) {
        // Top brand bar + optional close button when opened inside the app.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 36.dp, vertical = 26.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "MonCloudi",
                fontFamily = AppFonts.Display,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 24.sp,
                color = CsColors.Primary,
                letterSpacing = (-0.5).sp,
            )
            if (onClose != null) {
                OutlinedButton(
                    onClick = onClose,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                ) {
                    Icon(Icons.Default.Close, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Fermer")
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 48.dp, vertical = 96.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                if (manageMode) "Gérer les profils" else "Qui regarde ?",
                fontFamily = AppFonts.Display,
                fontSize = 42.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (manageMode) {
                    "Cliquez sur un profil pour modifier son nom, son avatar ou son code PIN."
                } else {
                    "Chaque profil garde ses propres favoris, reprises, historique et recommandations."
                },
                color = CsColors.TextMuted,
                fontSize = 15.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(44.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(28.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                settings.profiles.forEach { profile ->
                    val isCurrent = onClose != null && profile.id == settings.currentProfile
                    NetflixProfileCard(
                        profile = profile,
                        isCurrent = isCurrent,
                        manageMode = manageMode,
                        onClick = {
                            if (manageMode) {
                                editing = profile
                                editingIsNew = false
                            } else {
                                val code = Parental.codeFor(profile)
                                if (code != null && profile.id != settings.currentProfile) {
                                    unlocking = profile
                                } else {
                                    onSelected(profile)
                                }
                            }
                        },
                    )
                }

                // "+ Ajouter un profil" tile right on the screen, just like Netflix.
                AddProfileCard(
                    onClick = {
                        val nextAvatar = ProfileAvatars.pickUnused(settings.profiles)
                        editing = Profile(
                            id = UUID.randomUUID().toString().take(8),
                            name = "",
                            color = nextAvatar.bgTop,
                            avatar = nextAvatar.id,
                        )
                        editingIsNew = true
                    },
                )
            }

            Spacer(Modifier.height(48.dp))

            OutlinedButton(
                onClick = { manageMode = !manageMode },
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(
                    1.5.dp,
                    if (manageMode) Color.White else Color.White.copy(alpha = 0.28f),
                ),
                contentPadding = PaddingValues(horizontal = 28.dp, vertical = 12.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = if (manageMode) Color.White else Color.Transparent,
                    contentColor = if (manageMode) Color.Black else Color.White.copy(alpha = 0.85f),
                ),
            ) {
                Text(
                    if (manageMode) "Terminé" else "Gérer les profils",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }

    unlocking?.let { profile ->
        PinCheckDialog(
            expected = Parental.codeFor(profile)!!,
            title = "Code du profil ${profile.name}",
            onDismiss = { unlocking = null },
        ) {
            unlocking = null
            onSelected(profile)
        }
    }

    editing?.let { profile ->
        val canDelete = !editingIsNew && profile.id != "default" && profile.id != Store.settings.currentProfile
        ProfileEditDialog(
            profile = profile,
            isNew = editingIsNew,
            canDelete = canDelete,
            onDismiss = { editing = null },
            onDelete = if (canDelete) {
                {
                    Store.deleteProfile(profile.id)
                    editing = null
                }
            } else null,
            onSave = { updated ->
                Store.updateSettings { st ->
                    val exists = st.profiles.any { it.id == updated.id }
                    val newList = if (exists) st.profiles.map { if (it.id == updated.id) updated else it } else st.profiles + updated
                    // Automatically enable "Qui regarde ?" at startup as soon as a 2nd profile is created.
                    st.copy(
                        profiles = newList,
                        askProfileAtStartup = if (!exists && newList.size >= 2) true else st.askProfileAtStartup,
                    )
                }
                editing = null
            },
        )
    }
}

@Composable
private fun NetflixProfileCard(
    profile: Profile,
    isCurrent: Boolean,
    manageMode: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsActiveAsState()
    val borderColor = when {
        hovered -> Color.White
        isCurrent -> CsColors.Primary
        else -> Color.White.copy(alpha = 0.08f)
    }

    Column(
        modifier = Modifier
            .width(152.dp)
            .clip(RoundedCornerShape(16.dp))
            .hoverable(interaction)
            .clickable(interaction, indication = null, onClick = onClick)
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(140.dp)
                .clip(RoundedCornerShape(percent = 18))
                .border(if (hovered || isCurrent) 3.dp else 1.5.dp, borderColor, RoundedCornerShape(percent = 18)),
        ) {
            ProfileAvatarTile(
                avatarId = profile.avatar,
                fallbackColor = profile.color,
                fallbackName = profile.name,
                sizeDp = 140,
                cornerPercent = 18,
            )
            if (manageMode) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.52f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.65f))
                            .border(2.dp, Color.White, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.Edit, "Modifier", tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                }
            }
            if (profile.kids) {
                Text(
                    "ENFANT",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFF10B981))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            if (profile.pin != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.62f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Lock, null, tint = Color.White, modifier = Modifier.size(14.dp))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            profile.name,
            fontSize = 17.sp,
            fontWeight = if (hovered || isCurrent) FontWeight.SemiBold else FontWeight.Medium,
            color = if (hovered || isCurrent) Color.White else CsColors.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (isCurrent) {
            Text(
                "Actif",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = CsColors.Primary,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun AddProfileCard(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsActiveAsState()
    Column(
        modifier = Modifier
            .width(152.dp)
            .clip(RoundedCornerShape(16.dp))
            .hoverable(interaction)
            .clickable(interaction, indication = null, onClick = onClick)
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(140.dp)
                .clip(RoundedCornerShape(percent = 18))
                .background(if (hovered) CsColors.SurfaceHigh else CsColors.Surface)
                .border(
                    if (hovered) 2.5.dp else 1.5.dp,
                    if (hovered) Color.White else Color.White.copy(alpha = 0.14f),
                    RoundedCornerShape(percent = 18),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = if (hovered) 0.16f else 0.08f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Default.Add,
                    "Ajouter un profil",
                    tint = if (hovered) Color.White else CsColors.TextMuted,
                    modifier = Modifier.size(34.dp),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "Ajouter un profil",
            fontSize = 16.sp,
            fontWeight = if (hovered) FontWeight.SemiBold else FontWeight.Medium,
            color = if (hovered) Color.White else CsColors.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Rich profile creator & editor with a categorized gallery of all 32 illustrated avatars,
 * optional monogram mode, optional PIN lock, and Kids parental settings.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun ProfileEditDialog(
    profile: Profile,
    isNew: Boolean = profile.name.isEmpty(),
    canDelete: Boolean = false,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
    onSave: (Profile) -> Unit,
) {
    var name by remember { mutableStateOf(profile.name) }
    var avatarId by remember { mutableStateOf(profile.avatar) }
    var color by remember { mutableStateOf(profile.color) }
    var selectedCategory by remember { mutableStateOf<AvatarCategory?>(null) }
    var pin by remember { mutableStateOf(profile.pin.orEmpty()) }
    var kids by remember { mutableStateOf(profile.kids) }
    var maxAge by remember { mutableStateOf(profile.maxAge) }
    var blockUnrated by remember { mutableStateOf(profile.blockUnrated) }
    var hidden by remember { mutableStateOf(profile.hiddenProviders) }
    val needsParentalCode = kids && Store.settings.parentalPin == null
    var parentalCode by remember { mutableStateOf("") }

    val visibleAvatars = remember(selectedCategory) {
        if (selectedCategory == null) ProfileAvatars.all
        else ProfileAvatars.all.filter { it.category == selectedCategory }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.width(660.dp).padding(16.dp),
            shape = RoundedCornerShape(20.dp),
            color = CsColors.Surface,
            tonalElevation = 8.dp,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.09f)),
        ) {
            Column {
                // Header: live avatar preview + profile name input.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(CsColors.Primary.copy(alpha = 0.14f), Color.Transparent)))
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProfileAvatarTile(
                        avatarId = avatarId,
                        fallbackColor = color,
                        fallbackName = name.ifBlank { "?" },
                        sizeDp = 82,
                        cornerPercent = 18,
                    )
                    Spacer(Modifier.width(18.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (isNew) "Nouveau profil" else "Modifier le profil",
                            fontFamily = AppFonts.Display,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it.take(24) },
                            label = { Text("Nom du profil") },
                            placeholder = { Text("Ex. Léa, Salon, Invité…") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))

                // Scrollable body: 32-avatar categorized picker + PIN & Kids controls.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val activeLabel = ProfileAvatars.find(avatarId)?.label ?: "Lettre initiale"
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "CHOISIR UN AVATAR (${ProfileAvatars.all.size} icônes)",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.9.sp,
                            color = CsColors.Primary,
                        )
                        Text(activeLabel, fontSize = 12.sp, color = CsColors.TextMuted)
                    }

                    // Category filter chips
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = selectedCategory == null,
                            onClick = { selectedCategory = null },
                            label = { Text("Tous (${ProfileAvatars.all.size})", fontSize = 12.sp) },
                        )
                        AvatarCategory.entries.forEach { cat ->
                            FilterChip(
                                selected = selectedCategory == cat,
                                onClick = { selectedCategory = cat },
                                label = { Text(cat.label, fontSize = 12.sp) },
                            )
                        }
                    }

                    // Categorized illustrated avatar grid
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(CsColors.SurfaceHigh)
                            .padding(14.dp),
                    ) {
                        visibleAvatars.forEach { spec ->
                            val selected = avatarId == spec.id
                            TooltipArea(
                                tooltip = {
                                    Text(
                                        spec.label,
                                        fontSize = 12.sp,
                                        color = Color.White,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(CsColors.Surface)
                                            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                },
                                delayMillis = 250,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(58.dp)
                                        .clip(RoundedCornerShape(percent = 18))
                                        .border(
                                            if (selected) 3.dp else 1.dp,
                                            if (selected) Color.White else Color.Transparent,
                                            RoundedCornerShape(percent = 18),
                                        )
                                        .clickable {
                                            avatarId = spec.id
                                            color = spec.bgTop
                                        },
                                ) {
                                    ProfileAvatarTile(
                                        avatarId = spec.id,
                                        fallbackColor = spec.bgTop,
                                        fallbackName = name,
                                        sizeDp = 58,
                                        cornerPercent = 18,
                                    )
                                    if (selected) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(3.dp)
                                                .size(18.dp)
                                                .clip(CircleShape)
                                                .background(Color.White),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(Icons.Default.Check, null, tint = Color.Black, modifier = Modifier.size(12.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Optional initial letter monogram row
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Ou lettre initiale :", fontSize = 12.sp, color = CsColors.TextMuted)
                        profileFallbackColors.forEach { c ->
                            val selected = avatarId == ProfileAvatars.INITIAL_ID && color == c
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(Color(c))
                                    .border(if (selected) 2.5.dp else 0.dp, if (selected) Color.White else Color.Transparent, RoundedCornerShape(7.dp))
                                    .clickable {
                                        avatarId = ProfileAvatars.INITIAL_ID
                                        color = c
                                    },
                            )
                        }
                    }

                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))

                    // PIN lock
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { pin = it.filter(Char::isDigit).take(8) },
                        label = { Text("Code PIN du profil (facultatif)") },
                        placeholder = { Text("4 à 8 chiffres pour verrouiller ce profil") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // Kids & parental control
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Profil enfant", fontWeight = FontWeight.Medium)
                            Text(
                                "Masque les contenus NSFW et les titres au-dessus de l'âge choisi.",
                                color = CsColors.TextMuted,
                                fontSize = 12.sp,
                            )
                        }
                        Switch(kids, { kids = it })
                    }
                    if (kids) {
                        Text("Âge maximum", color = CsColors.TextMuted, fontSize = 13.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(6, 10, 12, 14, 16).forEach { age ->
                                FilterChip(maxAge == age, { maxAge = age }, { Text(I18n.tr("{} ans").replace("{}", age.toString())) })
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Bloquer les titres sans âge connu", Modifier.weight(1f), fontSize = 14.sp)
                            Switch(blockUnrated, { blockUnrated = it })
                        }
                        val providers = com.moncloudi.plugins.PluginManager.providers.map { it.name }.distinct().sorted()
                        if (providers.isNotEmpty()) {
                            Text("Extensions masquées dans ce profil", color = CsColors.TextMuted, fontSize = 13.sp)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                providers.forEach { p ->
                                    FilterChip(p in hidden, { hidden = if (p in hidden) hidden - p else hidden + p }, { Text(p) })
                                }
                            }
                        }
                        if (needsParentalCode) {
                            OutlinedTextField(
                                value = parentalCode,
                                onValueChange = { parentalCode = it.filter(Char::isDigit).take(8) },
                                label = { Text("Code parental (4 à 8 chiffres)") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                supportingText = { Text("Demandé pour quitter un profil enfant et ouvrir les paramètres") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))

                // Footer buttons
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (canDelete && onDelete != null) {
                        TextButton(onClick = onDelete) {
                            Icon(Icons.Default.Delete, null, tint = CsColors.Error, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Supprimer", color = CsColors.Error)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Annuler", color = CsColors.TextMuted) }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = name.isNotBlank() && (!needsParentalCode || parentalCode.length >= 4),
                        shape = RoundedCornerShape(10.dp),
                        onClick = {
                            if (needsParentalCode) Store.updateSettings { it.copy(parentalPin = parentalCode) }
                            onSave(
                                profile.copy(
                                    name = name.trim(),
                                    color = color,
                                    avatar = avatarId,
                                    pin = pin.ifBlank { null },
                                    kids = kids,
                                    maxAge = maxAge,
                                    blockUnrated = blockUnrated,
                                    hiddenProviders = hidden,
                                ),
                            )
                        },
                    ) { Text("Enregistrer") }
                }
            }
        }
    }
}
