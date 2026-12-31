package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.domain.DownloadState
import com.example.domain.RemoteUpdateInfo
import com.example.ui.theme.LocalCompliancePalette
import java.util.Locale

@Composable
fun AppUpdateDialog(
    update: RemoteUpdateInfo,
    downloadState: DownloadState,
    onUpdateNow: () -> Unit,
    onRetryInstall: () -> Unit,
    onDismiss: () -> Unit
) {
    val p = LocalCompliancePalette.current
    val isDownloading = downloadState is DownloadState.Downloading
    val canDismiss = !update.forceUpdate && !isDownloading

    val notesLines = update.releaseNotes
        .lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() }

    Dialog(
        onDismissRequest = { if (canDismiss) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = canDismiss,
            dismissOnClickOutside = canDismiss,
            usePlatformDefaultWidth = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(if (p.isDark) Color(0xFF111623) else Color.White)
                .border(1.dp, p.borderBottom, RoundedCornerShape(24.dp))
                .padding(22.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(p.tangerine.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = "Update available",
                            tint = p.tangerine,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column {
                        Text(
                            text = if (update.forceUpdate) "Required Update Available" else "Update Available",
                            color = p.textPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "JC-BEST Compliance",
                            color = p.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                // Version jump badge
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(p.trackFill)
                        .border(1.dp, p.borderBottom, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "v${update.currentVersion} (${update.currentVersionCode})",
                        color = p.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(10.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = null,
                        tint = p.tangerine,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(p.tangerine.copy(alpha = 0.16f))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "v${update.latestVersion} (${update.versionCode})",
                            color = p.tangerine,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }

                if (notesLines.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "WHAT'S NEW",
                            color = p.textPrimary,
                            fontSize = 11.sp,
                            letterSpacing = 0.8.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Column(
                            modifier = Modifier
                                .heightIn(max = 160.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            notesLines.forEach { line ->
                                Text(
                                    text = if (line.startsWith("-") || line.startsWith("•")) line else "• $line",
                                    color = p.textSecondary,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                    }
                }

                when (downloadState) {
                    is DownloadState.Downloading -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            LinearProgressIndicator(
                                progress = {
                                    if (downloadState.totalMb > 0f) {
                                        (downloadState.percent / 100f).coerceIn(0f, 1f)
                                    } else {
                                        0.15f
                                    }
                                },
                                color = p.tangerine,
                                trackColor = p.trackFill,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(999.dp))
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                val sizeText = if (downloadState.totalMb > 0f) {
                                    String.format(
                                        Locale.US,
                                        "%.1f MB / %.1f MB",
                                        downloadState.downloadedMb,
                                        downloadState.totalMb
                                    )
                                } else {
                                    String.format(Locale.US, "Downloading %.1f MB...", downloadState.downloadedMb)
                                }
                                Text(
                                    text = sizeText,
                                    color = p.textSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${downloadState.percent}%",
                                    color = p.tangerine,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }
                    is DownloadState.NeedsPermission -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(p.tangerine.copy(alpha = 0.12f))
                                .border(1.dp, p.tangerine.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                .padding(12.dp)
                        ) {
                            Text(
                                text = "Allow \"Install unknown apps\" for JC-BEST Compliance in Settings, then return here to finish updating.",
                                color = p.tangerine,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    is DownloadState.Error -> {
                        Text(
                            text = downloadState.message,
                            color = p.rose,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    is DownloadState.ReadyToInstall -> {
                        Text(
                            text = "Update downloaded and ready to install.",
                            color = p.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    DownloadState.Idle -> Unit
                }

                if (!isDownloading) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (!update.forceUpdate) {
                            OutlinedButton(
                                onClick = onDismiss,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp)
                            ) {
                                Text(
                                    text = "Later",
                                    color = p.textSecondary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        Button(
                            onClick = {
                                when (downloadState) {
                                    is DownloadState.ReadyToInstall,
                                    is DownloadState.NeedsPermission -> onRetryInstall()
                                    else -> onUpdateNow()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = p.tangerine,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(if (update.forceUpdate) 1f else 1.8f)
                                .height(46.dp)
                        ) {
                            Text(
                                text = when (downloadState) {
                                    is DownloadState.ReadyToInstall,
                                    is DownloadState.NeedsPermission -> "Install Update"
                                    is DownloadState.Error -> "Retry"
                                    else -> "Update Now"
                                },
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }
            }
        }
    }
}
