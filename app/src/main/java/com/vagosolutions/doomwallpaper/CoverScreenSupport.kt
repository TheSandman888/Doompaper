package com.vagosolutions.doomwallpaper

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DevicesFold
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material.icons.filled.Widgets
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

data class CoverDisplayInfo(
    val displayId: Int,
    val name: String,
    val widthPx: Int,
    val heightPx: Int
)

data class FoldableEnvironment(
    val isFoldableDevice: Boolean,
    val deviceFamily: String,
    val secondaryDisplays: List<CoverDisplayInfo>
)

object CoverScreenHelper {

    fun inspectEnvironment(context: Context): FoldableEnvironment {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val secondary = mutableListOf<CoverDisplayInfo>()
        if (dm != null) {
            for (display in dm.displays) {
                if (display.displayId == Display.DEFAULT_DISPLAY) continue
                if (display.state == Display.STATE_OFF) continue
                val metrics = DisplayMetrics()
                @Suppress("DEPRECATION")
                display.getRealMetrics(metrics)
                if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                    secondary.add(
                        CoverDisplayInfo(
                            displayId = display.displayId,
                            name = display.name?.takeIf { it.isNotBlank() } ?: "External Display",
                            widthPx = metrics.widthPixels,
                            heightPx = metrics.heightPixels
                        )
                    )
                }
            }
        }

        val hasHinge = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)
        } else {
            false
        }
        val mfr = Build.MANUFACTURER.lowercase(Locale.US)
        val model = Build.MODEL.lowercase(Locale.US)
        val deviceFamily = when {
            mfr.contains("samsung") && (model.contains("flip") || model.contains("f7")) -> "Samsung Galaxy Z Flip"
            mfr.contains("samsung") && (model.contains("fold") || model.contains("f9")) -> "Samsung Galaxy Z Fold"
            mfr.contains("motorola") && model.contains("razr") -> "Motorola Razr"
            hasHinge -> "${Build.MANUFACTURER} Foldable"
            else -> "Flip & Dual-Display Ready"
        }
        val isFoldable = hasHinge ||
            model.contains("flip") ||
            model.contains("razr") ||
            model.contains("fold") ||
            secondary.isNotEmpty()

        return FoldableEnvironment(
            isFoldableDevice = isFoldable,
            deviceFamily = deviceFamily,
            secondaryDisplays = secondary
        )
    }

    fun isRunningOnSecondaryDisplay(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return try {
            val id = context.display?.displayId ?: Display.DEFAULT_DISPLAY
            id != Display.DEFAULT_DISPLAY
        } catch (_: Throwable) {
            false
        }
    }

    fun launchCoverActivity(context: Context, targetDisplayId: Int? = null): Boolean {
        val intent = Intent(context, CoverScreenActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (targetDisplayId != null && targetDisplayId != Display.DEFAULT_DISPLAY) {
                addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            }
        }
        return try {
            if (targetDisplayId != null && targetDisplayId != Display.DEFAULT_DISPLAY) {
                val opts = ActivityOptions.makeBasic().setLaunchDisplayId(targetDisplayId).toBundle()
                context.startActivity(intent, opts)
            } else {
                context.startActivity(intent)
            }
            true
        } catch (_: Throwable) {
            try {
                val fallback = Intent(context, CoverScreenActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
                true
            } catch (_: Throwable) {
                false
            }
        }
    }
}

