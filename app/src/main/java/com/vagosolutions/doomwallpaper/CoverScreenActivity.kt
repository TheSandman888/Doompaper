package com.vagosolutions.doomwallpaper

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vagosolutions.doomwallpaper.ui.theme.DoomWallpaperTheme
import com.vagosolutions.doomwallpaper.ui.theme.EmberAmber
import com.vagosolutions.doomwallpaper.ui.theme.HellfireCrimson
import com.vagosolutions.doomwallpaper.ui.theme.PhosphorGreen
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Full-bleed edge-to-edge live DOOM AI player built specifically for clamshell foldable
 * cover screens (Samsung Galaxy Z Flip Flex Window, Motorola Razr External Display).
 *
 * Tap anywhere to reveal minimal floating controls (Next Map, Reset, HUD, Open Full App / Close).
 */
class CoverScreenActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        setContent {
            DoomWallpaperTheme {
                CoverScreenHost(
                    onOpenFullApp = {
                        val intent = Intent(this, MainActivity::class.java).apply {
                            putExtra(MainActivity.EXTRA_FORCE_FULL_DASHBOARD, true)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        }
                        startActivity(intent)
                        finish()
                    },
                    onClose = { finish() }
                )
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}

@Composable
private fun CoverScreenHost(
    viewModel: DoomPreviewViewModel = viewModel(),
    onOpenFullApp: () -> Unit,
    onClose: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.setPaused(false)
                Lifecycle.Event.ON_PAUSE -> viewModel.setPaused(true)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    FullBleedCoverPlayer(
        uiState = uiState,
        onViewportMeasured = viewModel::updateViewportSize,
        onNextMap = {
            val nextIdx = (uiState.missionIndex + 1) % uiState.missionCodes.size.coerceAtLeast(1)
            viewModel.selectMission(nextIdx)
        },
        onReset = viewModel::resetSimulation,
        onToggleHud = viewModel::toggleHudOverlay,
        onExpandFullControls = onOpenFullApp,
        onClose = onClose
    )
}

/**
 * Reusable full-bleed cover display gameplay view used both by CoverScreenActivity
 * and automatically by MainActivity when launched directly on a small foldable cover screen.
 */
@Composable
fun FullBleedCoverPlayer(
    uiState: DoomPreviewUiState,
    onViewportMeasured: (Int, Int) -> Unit,
    onNextMap: () -> Unit,
    onReset: () -> Unit,
    onToggleHud: () -> Unit,
    onExpandFullControls: () -> Unit,
    onClose: (() -> Unit)? = null
) {
    var controlsVisible by remember { mutableStateOf(true) }

    LaunchedEffect(controlsVisible) {
        if (controlsVisible) {
            delay(4000L)
            controlsVisible = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { size ->
                if (size.width > 0 && size.height > 0) {
                    onViewportMeasured(size.width, size.height)
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                controlsVisible = !controlsVisible
            }
            .testTag("cover_screen_viewport")
    ) {
        val frame = uiState.frameImage
        if (frame != null) {
            Image(
                bitmap = frame,
                contentDescription = stringResource(R.string.live_preview_label),
                contentScale = ContentScale.Crop,
                filterQuality = if (uiState.gzdoomEnhanced) FilterQuality.Low else FilterQuality.None,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (uiState.showHudOverlay) {
            val msText = String.format(Locale.US, "%.1f", uiState.latencyMs)
            Text(
                text = "${uiState.missionCode} • ${uiState.activeWeaponLabel} • ${msText}ms",
                style = MaterialTheme.typography.labelSmall,
                color = HellfireCrimson,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .safeDrawingPadding()
                    .padding(8.dp)
                    .background(Color(0xB3000000), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .safeDrawingPadding()
                .padding(horizontal = 10.dp, vertical = 10.dp)
        ) {
            Surface(
                color = Color(0xD9141010),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                tonalElevation = 6.dp
            ) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = onNextMap,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("cover_next_map_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipNext,
                            contentDescription = stringResource(R.string.cover_screen_next_map),
                            tint = PhosphorGreen
                        )
                    }
                    IconButton(
                        onClick = onToggleHud,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("cover_toggle_hud_button")
                    ) {
                        Icon(
                            imageVector = if (uiState.showHudOverlay) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                            contentDescription = stringResource(R.string.toggle_hud),
                            tint = EmberAmber
                        )
                    }
                    IconButton(
                        onClick = onReset,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("cover_reset_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.reset_run),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(
                        onClick = onExpandFullControls,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("cover_open_full_app_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.OpenInFull,
                            contentDescription = stringResource(R.string.cover_screen_full_app),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    if (onClose != null) {
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("cover_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.close_dialog),
                                tint = HellfireCrimson
                            )
                        }
                    }
                }
            }
        }
    }
}
