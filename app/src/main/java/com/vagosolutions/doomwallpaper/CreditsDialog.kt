package com.vagosolutions.doomwallpaper

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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

@Composable
fun CreditsDialog(
    onDismiss: () -> Unit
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
                    .testTag("credits_legal_dialog"),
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
                                text = stringResource(R.string.credits_dialog_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.credits_dialog_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("close_credits_dialog_button")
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
                        CreditSectionCard(
                            icon = Icons.Default.Public,
                            iconTint = PhosphorGreen,
                            title = "Freedoom Project",
                            badge = "BSD-3-Clause",
                            badgeColor = PhosphorGreen,
                            body = "Optional Phase 1 & Phase 2 campaign WADs are downloaded directly from github.com/freedoom/freedoom (not bundled in this APK).\n\nCopyright © 2001–2025 Contributors to the Freedoom project. All rights reserved. Redistributed under the 3-Clause BSD License."
                        )

                        CreditSectionCard(
                            icon = Icons.Default.Memory,
                            iconTint = EmberAmber,
                            title = "VAGO Solutions (MultiVec 1.3M)",
                            badge = "Apache-2.0",
                            badgeColor = EmberAmber,
                            body = "Includes the 1.3M-parameter MultiVec ModernBERT-Hash action-classification model weights (converted to LiteRT format) and 75-token character tokenizer by VAGO Solutions (huggingface.co/VAGOsolutions/SauerkrautLM-Doom-MultiVec-1.3M), licensed under the Apache License, Version 2.0."
                        )

                        CreditSectionCard(
                            icon = Icons.Default.Code,
                            iconTint = Color(0xFF4BA3FF),
                            title = "Open-Source Libraries",
                            badge = "Apache-2.0",
                            badgeColor = Color(0xFF4BA3FF),
                            body = "• AndroidX Core KTX, Activity Compose & Lifecycle Compose (The Android Open Source Project)\n" +
                                "• Jetpack Compose UI, Material 3 & Material Icons (The Android Open Source Project)\n" +
                                "• Google AI Edge LiteRT & LiteRT GPU (Google LLC)\n" +
                                "• Kotlin Standard Library & Compiler (JetBrains s.r.o. & contributors)\n\n" +
                                "All listed libraries are licensed under the Apache License, Version 2.0."
                        )

                        CreditSectionCard(
                            icon = Icons.Default.Gavel,
                            iconTint = HellfireCrimson,
                            title = "Non-Affiliation & WAD Notice",
                            badge = "DISCLAIMER",
                            badgeColor = HellfireCrimson,
                            body = "Doompaper is an independent, fan-made open-source project and is not affiliated with, endorsed by, or sponsored by id Software LLC, Bethesda Softworks LLC, or ZeniMax Media Inc. No proprietary commercial game files are bundled with this app; users importing local .wad files must provide their own legally obtained copy."
                        )
                    }

                    Button(
                        onClick = onDismiss,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dismiss_credits_button"),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Description,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.close_dialog),
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CreditSectionCard(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    badge: String,
    badgeColor: Color,
    body: String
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
                    color = badgeColor.copy(alpha = 0.15f),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
