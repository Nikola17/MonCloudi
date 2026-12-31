package com.moncloudi.tv.ui

import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.lagradost.cloudstream3.TvType
import com.moncloudi.tv.core.OfflineDownloadEntry
import com.moncloudi.tv.core.PlaySession
import com.moncloudi.tv.core.PlayableLink
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.providers.TvDownloadManager
import java.io.File
import java.text.DateFormat
import java.util.Date

private enum class DownloadsFilter(val label: String) {
    All("Tous"),
    Vod("Téléchargements VOD"),
    Dvr("Enregistrements DVR"),
}

private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> "%.2f Go".format(bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> "%.1f Mo".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "${bytes / 1024L} Ko"
    else -> "$bytes o"
}

/**
 * Unified Offline VOD Downloads & Live DVR Recordings Manager:
 * - Shows active downloads with progress bars, Pause/Resume & Cancel
 * - Shows completed offline VOD files & Live DVR recordings with direct offline ExoPlayer playback!
 */
@Composable
fun TvDownloadsScreen(
    onBack: () -> Unit,
    onPlaySession: (PlaySession) -> Unit,
    onToast: (String) -> Unit,
) {
    var filter by remember { mutableStateOf(DownloadsFilter.All) }
    val active = TvDownloadManager.activeDownloads.values.toList()
    val saved = TvStore.settings.offlineDownloads
    val filteredSaved = remember(saved, filter) {
        when (filter) {
            DownloadsFilter.All -> saved
            DownloadsFilter.Vod -> saved.filter { !it.isRecording }
            DownloadsFilter.Dvr -> saved.filter { it.isRecording }
        }
    }

    fun playOffline(entry: OfflineDownloadEntry) {
        val f = File(entry.filePath)
        if (!f.isFile || f.length() <= 0L) {
            onToast("Fichier local introuvable")
            return
        }
        val uriStr = Uri.fromFile(f).toString()
        val link = PlayableLink(
            name = if (entry.isRecording) "Enregistrement DVR local" else "Téléchargement hors-ligne",
            url = uriStr,
            quality = 1080,
            isLive = false,
        )
        onPlaySession(
            PlaySession(
                title = entry.title,
                subtitle = entry.subtitle,
                apiName = if (entry.isRecording) "DVR" else "Hors-ligne",
                itemUrl = uriStr,
                posterUrl = entry.posterUrl,
                type = TvType.Movie,
                episodeData = uriStr,
                links = listOf(link),
                isLive = false,
            ),
        )
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Téléchargements & DVR", onBack = onBack) {
            DownloadsFilter.entries.forEach { f ->
                TvFilterPill(f.label, selected = filter == f, onClick = { filter = f })
            }
        }

        if (active.isEmpty() && filteredSaved.isEmpty()) {
            MessageBox(
                "Aucun fichier hors-ligne",
                "Téléchargez un film ou épisode depuis sa fiche Détails, ou enregistrez une chaîne en direct avec le bouton REC du lecteur.",
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 32.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (active.isNotEmpty()) {
                    item(key = "hdr-active") {
                        Text("En cours (${active.size})", style = MaterialTheme.typography.titleMedium, color = CsColors.Primary)
                    }
                    items(active, key = { "act:${it.id}" }) { job ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(CsColors.Surface)
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Icon(Icons.Default.Download, null, tint = CsColors.Primary, modifier = Modifier.size(28.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(job.title, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                job.subtitle?.let { Text(it, color = CsColors.TextMuted, fontSize = 12.sp, maxLines = 1) }
                                LinearProgressIndicator(
                                    progress = { job.progress },
                                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                                    color = CsColors.Primary,
                                    trackColor = Color.White.copy(alpha = 0.16f),
                                )
                                Text(
                                    "${job.status} · ${formatFileSize(job.bytesDownloaded)}" +
                                        if (job.totalBytes > 0) " / ${formatFileSize(job.totalBytes)}" else "",
                                    color = CsColors.TextMuted,
                                    fontSize = 11.sp,
                                )
                            }
                            TvFocusBox(
                                onClick = { TvDownloadManager.togglePause(job.id) },
                                shape = CircleShape,
                                modifier = Modifier.size(38.dp),
                            ) {
                                Icon(if (job.paused) Icons.Default.PlayArrow else Icons.Default.Pause, "Pause", tint = Color.White, modifier = Modifier.size(19.dp))
                            }
                            TvFocusBox(
                                onClick = { TvDownloadManager.cancel(job.id); onToast("Téléchargement annulé") },
                                shape = CircleShape,
                                modifier = Modifier.size(38.dp),
                            ) {
                                Icon(Icons.Default.Close, "Annuler", tint = CsColors.Error, modifier = Modifier.size(19.dp))
                            }
                        }
                    }
                }

                if (filteredSaved.isNotEmpty()) {
                    item(key = "hdr-saved") {
                        Text("Disponibles hors-ligne (${filteredSaved.size})", style = MaterialTheme.typography.titleMedium, color = Color.White, modifier = Modifier.padding(top = 6.dp))
                    }
                    items(filteredSaved, key = { "sv:${it.id}" }) { entry ->
                        val dateStr = remember(entry.createdAt) {
                            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(entry.createdAt))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TvFocusBox(
                                onClick = { playOffline(entry) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                containerColor = CsColors.Surface,
                                focusScale = 1.015f,
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    Box(
                                        Modifier.width(108.dp).height(64.dp).clip(RoundedCornerShape(8.dp)).background(CsColors.SurfaceHigh),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (!entry.posterUrl.isNullOrBlank()) {
                                            AsyncImage(entry.posterUrl, entry.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                        } else {
                                            Icon(
                                                if (entry.isRecording) Icons.Default.FiberManualRecord else Icons.Default.Download,
                                                null,
                                                tint = if (entry.isRecording) CsColors.Error else CsColors.Primary,
                                                modifier = Modifier.size(26.dp),
                                            )
                                        }
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(entry.title, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            androidx.compose.material3.Text(
                                                if (entry.isRecording) "DVR" else "HORS-LIGNE",
                                                color = Color.White,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(if (entry.isRecording) CsColors.Error else CsColors.Primary)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                        val details = listOfNotNull(
                                            entry.subtitle?.takeIf { it.isNotBlank() },
                                            formatFileSize(entry.sizeBytes),
                                            if (entry.durationSec > 0) formatTimeSec(entry.durationSec) else null,
                                            dateStr,
                                        ).joinToString(" · ")
                                        Text(details, color = CsColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Icon(Icons.Default.PlayArrow, "Lire", tint = Color.White, modifier = Modifier.size(24.dp))
                                }
                            }
                            TvFocusBox(
                                onClick = {
                                    TvDownloadManager.deleteEntry(entry)
                                    onToast("Supprimé : ${entry.title}")
                                },
                                shape = CircleShape,
                                containerColor = CsColors.Surface,
                                focusedColor = CsColors.Error,
                                modifier = Modifier.size(42.dp),
                            ) {
                                Icon(Icons.Default.Delete, "Supprimer", tint = CsColors.Error, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
