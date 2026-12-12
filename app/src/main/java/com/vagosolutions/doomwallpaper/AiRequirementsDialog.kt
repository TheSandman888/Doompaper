package com.vagosolutions.doomwallpaper

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vagosolutions.doomwallpaper.ui.theme.EmberAmber
import com.vagosolutions.doomwallpaper.ui.theme.HellfireCrimson
import com.vagosolutions.doomwallpaper.ui.theme.PhosphorGreen
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiRequirementsDialog(
    uiState: DoomPreviewUiState,
    isStartupAlert: Boolean,
    onDismiss: () -> Unit,
    onImportWad: () -> Unit,
    onSyncFreedoomPhase1: () -> Unit,
    onSyncFreedoomPhase2: () -> Unit,
    onToggleNavMeshOverlay: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            val isCompactDialog = maxWidth < 380.dp
            val dialogMaxW = (maxWidth * 0.96f).coerceAtMost(580.dp)
            val dialogMaxH = (maxHeight * 0.92f).coerceAtMost(720.dp)
            val contentPad = if (isCompactDialog) 12.dp else 16.dp

            Surface(
                modifier = Modifier
                    .widthIn(max = dialogMaxW)
                    .fillMaxWidth()
                    .heightIn(max = dialogMaxH)
                    .testTag("ai_requirements_dialog"),
                color = Color(0xFF141112),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                tonalElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(contentPad),
                    verticalArrangement = Arrangement.spacedBy(if (isCompactDialog) 10.dp else 12.dp)
                ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isStartupAlert) {
                                stringResource(R.string.ai_briefing_title)
                            } else {
                                stringResource(R.string.ai_requirements_title)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.ai_requirements_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("close_ai_requirements_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.close_dialog),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 1. Game Data (BYO WAD or Freedoom)
                    RequirementSectionCard(
                        icon = Icons.Default.FolderOpen,
                        iconTint = EmberAmber,
                        title = "1. Campaign WAD File (BYO or Open-Source)",
                        statusText = if (uiState.isExternalGraphicsPack) {
                            "${uiState.missionCodes.size} MAPS"
                        } else {
                            "BUILT-IN (${uiState.missionCodes.size})"
                        },
                        statusColor = if (uiState.isExternalGraphicsPack) PhosphorGreen else EmberAmber,
                        body = "Bring your own compatible classic .WAD file (episode or 32-map campaigns), or download free open-source Freedoom Phase 1 & 2. The engine parses PLAYPAL, TEXTURE1, FLATS, SPRITES, THINGS, LINEDEFS, SECTORS, and STBAR automatically."
                    ) {
                        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                            val stackDialogActions = maxWidth < 310.dp
                            if (stackDialogActions) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            onDismiss()
                                            onImportWad()
                                        },
                                        enabled = !uiState.graphicsSyncInProgress,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 46.dp)
                                            .testTag("dialog_import_wad_button"),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.FolderOpen,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = stringResource(R.string.load_local_wad),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Button(
                                            onClick = {
                                                onDismiss()
                                                onSyncFreedoomPhase1()
                                            },
                                            enabled = !uiState.graphicsSyncInProgress,
                                            modifier = Modifier
                                                .weight(1f)
                                                .defaultMinSize(minHeight = 46.dp)
                                                .testTag("dialog_freedoom1_button"),
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.CloudDownload,
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = stringResource(R.string.freedoom_phase1),
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Button(
                                            onClick = {
                                                onDismiss()
                                                onSyncFreedoomPhase2()
                                            },
                                            enabled = !uiState.graphicsSyncInProgress,
                                            modifier = Modifier
                                                .weight(1f)
                                                .defaultMinSize(minHeight = 46.dp)
                                                .testTag("dialog_freedoom2_button"),
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                            )
                                        ) {
                                            Text(
                                                text = stringResource(R.string.freedoom_phase2),
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            onDismiss()
                                            onImportWad()
                                        },
                                        enabled = !uiState.graphicsSyncInProgress,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 46.dp)
                                            .testTag("dialog_import_wad_button"),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.FolderOpen,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = stringResource(R.string.load_local_wad),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Button(
                                        onClick = {
                                            onDismiss()
                                            onSyncFreedoomPhase1()
                                        },
                                        enabled = !uiState.graphicsSyncInProgress,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 46.dp)
                                            .testTag("dialog_freedoom1_button"),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.CloudDownload,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = stringResource(R.string.freedoom_phase1),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Button(
                                        onClick = {
                                            onDismiss()
                                            onSyncFreedoomPhase2()
                                        },
                                        enabled = !uiState.graphicsSyncInProgress,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 46.dp)
                                            .testTag("dialog_freedoom2_button"),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    ) {
                                        Text(
                                            text = stringResource(R.string.freedoom_phase2),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 2. Multi-Layer NavMesh Generation
                    val nav = uiState.navDiagnostics
                    RequirementSectionCard(
                        icon = Icons.Default.Layers,
                        iconTint = PhosphorGreen,
                        title = "2. 6-Layer NavMesh Generator",
                        statusText = String.format(Locale.US, "%.1f ms", nav.generationMs),
                        statusColor = PhosphorGreen,
                        body = "Rebuilt automatically on every map load so the AI navigates any WAD without getting trapped:\n" +
                            "• L1 Walkability & Sector-Height Passability\n" +
                            "• L2 Wall-Clearance Distance Field (centerline hugging)\n" +
                            "• L3 Hazard & Chokepoint Layer (Nukage + barrel blast zones)\n" +
                            "• L4 Connected Room Regions & Door Portals\n" +
                            "• L5 Cost-Weighted 8-Way Flow-Field Planner\n" +
                            "• L6 Funnel Smoother + 3-Tier Stuck Watchdog"
                    ) {
                        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                            if (maxWidth < 290.dp) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        MiniMetricBadge("Cells", "${nav.walkableCells}", Modifier.weight(1f))
                                        MiniMetricBadge("Doors", "${nav.doorPortals}", Modifier.weight(1f))
                                    }
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        MiniMetricBadge("Hazards", "${nav.hazardCells}", Modifier.weight(1f))
                                        MiniMetricBadge("Regions", "${nav.connectedRegions}", Modifier.weight(1f))
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    MiniMetricBadge("Cells", "${nav.walkableCells}", Modifier.weight(1f))
                                    MiniMetricBadge("Doors", "${nav.doorPortals}", Modifier.weight(1f))
                                    MiniMetricBadge("Hazards", "${nav.hazardCells}", Modifier.weight(1f))
                                    MiniMetricBadge("Regions", "${nav.connectedRegions}", Modifier.weight(1f))
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = {
                                onToggleNavMeshOverlay()
                                onDismiss()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("dialog_toggle_navmesh_button"),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(vertical = 8.dp),
                            border = BorderStroke(1.dp, PhosphorGreen.copy(alpha = 0.6f))
                        ) {
                            Icon(
                                imageVector = Icons.Default.Layers,
                                contentDescription = null,
                                tint = PhosphorGreen,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (uiState.showNavMeshOverlay) {
                                    "Hide Live NavMesh Overlay"
                                } else {
                                    "Inspect Live NavMesh Layers on Map"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = PhosphorGreen
                            )
                        }
                    }

                    // 3. Autonomous AI Brain & Vision
                    RequirementSectionCard(
                        icon = Icons.Default.Memory,
                        iconTint = HellfireCrimson,
                        title = "3. Automatic 1.3M AI & Hardware Acceleration",
                        statusText = uiState.delegateName,
                        statusColor = PhosphorGreen,
                        body = "Automatically runs the bundled 1.3M MultiVec neural model on your device's hardware NPU first (auto-failing over to FP16 GPU or CPU with zero setup), seamlessly fused with the 6-layer NavMesh, tactical looting, smart weapon switching (${uiState.activeWeaponLabel}), projectile dodging, and barrel chain-kills."
                    )

                    // 4. Hands-Free Campaign Auto-Start
                    RequirementSectionCard(
                        icon = Icons.Default.SportsEsports,
                        iconTint = Color(0xFF4BA3FF),
                        title = "4. AI-Only Auto-Start Campaign",
                        statusText = "MAP ${uiState.missionIndex + 1}/${uiState.missionCodes.size}",
                        statusColor = Color(0xFF4BA3FF),
                        body = "100% autonomous AI playback — no manual controls needed. The AI auto-starts at Map 1 on launch or whenever a new WAD is imported, clears keycards and hostiles, carries weapons across levels, and runs identically as your live wallpaper."
                    )

                    // 5. Permissions & Storage
                    RequirementSectionCard(
                        icon = Icons.Default.Security,
                        iconTint = PhosphorGreen,
                        title = "5. Zero Storage Permissions Needed",
                        statusText = "SAF READY",
                        statusColor = PhosphorGreen,
                        body = "Local .WAD files are imported safely through Android's system document picker into app-private storage (no broad file permissions). Internet is only used if you choose to download Freedoom from GitHub."
                    )
                }

                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("confirm_ai_requirements_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HellfireCrimson,
                        contentColor = Color.White
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.watch_ai_play),
                        style = MaterialTheme.typography.titleSmall
                    )
                }
                }
            }
        }
    }
}

@Composable
private fun RequirementSectionCard(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    statusText: String,
    statusColor: Color,
    body: String,
    extraContent: (@Composable () -> Unit)? = null
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(iconTint.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    color = statusColor.copy(alpha = 0.15f),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f)),
                    modifier = Modifier.widthIn(max = 152.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = statusColor,
                            modifier = Modifier.size(10.dp)
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (extraContent != null) {
                extraContent()
            }
        }
    }
}

@Composable
private fun MiniMetricBadge(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = PhosphorGreen
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
