package com.moncloudi.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moncloudi.tv.core.Profile
import com.moncloudi.tv.core.TvStore
import java.util.UUID

@Composable
fun TvWhoIsWatchingScreen(onSelected: (Profile) -> Unit) {
    val profiles = TvStore.settings.profiles
    var managing by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Profile?>(null) }
    var pinTarget by remember { mutableStateOf<Profile?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF121426), TvColors.Background))),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(28.dp),
            modifier = Modifier.padding(48.dp),
        ) {
            Text(
                if (managing) "Gérer les profils" else "Qui regarde ?",
                fontSize = 42.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                items(profiles, key = { it.id }) { profile ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvFocusBox(
                            onClick = {
                                if (managing) {
                                    editing = profile
                                } else if (!profile.pin.isNullOrBlank()) {
                                    pinTarget = profile
                                } else {
                                    onSelected(profile)
                                }
                            },
                            shape = RoundedCornerShape(20.dp),
                            containerColor = Color.Transparent,
                            focusedColor = Color.Transparent,
                            focusScale = 1.09f,
                            borderWidth = 3.5.dp,
                        ) {
                            Box {
                                ProfileAvatarTile(
                                    avatarId = profile.avatar,
                                    fallbackColor = profile.color,
                                    fallbackName = profile.name,
                                    sizeDp = 136,
                                    cornerPercent = 18,
                                )
                                if (managing) {
                                    Box(
                                        Modifier.size(136.dp).clip(RoundedCornerShape(24.dp)).background(Color.Black.copy(alpha = 0.55f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Default.Edit, "Modifier", tint = Color.White, modifier = Modifier.size(36.dp))
                                    }
                                } else if (!profile.pin.isNullOrBlank()) {
                                    Icon(
                                        Icons.Default.Lock,
                                        "Verrouillé",
                                        tint = Color.White,
                                        modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).size(20.dp),
                                    )
                                }
                            }
                        }
                        Text(profile.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        if (profile.kids) {
                            Text(
                                "ENFANT",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = TvColors.Good,
                            )
                        }
                    }
                }

                item {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvFocusBox(
                            onClick = {
                                val nextAvatar = ProfileAvatars.pickUnused(profiles)
                                editing = Profile(
                                    id = UUID.randomUUID().toString().take(8),
                                    name = "",
                                    avatar = nextAvatar.id,
                                    color = nextAvatar.bgTop,
                                )
                            },
                            shape = RoundedCornerShape(20.dp),
                            containerColor = TvColors.Surface,
                            focusedColor = TvColors.SurfaceHigh,
                            focusScale = 1.08f,
                            modifier = Modifier.size(136.dp),
                        ) {
                            Icon(Icons.Default.Add, "Ajouter", tint = Color.White, modifier = Modifier.size(48.dp))
                        }
                        Text("Ajouter", fontSize = 18.sp, color = TvColors.TextMuted)
                    }
                }
            }

            TvButton(
                label = if (managing) "Terminé" else "Gérer les profils",
                onClick = { managing = !managing },
                primary = managing,
            )
        }
    }

    editing?.let { p ->
        TvProfileEditDialog(
            initial = p,
            canDelete = TvStore.settings.profiles.size > 1 && TvStore.settings.profiles.any { it.id == p.id },
            onDismiss = { editing = null },
            onSave = { saved ->
                TvStore.saveProfile(saved)
                editing = null
            },
            onDelete = {
                TvStore.deleteProfile(p.id)
                editing = null
            },
        )
    }

    pinTarget?.let { target ->
        var pinInput by remember { mutableStateOf("") }
        var pinError by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { pinTarget = null },
            title = { Text("Code PIN — ${target.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { pinInput = it.filter(Char::isDigit).take(6); pinError = false },
                        label = { Text("Code PIN") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    if (pinError) Text("Code incorrect", color = TvColors.Error, fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (pinInput == target.pin) {
                        val chosen = target
                        pinTarget = null
                        onSelected(chosen)
                    } else {
                        pinError = true
                    }
                }) { Text("Valider") }
            },
            dismissButton = {
                TextButton(onClick = { pinTarget = null }) { Text("Annuler") }
            },
        )
    }
}

@Composable
fun TvProfileEditDialog(
    initial: Profile,
    canDelete: Boolean,
    onDismiss: () -> Unit,
    onSave: (Profile) -> Unit,
    onDelete: () -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var avatar by remember { mutableStateOf(initial.avatar) }
    var kids by remember { mutableStateOf(initial.kids) }
    var pin by remember { mutableStateOf(initial.pin.orEmpty()) }
    var category by remember { mutableStateOf(AvatarCategory.Classics) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ProfileAvatarTile(avatar, initial.color, name.ifBlank { "?" }, 54)
                Text(if (initial.name.isBlank()) "Nouveau profil" else "Modifier ${initial.name}")
            }
        },
        text = {
            Column(Modifier.width(520.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nom du profil") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AvatarCategory.entries.forEach { cat ->
                        TvButton(
                            label = cat.label,
                            onClick = { category = cat },
                            primary = category == cat,
                            padding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                val avatarsInCat = remember(category) { ProfileAvatars.all.filter { it.category == category } }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.height(170.dp),
                ) {
                    items(avatarsInCat, key = { it.id }) { av ->
                        val selected = avatar == av.id
                        TvFocusBox(
                            onClick = { avatar = av.id },
                            shape = RoundedCornerShape(14.dp),
                            containerColor = Color.Transparent,
                            focusedColor = Color.Transparent,
                            modifier = Modifier
                                .border(if (selected) 3.dp else 0.dp, if (selected) TvColors.Primary else Color.Transparent, RoundedCornerShape(14.dp))
                                .padding(3.dp),
                        ) {
                            ProfileAvatarTile(av.id, av.bgTop, av.label, 62)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("Profil enfant (filtre le contenu adulte)", fontSize = 14.sp)
                    Switch(checked = kids, onCheckedChange = { kids = it })
                }
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it.filter(Char::isDigit).take(6) },
                    label = { Text("Code PIN optionnel (vide = aucun)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val chosenSpec = ProfileAvatars.find(avatar)
                onSave(
                    initial.copy(
                        name = name.trim().ifBlank { "Profil" },
                        avatar = avatar,
                        color = chosenSpec?.bgTop ?: initial.color,
                        kids = kids,
                        pin = pin.trim().ifBlank { null },
                    ),
                )
            }) { Text("Enregistrer") }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (canDelete) {
                    TextButton(onClick = onDelete) { Text("Supprimer", color = TvColors.Error) }
                }
                TextButton(onClick = onDismiss) { Text("Annuler") }
            }
        },
    )
}
