package com.vagosolutions.doomwallpaper

import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DevicesFold
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vagosolutions.doomwallpaper.ui.theme.DoomWallpaperTheme
import com.vagosolutions.doomwallpaper.ui.theme.EmberAmber
import com.vagosolutions.doomwallpaper.ui.theme.HellfireCrimson
import com.vagosolutions.doomwallpaper.ui.theme.PhosphorGreen
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_FORCE_FULL_DASHBOARD = "com.vagosolutions.doomwallpaper.EXTRA_FORCE_FULL_DASHBOARD"
    }

    private var forceFullDashboardRequest by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        forceFullDashboardRequest = intent?.getBooleanExtra(EXTRA_FORCE_FULL_DASHBOARD, false) == true
        enableEdgeToEdge()
        setContent {
            DoomWallpaperTheme {
                DoomCompanionScreen(
                    forceFullDashboardRequested = forceFullDashboardRequest,
                    onConsumeForceFullDashboard = { forceFullDashboardRequest = false }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_FORCE_FULL_DASHBOARD, false)) {
            forceFullDashboardRequest = true
        }
    }
}

@Composable
fun DoomCompanionScreen(
    forceFullDashboardRequested: Boolean = false,
    onConsumeForceFullDashboard: () -> Unit = {},
    viewModel: DoomPreviewViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showCreditsDialog by remember { mutableStateOf(false) }
    var showCoverDeployDialog by remember { mutableStateOf(false) }
    var forceFullDashboardOnCover by remember { mutableStateOf(forceFullDashboardRequested) }
    LaunchedEffect(forceFullDashboardRequested) {
        if (forceFullDashboardRequested) {
            forceFullDashboardOnCover = true
            onConsumeForceFullDashboard()
        }
    }
    val pickerUnavailableMsg = stringResource(R.string.wallpaper_picker_unavailable)
    val widgetPinRequestedMsg = stringResource(R.string.widget_pin_requested)
    val widgetPinManualHint = stringResource(R.string.widget_pin_manual_hint)
    val coverLaunchedMsg = stringResource(R.string.cover_screen_launched_msg)
    val wadPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importLocalWad(uri)
        }
    }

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

    val launchWallpaperPicker: () -> Unit = {
        val component = ComponentName(context, DoomWallpaperService::class.java)
        val directIntent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
            putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, component)
        }
        try {
            context.startActivity(directIntent)
        } catch (_: ActivityNotFoundException) {
            try {
                context.startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
            } catch (_: ActivityNotFoundException) {
                scope.launch {
                    snackbarHostState.showSnackbar(pickerUnavailableMsg)
                }
            }
        }
    }

    val pinLiveWidget: () -> Unit = {
        val mgr = AppWidgetManager.getInstance(context)
        val provider = ComponentName(context, DoomLiveWidgetProvider::class.java)
        val pinned = try {
            if (mgr.isRequestPinAppWidgetSupported) {
                mgr.requestPinAppWidget(provider, null, null)
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
        scope.launch {
            snackbarHostState.showSnackbar(
                if (pinned) widgetPinRequestedMsg else widgetPinManualHint
            )
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF180A0A),
                            MaterialTheme.colorScheme.background
                        )
                    )
                )
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .widthIn(max = 1140.dp)
                    .fillMaxSize()
            ) {
                // Auto-switch into full-bleed Cover Screen Player when launched directly on a
                // Galaxy Z Flip Flex Window or Motorola Razr External Display
                val isCoverDisplay = CoverScreenHelper.isRunningOnSecondaryDisplay(context) ||
                    (maxWidth <= 420.dp && maxHeight <= 440.dp)
                BackHandler(enabled = isCoverDisplay && forceFullDashboardOnCover) {
                    forceFullDashboardOnCover = false
                }
                if (isCoverDisplay && !forceFullDashboardOnCover) {
                    FullBleedCoverPlayer(
                        uiState = uiState,
                        onViewportMeasured = viewModel::updateViewportSize,
                        onNextMap = {
                            val nextIdx = (uiState.missionIndex + 1) % uiState.missionCodes.size.coerceAtLeast(1)
                            viewModel.selectMission(nextIdx)
                        },
                        onReset = viewModel::resetSimulation,
                        onToggleHud = viewModel::toggleHudOverlay,
                        onExpandFullControls = { forceFullDashboardOnCover = true }
                    )
                    return@BoxWithConstraints
                }

                val isCompactWidth = maxWidth < 380.dp
                val isExpandedWidth = maxWidth >= 840.dp
                val isWide = (maxWidth > maxHeight && maxWidth >= 560.dp) || isExpandedWidth
                val outerPadH = when {
                    isCompactWidth -> 10.dp
                    isExpandedWidth -> 24.dp
                    else -> 16.dp
                }
                val outerPadV = if (maxHeight < 640.dp) 6.dp else 10.dp
                val sectionGap = if (isCompactWidth) 8.dp else 10.dp

                if (isWide) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = outerPadH, vertical = outerPadV),
                        horizontalArrangement = Arrangement.spacedBy(if (isExpandedWidth) 20.dp else 14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1.25f)
                                .fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HeaderSection(
                                uiState = uiState,
                                compact = false,
                                onOpenRequirements = viewModel::openRequirementsMenu
                            )
                            MissionStrip(
                                missionCodes = uiState.missionCodes,
                                selectedIndex = uiState.missionIndex,
                                onSelectMission = viewModel::selectMission
                            )
                            LiveViewportCard(
                                uiState = uiState,
                                onReset = viewModel::resetSimulation,
                                onViewportMeasured = viewModel::updateViewportSize,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            )
                        }
                        Column(
                            modifier = Modifier
                                .weight(0.95f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(sectionGap)
                        ) {
                            MissionObjectiveCard(uiState = uiState)
                            TelemetryCard(uiState = uiState)
                            FreedoomAssetsCard(
                                uiState = uiState,
                                onSyncFreedoom1 = { viewModel.syncFreedoomRepo(1) },
                                onSyncFreedoom2 = { viewModel.syncFreedoomRepo(2) },
                                onImportWad = { wadPickerLauncher.launch(arrayOf("*/*")) },
                                onResetPack = viewModel::resetGraphicsPack,
                                onOpenRequirements = viewModel::openRequirementsMenu
                            )
                            ControlsRow(
                                showHud = uiState.showHudOverlay,
                                showDepth = uiState.showDepthTensor,
                                showNavMesh = uiState.showNavMeshOverlay,
                                gzdoomEnhanced = uiState.gzdoomEnhanced,
                                onToggleHud = viewModel::toggleHudOverlay,
                                onToggleDepth = viewModel::toggleDepthTensor,
                                onToggleNavMesh = viewModel::toggleNavMeshOverlay,
                                onToggleGzdoom = viewModel::toggleGzdoomMode
                            )
                            PrimaryWallpaperCta(
                                onSetWallpaper = launchWallpaperPicker,
                                onAddWidget = pinLiveWidget,
                                onOpenCoverDeploy = { showCoverDeployDialog = true }
                            )
                            CreditsFooterButton(onClick = { showCreditsDialog = true })
                            Spacer(modifier = Modifier.height(4.dp))
                        }
                    }
                } else {
                    val maxPortraitH = (maxHeight * 0.44f).coerceAtLeast(210.dp).coerceAtMost(460.dp)
                    val portraitViewportHeight = (maxWidth * 0.72f)
                        .coerceIn(210.dp, maxPortraitH)
                    val pinCta = maxHeight >= 560.dp

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = outerPadH, vertical = outerPadV),
                        verticalArrangement = Arrangement.spacedBy(sectionGap)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(sectionGap)
                        ) {
                            HeaderSection(
                                uiState = uiState,
                                compact = isCompactWidth,
                                onOpenRequirements = viewModel::openRequirementsMenu
                            )
                            MissionStrip(
                                missionCodes = uiState.missionCodes,
                                selectedIndex = uiState.missionIndex,
                                onSelectMission = viewModel::selectMission
                            )
                            LiveViewportCard(
                                uiState = uiState,
                                onReset = viewModel::resetSimulation,
                                onViewportMeasured = viewModel::updateViewportSize,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(portraitViewportHeight)
                            )
                            MissionObjectiveCard(uiState = uiState)
                            TelemetryCard(uiState = uiState)
                            FreedoomAssetsCard(
                                uiState = uiState,
                                onSyncFreedoom1 = { viewModel.syncFreedoomRepo(1) },
                                onSyncFreedoom2 = { viewModel.syncFreedoomRepo(2) },
                                onImportWad = { wadPickerLauncher.launch(arrayOf("*/*")) },
                                onResetPack = viewModel::resetGraphicsPack,
                                onOpenRequirements = viewModel::openRequirementsMenu
                            )
                            ControlsRow(
                                showHud = uiState.showHudOverlay,
                                showDepth = uiState.showDepthTensor,
                                showNavMesh = uiState.showNavMeshOverlay,
                                gzdoomEnhanced = uiState.gzdoomEnhanced,
                                onToggleHud = viewModel::toggleHudOverlay,
                                onToggleDepth = viewModel::toggleDepthTensor,
                                onToggleNavMesh = viewModel::toggleNavMeshOverlay,
                                onToggleGzdoom = viewModel::toggleGzdoomMode
                            )
                            if (!pinCta) {
                                PrimaryWallpaperCta(
                                    onSetWallpaper = launchWallpaperPicker,
                                    onAddWidget = pinLiveWidget,
                                    onOpenCoverDeploy = { showCoverDeployDialog = true }
                                )
                            }
                            CreditsFooterButton(onClick = { showCreditsDialog = true })
                            Spacer(modifier = Modifier.height(4.dp))
                        }
                        if (pinCta) {
                            PrimaryWallpaperCta(
                                onSetWallpaper = launchWallpaperPicker,
                                onAddWidget = pinLiveWidget,
                                onOpenCoverDeploy = { showCoverDeployDialog = true }
                            )
                        }
                    }
                }
            }
        }
    }

    if (uiState.showRequirementsMenu || uiState.showStartupBriefing) {
        val isStartup = uiState.showStartupBriefing && !uiState.showRequirementsMenu
        AiRequirementsDialog(
            uiState = uiState,
            isStartupAlert = isStartup,
            onDismiss = {
                if (uiState.showStartupBriefing) viewModel.dismissStartupBriefing(true)
                if (uiState.showRequirementsMenu) viewModel.closeRequirementsMenu()
            },
            onImportWad = { wadPickerLauncher.launch(arrayOf("*/*")) },
            onSyncFreedoomPhase1 = { viewModel.syncFreedoomRepo(1) },
            onSyncFreedoomPhase2 = { viewModel.syncFreedoomRepo(2) },
            onToggleNavMeshOverlay = viewModel::toggleNavMeshOverlay
        )
    }

    if (showCreditsDialog) {
        CreditsDialog(onDismiss = { showCreditsDialog = false })
    }

    if (showCoverDeployDialog) {
        val env = remember(showCoverDeployDialog) { CoverScreenHelper.inspectEnvironment(context) }
        CoverScreenDeployDialog(
            env = env,
            onDismiss = { showCoverDeployDialog = false },
            onLaunchOnDisplay = { displayId ->
                val launched = CoverScreenHelper.launchCoverActivity(context, displayId)
                if (launched && displayId != null) {
                    scope.launch {
                        snackbarHostState.showSnackbar(coverLaunchedMsg)
                    }
                }
            },
            onSetWallpaper = launchWallpaperPicker,
            onAddWidget = pinLiveWidget
        )
    }
}

