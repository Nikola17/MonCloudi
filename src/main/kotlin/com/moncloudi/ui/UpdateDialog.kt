package com.moncloudi.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.moncloudi.core.Logger
import com.moncloudi.core.Updates
import com.moncloudi.player.LiveRelay
import com.moncloudi.player.PlayerSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.system.exitProcess

/**
 * Update popup: clean changelog card (without raw Markdown or irrelevant OS install boilerplate),
 * version transition badges, live download/SHA-256 verification status, and 1-click install.
 */
@Composable
fun UpdateDialog(release: Updates.Release, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var download by remember { mutableStateOf<Updates.DownloadProgress?>(null) }
    var launching by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy = download != null || launching

    val notes = remember(release.notes) { Updates.parseNotes(release.notes) }
    val sizeLabel = remember(release.installer) { release.installer?.let { Updates.formatSize(it.size) }.orEmpty() }

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !busy,
            dismissOnClickOutside = !busy,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Surface(
            modifier = Modifier.width(540.dp).padding(16.dp),
            shape = RoundedCornerShape(20.dp),
            color = CsColors.Surface,
            tonalElevation = 8.dp,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.09f)),
        ) {
            Column {
                // Header with subtle accent wash, icon badge and version transition pills.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(CsColors.Primary.copy(alpha = 0.16f), Color.Transparent),
                            ),
                        )
                        .padding(horizontal = 24.dp, vertical = 22.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(CsColors.Primary.copy(alpha = 0.18f))
                                .border(1.dp, CsColors.Primary.copy(alpha = 0.35f), RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                AppIcons.AutoAwesome,
                                contentDescription = null,
                                tint = CsColors.Primary,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "MonCloudi ${release.version} est disponible",
                                fontFamily = AppFonts.Display,
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp,
                                color = Color.White,
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                VersionPill("v$APP_VERSION", highlighted = false)
                                Text("→", fontSize = 12.sp, color = CsColors.TextMuted)
                                VersionPill("v${release.version}", highlighted = true)
                                if (sizeLabel.isNotEmpty()) {
                                    Text("·", fontSize = 12.sp, color = CsColors.TextMuted)
                                    Text(sizeLabel, fontSize = 12.sp, color = CsColors.TextMuted)
                                }
                            }
                        }
                    }
                }

                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))

                // Body: formatted changelog card, progress/status, trust note or error.
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(CsColors.SurfaceHigh)
                            .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(14.dp))
                            .padding(16.dp),
                    ) {
                        Text(
                            "NOUVEAUTÉS",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            color = CsColors.Primary,
                        )
                        Spacer(Modifier.height(10.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (notes.isNotEmpty()) {
                                notes.forEach { item ->
                                    when (item) {
                                        is Updates.NoteItem.Heading -> Text(
                                            item.text,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color.White,
                                            modifier = Modifier.padding(top = 4.dp),
                                        )
                                        is Updates.NoteItem.Bullet -> NoteBulletRow(item.text)
                                        is Updates.NoteItem.Paragraph -> RichNoteText(
                                            item.text,
                                            color = Color(0xFFD6D6DF),
                                        )
                                    }
                                }
                            } else {
                                NoteBulletRow("Correctifs de stabilité et améliorations générales de MonCloudi.")
                                NoteBulletRow("Optimisations de l'interface, des sources et du lecteur vidéo.")
                                NoteBulletRow("Consultez la page GitHub pour le détail complet de cette version.")
                            }
                        }
                    }

                    if (busy) {
                        val current = download
                        val statusText = when {
                            launching -> "Lancement de l'installateur…"
                            current?.verifying == true -> "Vérification de l'intégrité SHA-256…"
                            current != null -> "Téléchargement · ${(current.fraction * 100).toInt()} %"
                            else -> "Préparation du téléchargement…"
                        }
                        val bytesLabel = if (current != null && !launching && !current.verifying && current.totalBytes > 0) {
                            "${Updates.formatSize(current.downloadedBytes)} / ${Updates.formatSize(current.totalBytes)}"
                        } else {
                            ""
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(CsColors.SurfaceHigh)
                                .border(1.dp, CsColors.Primary.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(statusText, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Color.White)
                                if (bytesLabel.isNotEmpty()) {
                                    Text(bytesLabel, fontSize = 12.sp, color = CsColors.TextMuted)
                                }
                            }
                            if (launching || current == null || current.verifying) {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)),
                                    color = CsColors.Primary,
                                    trackColor = Color.White.copy(alpha = 0.1f),
                                )
                            } else {
                                LinearProgressIndicator(
                                    progress = { current.fraction },
                                    modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)),
                                    color = CsColors.Primary,
                                    trackColor = Color.White.copy(alpha = 0.1f),
                                )
                            }
                        }
                    } else if (error != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(CsColors.Error.copy(alpha = 0.14f))
                                .border(1.dp, CsColors.Error.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(error!!, color = Color(0xFFFFB4B6), fontSize = 13.sp)
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                AppIcons.VerifiedUser,
                                contentDescription = null,
                                tint = CsColors.Good,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                if (Updates.supportsAutoRestart && release.installer != null) {
                                    "Vérifié par SHA-256 · MonCloudi s'installe puis redémarre automatiquement."
                                } else {
                                    "Téléchargement vérifié par empreinte SHA-256."
                                },
                                fontSize = 12.sp,
                                color = CsColors.TextMuted,
                            )
                        }
                    }
                }

                // Footer actions
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 24.dp, top = 2.dp, bottom = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!busy && release.url.isNotBlank() && release.installer != null) {
                        TextButton(onClick = { openInBrowser(release.url) }) {
                            Icon(
                                AppIcons.OpenInBrowser,
                                contentDescription = null,
                                tint = CsColors.TextMuted,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Page de la version", color = CsColors.TextMuted, fontSize = 13.sp)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!busy) {
                            TextButton(onClick = onDismiss) {
                                Text("Plus tard", color = CsColors.TextMuted, fontSize = 13.5.sp)
                            }
                        }
                        if (release.installer != null) {
                            Button(
                                enabled = !busy,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CsColors.Primary,
                                    contentColor = Color.White,
                                ),
                                onClick = {
                                    error = null
                                    download = Updates.DownloadProgress(0f, 0L, release.installer.size)
                                    scope.launch {
                                        runCatching {
                                            val file = withContext(Dispatchers.IO) {
                                                Updates.downloadDetailed(release) { p -> download = p }
                                            }
                                            launching = true
                                            withContext(Dispatchers.IO) {
                                                // Stop any active video/mpv before Inno Setup replaces the app folder.
                                                runCatching { PlayerSurface.stopBlocking() }
                                                runCatching { LiveRelay.close() }
                                                Updates.launch(file)
                                            }
                                            delay(250)
                                            exitProcess(0)
                                        }.onFailure {
                                            Logger.error("Mise à jour", it)
                                            download = null
                                            launching = false
                                            error = I18n.tr("Échec : {}").replace("{}", it.message ?: it.javaClass.simpleName)
                                        }
                                    }
                                },
                            ) {
                                Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (busy) "Installation…" else "Installer maintenant",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.5.sp,
                                )
                            }
                        } else {
                            Button(
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                                onClick = { openInBrowser(release.url); onDismiss() },
                            ) {
                                Icon(AppIcons.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Télécharger", fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VersionPill(label: String, highlighted: Boolean) {
    val bg = if (highlighted) CsColors.Primary.copy(alpha = 0.22f) else CsColors.SurfaceHigh
    val border = if (highlighted) CsColors.Primary.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.08f)
    val fg = if (highlighted) Color.White else CsColors.TextMuted
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
        )
    }
}

