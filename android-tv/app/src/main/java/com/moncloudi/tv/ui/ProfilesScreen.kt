package com.moncloudi.tv.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.moncloudi.tv.core.Profile
import com.moncloudi.tv.core.TvStore
import java.util.UUID

/**
 * Exact PC `WhoIsWatchingScreen` mirror (radial primary glow, Outfit Display title,
 * 32 illustrated avatars, Kids badge, PIN & parental lock, full profile editor).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvWhoIsWatchingScreen(
    onSelected: (Profile) -> Unit,
    onClose: (() -> Unit)? = null,
) {
    val settings = TvStore.settings
    var manageMode by remember { mutableStateOf(false) }
    var unlocking by remember { mutableStateOf<Pair<Profile, String>?>(null) }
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
        // Top brand bar + optional close button (exact PC layout)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 36.dp, vertical = 24.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            androidx.compose.material3.Text(
                "MonCloudi",
                fontFamily = AppFonts.Display,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 24.sp,
                color = CsColors.Primary,
                letterSpacing = (-0.5).sp,
            )
            if (onClose != null) {
                TvButton("Fermer", onClick = onClose, padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) { fg ->
                    Icon(Icons.Default.Close, null, tint = fg, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 48.dp, vertical = 88.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                if (manageMode) "Gérer les profils" else "Qui regarde ?",
                style = MaterialTheme.typography.displayMedium,
                color = Color.White,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (manageMode) {
                    "Sélectionnez un profil pour modifier son nom, son avatar ou son code PIN."
                } else {
                    "Chaque profil garde ses propres favoris, reprises, historique et recommandations."
                },
                color = CsColors.TextMuted,
                fontSize = 15.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(42.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(26.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(26.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                settings.profiles.forEach { profile ->
                    TvProfileTile(
                        profile = profile,
                        manageMode = manageMode,
                        onClick = {
                            if (manageMode) {
                                editing = profile
                                editingIsNew = false
                            } else {
                                // Tout profil au PIN non blank le demande, y compris le profil courant :
                                // au démarrage, sélectionner un profil équivaut à un changement de profil.
                                val requiredPin = TvStore.pinRequiredFor(profile)
                                if (requiredPin != null) {
                                    unlocking = profile to requiredPin
                                } else {
                                    onSelected(profile)
                                }
                            }
                        },
                    )
                }

                // "+ Ajouter un profil" tile
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(136.dp)) {
                    TvFocusBox(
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
                        shape = RoundedCornerShape(20.dp),
                        containerColor = CsColors.Surface,
                        focusedColor = CsColors.SurfaceHigh,
                        focusScale = 1.07f,
                        modifier = Modifier.size(132.dp),
                    ) {
                        Icon(Icons.Default.Add, "Ajouter un profil", tint = Color.White, modifier = Modifier.size(48.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Ajouter un profil", color = CsColors.TextMuted, fontSize = 14.sp, textAlign = TextAlign.Center)
                }
            }

            Spacer(Modifier.height(42.dp))
            TvButton(
                label = if (manageMode) "Terminé" else "Gérer les profils",
                primary = manageMode,
                onClick = { manageMode = !manageMode },
                padding = PaddingValues(horizontal = 26.dp, vertical = 12.dp),
            )
        }
    }

    unlocking?.let { (target, expectedPin) ->
        TvPinDialog(
            title = "Code du profil ${target.name}",
            expectedPin = expectedPin,
            onSuccess = {
                unlocking = null
                onSelected(target)
            },
            onDismiss = { unlocking = null },
        )
    }

    editing?.let { target ->
        TvProfileEditorDialog(
            initial = target,
            isNew = editingIsNew,
            canDelete = !editingIsNew && settings.profiles.size > 1,
            onSave = { saved ->
                TvStore.saveProfile(saved)
                editing = null
            },
            onDelete = {
                TvStore.deleteProfile(target.id)
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun TvProfileTile(
    profile: Profile,
    manageMode: Boolean,
    onClick: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(136.dp)) {
        TvFocusBox(
            onClick = onClick,
            shape = RoundedCornerShape(20.dp),
            containerColor = Color.Transparent,
            focusedColor = Color.Transparent,
            focusScale = 1.08f,
            borderWidth = 3.dp,
            modifier = Modifier.size(132.dp),
        ) {
            Box(Modifier.fillMaxSize()) {
                ProfileAvatarTile(profile.avatar, profile.color, profile.name, 132, cornerPercent = 16)
                if (profile.kids) {
                    Text(
                        "ENFANT",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF10B981))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
                if (!profile.pin.isNullOrBlank()) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.65f))
                            .padding(4.dp),
                    ) {
                        Icon(Icons.Default.Lock, null, tint = Color.White, modifier = Modifier.size(14.dp))
                    }
                }
                if (manageMode) {
                    Box(
                        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.52f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.Edit, "Modifier", tint = Color.White, modifier = Modifier.size(38.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            profile.name,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun TvPinDialog(
    title: String,
    expectedPin: String,
    onSuccess: () -> Unit,
    onDismiss: () -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it.filter(Char::isDigit).take(6); wrong = false },
                    label = { Text("Code PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
                if (wrong) Text("Code PIN incorrect", color = CsColors.Error, fontSize = 13.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (typed == expectedPin) onSuccess() else wrong = true
            }) { Text("Valider") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TvProfileEditorDialog(
    initial: Profile,
    isNew: Boolean,
    canDelete: Boolean,
    onSave: (Profile) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var avatarId by remember { mutableStateOf(initial.avatar) }
    var category by remember { mutableStateOf(AvatarCategory.Classics) }
    var kids by remember { mutableStateOf(initial.kids) }
    var pin by remember { mutableStateOf(initial.pin.orEmpty()) }

    val chosenAvatar = ProfileAvatars.all.firstOrNull { it.id == avatarId }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Nouveau profil" else "Modifier ${initial.name}") },
        text = {
            Column(
                modifier = Modifier.width(560.dp).heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    ProfileAvatarTile(avatarId, chosenAvatar?.bgTop ?: initial.color, name.ifBlank { "?" }, 68, cornerPercent = 18)
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(24) },
                        label = { Text("Prénom du profil") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }

                // 4 avatar categories (32 illustrated icons)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AvatarCategory.entries.forEach { cat ->
                        TvFilterPill(cat.label, selected = category == cat, onClick = { category = cat })
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ProfileAvatars.all.filter { it.category == category }.forEach { av ->
                        val selected = av.id == avatarId
                        TvFocusBox(
                            onClick = { avatarId = av.id },
                            shape = RoundedCornerShape(14.dp),
                            containerColor = Color.Transparent,
                            focusedColor = Color.Transparent,
                            unfocusedBorderColor = if (selected) CsColors.Primary else Color.Transparent,
                            borderWidth = if (selected) 3.dp else 2.dp,
                            modifier = Modifier.size(62.dp),
                        ) {
                            ProfileAvatarTile(av.id, av.bgTop, av.label, 58, cornerPercent = 18)
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Column {
                        Text("Profil Enfant", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text("Masque les contenus adultes et protège les Paramètres", color = CsColors.TextMuted, fontSize = 12.sp)
                    }
                    Switch(kids, onCheckedChange = { kids = it })
                }

                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it.filter(Char::isDigit).take(6) },
                    label = { Text("Code PIN du profil (optionnel, 4 chiffres)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (canDelete) {
                    TextButton(onClick = onDelete) { Text("Supprimer", color = CsColors.Error) }
                }
                TextButton(enabled = name.isNotBlank(), onClick = {
                    onSave(
                        initial.copy(
                            name = name.trim(),
                            avatar = avatarId,
                            color = chosenAvatar?.bgTop ?: initial.color,
                            kids = kids,
                            pin = pin.trim().ifBlank { null },
                        ),
                    )
                }) { Text("Enregistrer") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}