@Composable
fun CoverScreenDeployDialog(
    env: FoldableEnvironment,
    onDismiss: () -> Unit,
    onLaunchOnDisplay: (Int?) -> Unit,
    onSetWallpaper: () -> Unit,
    onAddWidget: () -> Unit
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
            val isCompact = maxWidth < 380.dp
            val dialogMaxW = (maxWidth * 0.96f).coerceAtMost(560.dp)
            val dialogMaxH = (maxHeight * 0.92f).coerceAtMost(700.dp)

            Surface(
                modifier = Modifier
                    .widthIn(max = dialogMaxW)
                    .fillMaxWidth()
                    .heightIn(max = dialogMaxH)
                    .testTag("cover_screen_deploy_dialog"),
                color = Color(0xFF141112),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                tonalElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(if (isCompact) 12.dp else 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(EmberAmber.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DevicesFold,
                                    contentDescription = null,
                                    tint = EmberAmber,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.cover_screen_dialog_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = stringResource(R.string.cover_screen_dialog_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("close_cover_dialog_button")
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
                        // Detected display / foldable status pill
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(
                                1.dp,
                                if (env.secondaryDisplays.isNotEmpty() || env.isFoldableDevice) {
                                    PhosphorGreen.copy(alpha = 0.55f)
                                } else {
                                    MaterialTheme.colorScheme.outline
                                }
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = PhosphorGreen,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = env.deviceFamily,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Text(
                                    text = if (env.secondaryDisplays.isNotEmpty()) {
                                        val first = env.secondaryDisplays.first()
                                        "Active front/external display detected: ${first.name} (${first.widthPx}×${first.heightPx}). Tap below to deploy live gameplay directly onto it."
                                    } else {
                                        "Opted in for Android 15+ small cover screens, Samsung Flex Window sub-screen widgets, multi-display live wallpapers, and Motorola Razr external displays."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // Primary action buttons
                        val externalDisplay = env.secondaryDisplays.firstOrNull()
                        if (externalDisplay != null) {
                            Button(
                                onClick = {
                                    onDismiss()
                                    onLaunchOnDisplay(externalDisplay.displayId)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("launch_external_cover_button"),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(vertical = 12.dp, horizontal = 14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = HellfireCrimson,
                                    contentColor = Color.White
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DevicesFold,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "${stringResource(R.string.cover_screen_launch_external)} (${externalDisplay.widthPx}×${externalDisplay.heightPx})",
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Button(
                            onClick = {
                                onDismiss()
                                onLaunchOnDisplay(null)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("open_cover_mode_preview_button"),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (externalDisplay == null) HellfireCrimson else MaterialTheme.colorScheme.primaryContainer,
                                contentColor = if (externalDisplay == null) Color.White else MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Default.Fullscreen,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.cover_screen_preview_mode),
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onDismiss()
                                    onSetWallpaper()
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("cover_dialog_wallpaper_button"),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                border = BorderStroke(1.dp, EmberAmber.copy(alpha = 0.7f))
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Wallpaper,
                                    contentDescription = null,
                                    tint = EmberAmber,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.cover_screen_apply_wallpaper),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = EmberAmber,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    onDismiss()
                                    onAddWidget()
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("cover_dialog_widget_button"),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                border = BorderStroke(1.dp, PhosphorGreen.copy(alpha = 0.7f))
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Widgets,
                                    contentDescription = null,
                                    tint = PhosphorGreen,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.cover_screen_pin_widget),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = PhosphorGreen,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        // Device-specific quick guide cards
                        CoverGuideCard(
                            title = "Samsung Galaxy Z Flip (Flex Window)",
                            body = "• Flex Window Widget: Registered via Samsung sub_screen metadata — enable Doompaper Live View under Settings → Cover screen → Widgets.\n" +
                                "• Full 30 FPS Cover App: Add Doompaper in Settings → Advanced features → Labs (Apps on cover screen) or Good Lock MultiStar — it auto-switches to full-bleed cover gameplay.\n" +
                                "• Cover Live Wallpaper: Multi-display wallpaper support is enabled; choose Cover & Lock Screen in the wallpaper picker."
                        )

                        CoverGuideCard(
                            title = "Motorola Razr (External Display)",
                            body = "• Native External App: Add Doompaper to your Razr External Display Apps panel — Doompaper auto-detects the front display and launches edge-to-edge full-screen gameplay.\n" +
                                "• Cover Widget & Wallpaper: Pin Doompaper Live View to an External Display panel or apply Doompaper Live Wallpaper to your cover display."
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CoverGuideCard(title: String, body: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.PhoneAndroid,
                    contentDescription = null,
                    tint = EmberAmber,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