@Composable
private fun NoteBulletRow(text: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .padding(top = 7.dp)
                .size(6.dp)
                .clip(CircleShape)
                .background(CsColors.Primary),
        )
        RichNoteText(text, color = Color(0xFFE6E6EE), modifier = Modifier.weight(1f))
    }
}

@Composable
private fun RichNoteText(text: String, color: Color, modifier: Modifier = Modifier) {
    val styled = remember(text, color) { formatInlineMarkdown(text) }
    androidx.compose.material3.Text(
        text = styled,
        modifier = modifier,
        color = color,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    )
}

/** Renders inline `**bold**` and `` `code` `` cleanly without leaking raw Markdown symbols. */
internal fun formatInlineMarkdown(text: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = Color.White)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                } else {
                    i += 2
                }
            }
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.5.sp,
                            color = Color(0xFFDCE2FF),
                            background = Color.White.copy(alpha = 0.08f),
                        ),
                    ) {
                        append(" ${text.substring(i + 1, end)} ")
                    }
                    i = end + 1
                } else {
                    i += 1
                }
            }
            else -> {
                val nextBold = text.indexOf("**", i).takeIf { it >= 0 } ?: text.length
                val nextCode = text.indexOf('`', i).takeIf { it >= 0 } ?: text.length
                val next = minOf(nextBold, nextCode).coerceAtLeast(i + 1)
                append(text.substring(i, next))
                i = next
            }
        }
    }
}