@Composable
private fun HeaderSection(
    uiState: DoomPreviewUiState,
    compact: Boolean,
    onOpenRequirements: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_launcher_art_1797097015088),
            contentDescription = stringResource(R.string.app_name),
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(if (compact) 38.dp else 44.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.model_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(R.string.ready_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = if (compact) 6.dp else 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(PhosphorGreen)
                )
                Text(
                    text = String.format(Locale.US, "%.1fms", uiState.latencyMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        IconButton(
            onClick = onOpenRequirements,
            modifier = Modifier
                .size(48.dp)
                .testTag("open_ai_requirements_button")
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = stringResource(R.string.ai_setup_button),
                tint = EmberAmber
            )
        }
    }
}

@Composable
private fun MissionStrip(
    missionCodes: List<String>,
    selectedIndex: Int,
    onSelectMission: (Int) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        missionCodes.forEachIndexed { idx, code ->
            val selected = idx == selectedIndex
            FilterChip(
                selected = selected,
                onClick = { onSelectMission(idx) },
                modifier = Modifier.testTag("mission_chip_${code.lowercase()}"),
                label = {
                    Text(
                        text = code,
                        style = MaterialTheme.typography.labelMedium
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    }
}

@Composable
private fun LiveViewportCard(
    uiState: DoomPreviewUiState,
    onReset: () -> Unit,
    onViewportMeasured: (Int, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = Color.Black,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        tonalElevation = 4.dp
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Memory,
                        contentDescription = null,
                        tint = HellfireCrimson,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = when {
                            uiState.showNavMeshOverlay -> stringResource(R.string.navmesh_map_label)
                            uiState.showDepthTensor -> stringResource(R.string.depth_map_label)
                            else -> "${uiState.missionCode} (${uiState.missionIndex + 1}/${uiState.missionCodes.size}) • ${uiState.missionTitle.uppercase()}"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${uiState.frameWidth}x${uiState.frameHeight}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                IconButton(
                    onClick = onReset,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("reset_simulation_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.reset_run),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color.Black)
                    .onSizeChanged { size ->
                        if (size.width > 0 && size.height > 0) {
                            onViewportMeasured(size.width, size.height)
                        }
                    },
                contentAlignment = Alignment.Center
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

                if (uiState.showDepthTensor && uiState.depthGrid.size == ModelInferenceEngine.GRID_W * ModelInferenceEngine.GRID_H) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cols = ModelInferenceEngine.GRID_W
                        val rows = ModelInferenceEngine.GRID_H
                        val cellW = size.width / cols
                        val cellH = size.height / rows
                        for (r in 0 until rows) {
                            for (c in 0 until cols) {
                                val bin = uiState.depthGrid[r * cols + c]
                                val intensity = (1f - (bin / 15f)).coerceIn(0.05f, 1f)
                                drawRect(
                                    color = Color(
                                        red = intensity,
                                        green = intensity * 0.35f,
                                        blue = 0.08f,
                                        alpha = 0.72f
                                    ),
                                    topLeft = Offset(c * cellW, r * cellH),
                                    size = Size(cellW + 0.5f, cellH + 0.5f)
                                )
                            }
                        }
                    }
                }

                val navOverlay = uiState.navOverlayData
                if (uiState.showNavMeshOverlay && navOverlay != null && navOverlay.mapW > 0 && navOverlay.mapH > 0) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawRect(color = Color(0xBB0A0D10))
                        val pad = 12f
                        val availW = (size.width - pad * 2).coerceAtLeast(10f)
                        val availH = (size.height - pad * 2).coerceAtLeast(10f)
                        val cellPx = minOf(availW / navOverlay.mapW, availH / navOverlay.mapH)
                        val offX = (size.width - cellPx * navOverlay.mapW) * 0.5f
                        val offY = (size.height - cellPx * navOverlay.mapH) * 0.5f

                        for (r in 0 until navOverlay.mapH) {
                            for (c in 0 until navOverlay.mapW) {
                                val code = navOverlay.cellLayers[r * navOverlay.mapW + c].toInt()
                                if (code == 0) continue
                                val col = when (code) {
                                    1 -> Color(0xCC22C55E) // L2 open centerline
                                    2 -> Color(0xCC14B8A6) // L2 mid clearance
                                    3 -> Color(0xCC475569) // L2 wall-hug edge
                                    4 -> Color(0xEEFFB300) // L4 door portal
                                    5 -> Color(0xEEEF4444) // L3 hazard (nukage/barrel)
                                    6 -> Color(0xEEA855F7) // L3 chokepoint
                                    else -> Color(0x88334155)
                                }
                                drawRect(
                                    color = col,
                                    topLeft = Offset(offX + c * cellPx, offY + r * cellPx),
                                    size = Size(cellPx - 0.5f, cellPx - 0.5f)
                                )
                            }
                        }

                        // L5 Active Dijkstra path cells
                        for (cell in navOverlay.pathCells) {
                            val pr = cell / navOverlay.mapW
                            val pc = cell % navOverlay.mapW
                            drawRect(
                                color = Color(0xFFFACC15),
                                topLeft = Offset(offX + (pc + 0.22f) * cellPx, offY + (pr + 0.22f) * cellPx),
                                size = Size(cellPx * 0.56f, cellPx * 0.56f)
                            )
                        }

                        // Current goal marker
                        drawCircle(
                            color = Color(0xFF39FF6E),
                            radius = (cellPx * 0.45f).coerceAtLeast(3.5f),
                            center = Offset(offX + navOverlay.goalX * cellPx, offY + navOverlay.goalY * cellPx)
                        )
                        // Autonomous AI marine marker
                        drawCircle(
                            color = Color(0xFF38BDF8),
                            radius = (cellPx * 0.52f).coerceAtLeast(4f),
                            center = Offset(offX + navOverlay.playerX * cellPx, offY + navOverlay.playerY * cellPx)
                        )
                    }
                    Text(
                        text = "L1-L6 NAVMESH • GREEN=CENTER • AMBER=DOOR • RED=HAZARD • GOLD=PATH",
                        style = MaterialTheme.typography.labelSmall,
                        color = PhosphorGreen,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(6.dp)
                            .background(Color(0xCC000000), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                if (uiState.showHudOverlay) {
                    val msText = String.format(Locale.US, "%.1f", uiState.latencyMs)
                    val actText = uiState.activeAction.joinToString(separator = "", prefix = "[", postfix = "]")
                    Text(
                        text = "${uiState.missionCode} • ${uiState.activeWeaponLabel} • ${uiState.delegateName} (${msText}ms) $actText",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFFF453A),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .background(Color(0xAA000000), RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MissionObjectiveCard(uiState: DoomPreviewUiState) {
    val keysDone = uiState.keycardsTotal == 0 || uiState.keycardsCollected >= uiState.keycardsTotal
    val killsDone = uiState.missionKills >= uiState.requiredKills

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Flag,
                        contentDescription = null,
                        tint = EmberAmber,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = uiState.objectiveSummary,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    color = if (uiState.exitUnlocked) {
                        Color(0xFF0E331A)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(
                        1.dp,
                        if (uiState.exitUnlocked) PhosphorGreen else MaterialTheme.colorScheme.outline
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (uiState.exitUnlocked) Icons.Default.CheckCircle else Icons.Default.Lock,
                            contentDescription = null,
                            tint = if (uiState.exitUnlocked) PhosphorGreen else EmberAmber,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = if (uiState.exitUnlocked) {
                                stringResource(R.string.exit_open)
                            } else {
                                stringResource(R.string.exit_locked)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (uiState.exitUnlocked) PhosphorGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (uiState.keycardsTotal > 0) {
                    ObjectiveProgressItem(
                        done = keysDone,
                        text = "Keycards ${uiState.keycardsCollected}/${uiState.keycardsTotal}"
                    )
                }
                ObjectiveProgressItem(
                    done = killsDone,
                    text = "Hostiles ${uiState.missionKills}/${uiState.requiredKills}"
                )
                ObjectiveProgressItem(
                    done = uiState.exitUnlocked,
                    text = "Exit Portal"
                )
            }
        }
    }
}

@Composable
private fun ObjectiveProgressItem(
    done: Boolean,
    text: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = if (done) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (done) PhosphorGreen else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (done) PhosphorGreen else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun TelemetryCard(uiState: DoomPreviewUiState) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val isVeryNarrow = maxWidth < 290.dp
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatChip(label = "HP", value = "${uiState.health}%", accent = HellfireCrimson, modifier = Modifier.weight(1f))
                    StatChip(label = "AMMO", value = "${uiState.ammo}", accent = EmberAmber, modifier = Modifier.weight(1f))
                    StatChip(label = "ARMOR", value = "${uiState.armor}%", accent = Color(0xFF4BA3FF), modifier = Modifier.weight(1f))
                    StatChip(label = "KILLS", value = "${uiState.kills}", accent = PhosphorGreen, modifier = Modifier.weight(1f))
                }

                val actionLabels = listOf(
                    stringResource(R.string.action_shoot),
                    stringResource(R.string.action_forward),
                    stringResource(R.string.action_left),
                    stringResource(R.string.action_right)
                )
                if (isVeryNarrow) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ActionProbPill(actionLabels[0], uiState.activeAction.getOrElse(0) { 0 } == 1, uiState.actionProbs.getOrElse(0) { 0f }, Modifier.weight(1f))
                            ActionProbPill(actionLabels[1], uiState.activeAction.getOrElse(1) { 0 } == 1, uiState.actionProbs.getOrElse(1) { 0f }, Modifier.weight(1f))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ActionProbPill(actionLabels[2], uiState.activeAction.getOrElse(2) { 0 } == 1, uiState.actionProbs.getOrElse(2) { 0f }, Modifier.weight(1f))
                            ActionProbPill(actionLabels[3], uiState.activeAction.getOrElse(3) { 0 } == 1, uiState.actionProbs.getOrElse(3) { 0f }, Modifier.weight(1f))
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        actionLabels.forEachIndexed { idx, label ->
                            ActionProbPill(
                                label = label,
                                active = uiState.activeAction.getOrElse(idx) { 0 } == 1,
                                prob = uiState.actionProbs.getOrElse(idx) { 0f },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionProbPill(
    label: String,
    active: Boolean,
    prob: Float,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = if (active) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (active) HellfireCrimson else MaterialTheme.colorScheme.outline
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (active) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            LinearProgressIndicator(
                progress = { prob.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = if (active) HellfireCrimson else EmberAmber,
                trackColor = Color(0xFF2B2020)
            )
        }
    }
}

@Composable
private fun StatChip(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = accent,
            maxLines = 1,
            softWrap = false
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ControlsRow(
    showHud: Boolean,
    showDepth: Boolean,
    showNavMesh: Boolean,
    gzdoomEnhanced: Boolean,
    onToggleHud: () -> Unit,
    onToggleDepth: () -> Unit,
    onToggleNavMesh: () -> Unit,
    onToggleGzdoom: () -> Unit
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        FilterChip(
            selected = gzdoomEnhanced,
            onClick = onToggleGzdoom,
            modifier = Modifier.testTag("toggle_gzdoom_chip"),
            label = {
                Text(
                    text = stringResource(R.string.toggle_gzdoom),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = Color(0xFF0E331A),
                selectedLabelColor = PhosphorGreen,
                selectedLeadingIconColor = PhosphorGreen
            )
        )
        FilterChip(
            selected = showNavMesh,
            onClick = onToggleNavMesh,
            modifier = Modifier.testTag("toggle_navmesh_chip"),
            label = {
                Text(
                    text = stringResource(R.string.toggle_navmesh),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Layers,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = Color(0xFF0E331A),
                selectedLabelColor = PhosphorGreen,
                selectedLeadingIconColor = PhosphorGreen
            )
        )
        FilterChip(
            selected = showHud,
            onClick = onToggleHud,
            modifier = Modifier.testTag("toggle_hud_chip"),
            label = {
                Text(
                    text = stringResource(R.string.toggle_hud),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = if (showHud) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                selectedLeadingIconColor = HellfireCrimson
            )
        )
        FilterChip(
            selected = showDepth,
            onClick = onToggleDepth,
            modifier = Modifier.testTag("toggle_depth_chip"),
            label = {
                Text(
                    text = stringResource(R.string.toggle_depth),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.GridOn,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                selectedLeadingIconColor = EmberAmber
            )
        )
    }
}

@Composable
private fun FreedoomAssetsCard(
    uiState: DoomPreviewUiState,
    onSyncFreedoom1: () -> Unit,
    onSyncFreedoom2: () -> Unit,
    onImportWad: () -> Unit,
    onResetPack: () -> Unit,
    onOpenRequirements: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val useStackedActions = maxWidth < 340.dp
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.freedoom_card_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        color = if (uiState.isExternalGraphicsPack) Color(0xFF0E331A) else MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(
                            1.dp,
                            if (uiState.isExternalGraphicsPack) PhosphorGreen else MaterialTheme.colorScheme.outline
                        ),
                        modifier = Modifier.widthIn(max = 172.dp)
                    ) {
                        Text(
                            text = "${uiState.graphicsPackName} • ${uiState.missionCodes.size}m",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (uiState.isExternalGraphicsPack) PhosphorGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Text(
                    text = uiState.graphicsSyncMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (uiState.graphicsSyncInProgress) {
                    LinearProgressIndicator(
                        progress = { uiState.graphicsSyncProgress.coerceIn(0.02f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = PhosphorGreen,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                }

                if (useStackedActions) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = onImportWad,
                                enabled = !uiState.graphicsSyncInProgress,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("import_wad_button"),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                border = BorderStroke(1.dp, EmberAmber.copy(alpha = 0.7f))
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    tint = EmberAmber,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.load_local_wad),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = EmberAmber,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (uiState.isExternalGraphicsPack) {
                                IconButton(
                                    onClick = onResetPack,
                                    enabled = !uiState.graphicsSyncInProgress,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("reset_graphics_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Restore,
                                        contentDescription = stringResource(R.string.reset_graphics_pack),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(
                                onClick = onSyncFreedoom1,
                                enabled = !uiState.graphicsSyncInProgress,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("sync_freedoom_button"),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudDownload,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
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
                                onClick = onSyncFreedoom2,
                                enabled = !uiState.graphicsSyncInProgress,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("sync_freedoom2_button"),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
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
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = onImportWad,
                            enabled = !uiState.graphicsSyncInProgress,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("import_wad_button"),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            border = BorderStroke(1.dp, EmberAmber.copy(alpha = 0.7f))
                        ) {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = null,
                                tint = EmberAmber,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.load_local_wad),
                                style = MaterialTheme.typography.labelSmall,
                                color = EmberAmber,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Button(
                            onClick = onSyncFreedoom1,
                            enabled = !uiState.graphicsSyncInProgress,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("sync_freedoom_button"),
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
                                modifier = Modifier.size(15.dp)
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
                            onClick = onSyncFreedoom2,
                            enabled = !uiState.graphicsSyncInProgress,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("sync_freedoom2_button"),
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

                        if (uiState.isExternalGraphicsPack) {
                            IconButton(
                                onClick = onResetPack,
                                enabled = !uiState.graphicsSyncInProgress,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("reset_graphics_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Restore,
                                    contentDescription = stringResource(R.string.reset_graphics_pack),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = onOpenRequirements,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("ai_setup_submenu_button"),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Icon(
                        imageVector = Icons.Default.Layers,
                        contentDescription = null,
                        tint = PhosphorGreen,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "${stringResource(R.string.ai_setup_button)} • ${uiState.navDiagnostics.walkableCells} NavCells",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun PrimaryWallpaperCta(
    onSetWallpaper: () -> Unit,
    onAddWidget: () -> Unit,
    onOpenCoverDeploy: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val stackButtons = maxWidth < 330.dp
            if (stackButtons) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onSetWallpaper,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 50.dp)
                            .testTag("set_live_wallpaper_button"),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(vertical = 12.dp, horizontal = 14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HellfireCrimson,
                            contentColor = Color.White
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Wallpaper,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.set_live_wallpaper),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    OutlinedButton(
                        onClick = onAddWidget,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 50.dp)
                            .testTag("add_live_widget_button"),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(vertical = 12.dp, horizontal = 14.dp),
                        border = BorderStroke(1.2.dp, PhosphorGreen.copy(alpha = 0.78f))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Widgets,
                            contentDescription = null,
                            tint = PhosphorGreen,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.add_live_widget),
                            style = MaterialTheme.typography.titleSmall,
                            color = PhosphorGreen,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onSetWallpaper,
                        modifier = Modifier
                            .weight(1.1f)
                            .defaultMinSize(minHeight = 50.dp)
                            .testTag("set_live_wallpaper_button"),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(vertical = 12.dp, horizontal = 12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HellfireCrimson,
                            contentColor = Color.White
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Wallpaper,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.set_live_wallpaper),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    OutlinedButton(
                        onClick = onAddWidget,
                        modifier = Modifier
                            .weight(0.95f)
                            .defaultMinSize(minHeight = 50.dp)
                            .testTag("add_live_widget_button"),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(vertical = 12.dp, horizontal = 12.dp),
                        border = BorderStroke(1.2.dp, PhosphorGreen.copy(alpha = 0.78f))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Widgets,
                            contentDescription = null,
                            tint = PhosphorGreen,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.add_live_widget),
                            style = MaterialTheme.typography.titleSmall,
                            color = PhosphorGreen,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        OutlinedButton(
            onClick = onOpenCoverDeploy,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("deploy_cover_screen_button"),
            shape = RoundedCornerShape(14.dp),
            contentPadding = PaddingValues(vertical = 10.dp, horizontal = 14.dp),
            border = BorderStroke(1.1.dp, EmberAmber.copy(alpha = 0.72f))
        ) {
            Icon(
                imageVector = Icons.Default.DevicesFold,
                contentDescription = null,
                tint = EmberAmber,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.cover_screen_button),
                style = MaterialTheme.typography.titleSmall,
                color = EmberAmber,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CreditsFooterButton(onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("open_credits_button"),
        shape = RoundedCornerShape(10.dp)
    ) {
        Icon(
            imageVector = Icons.Default.Gavel,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.credits_button),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
