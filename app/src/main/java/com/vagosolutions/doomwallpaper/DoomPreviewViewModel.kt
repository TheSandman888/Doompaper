package com.vagosolutions.doomwallpaper

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class DoomPreviewUiState(
    val frameImage: ImageBitmap? = null,
    val frameWidth: Int = DoomEngineSimulator.DEFAULT_WIDTH,
    val frameHeight: Int = DoomEngineSimulator.DEFAULT_HEIGHT,
    val frameNumber: Long = 0L,
    val delegateName: String = "Initializing...",
    val latencyMs: Double = 0.0,
    val activeAction: List<Int> = listOf(0, 0, 0, 0),
    val actionProbs: List<Float> = listOf(0f, 0f, 0f, 0f),
    val depthGrid: List<Float> = emptyList(),
    val health: Int = 100,
    val ammo: Int = 60,
    val armor: Int = 50,
    val kills: Int = 0,
    val missionIndex: Int = 0,
    val missionCode: String = "E1M1",
    val missionTitle: String = "Hangar",
    val missionCodes: List<String> = DoomMissionCatalog.missions.map { it.code },
    val objectiveSummary: String = "OBJ: Neutralize hostiles (0/3)",
    val keycardsCollected: Int = 0,
    val keycardsTotal: Int = 0,
    val missionKills: Int = 0,
    val requiredKills: Int = 3,
    val exitUnlocked: Boolean = false,
    val showHudOverlay: Boolean = true,
    val showDepthTensor: Boolean = false,
    val showNavMeshOverlay: Boolean = false,
    val gzdoomEnhanced: Boolean = true,
    val activeWeaponLabel: String = "PISTOL",
    val navDiagnostics: DoomNavMesh.NavMeshDiagnostics = DoomNavMesh.NavMeshDiagnostics(),
    val navOverlayData: DoomNavMesh.NavMeshOverlayData? = null,
    val showRequirementsMenu: Boolean = false,
    val showStartupBriefing: Boolean = false,
    val graphicsPackName: String = "Built-in Retro",
    val isExternalGraphicsPack: Boolean = false,
    val graphicsSyncInProgress: Boolean = false,
    val graphicsSyncProgress: Float = 0f,
    val graphicsSyncMessage: String = "Bring your own .WAD or sync open-source Freedoom (Phase 1 & 2)"
)

class DoomPreviewViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences(
        DoomWallpaperService.PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private val simulator = DoomEngineSimulator(application, "doom1.wad")
    private val inferenceEngine = ModelInferenceEngine(application)

    private var bitmaps = arrayOf(
        Bitmap.createBitmap(
            DoomEngineSimulator.DEFAULT_WIDTH,
            DoomEngineSimulator.DEFAULT_HEIGHT,
            Bitmap.Config.ARGB_8888
        ),
        Bitmap.createBitmap(
            DoomEngineSimulator.DEFAULT_WIDTH,
            DoomEngineSimulator.DEFAULT_HEIGHT,
            Bitmap.Config.ARGB_8888
        )
    )
    private var backIdx = 0

    private val initialGraphicsStatus = FreedoomRepoSync.currentStatus(application)
    private val initialGzdoom = prefs.getBoolean(DoomWallpaperService.KEY_GZDOOM_MODE, true).also {
        DoomRenderSettings.gzdoomEnhanced = it
    }
    private val _uiState = MutableStateFlow(
        DoomPreviewUiState(
            delegateName = inferenceEngine.activeDelegateName,
            showHudOverlay = prefs.getBoolean(DoomWallpaperService.KEY_SHOW_HUD, true),
            gzdoomEnhanced = initialGzdoom,
            showStartupBriefing = false,
            graphicsPackName = initialGraphicsStatus.packLabel,
            isExternalGraphicsPack = initialGraphicsStatus.isExternalPack,
            graphicsSyncMessage = initialGraphicsStatus.detail
        )
    )
    val uiState: StateFlow<DoomPreviewUiState> = _uiState.asStateFlow()

    companion object {
        private const val KEY_BRIEFING_SEEN = "ai_requirements_briefing_seen"
    }

    @Volatile
    private var paused = false

    private var lastHandledWidgetMapSeq = DoomLiveWidgetController.currentMissionAdvanceSeq()

    private val renderLoopJob = viewModelScope.launch(Dispatchers.Default) {
        var frameCounter = 0L
        while (isActive) {
            if (paused) {
                delay(80L)
                continue
            }
            val t0 = System.nanoTime()
            try {
                val widgetMapSeq = DoomLiveWidgetController.currentMissionAdvanceSeq()
                if (widgetMapSeq != lastHandledWidgetMapSeq) {
                    lastHandledWidgetMapSeq = widgetMapSeq
                    simulator.nextMission()
                }
                val frame = simulator.nextFrame()
                    val action = inferenceEngine.predict(
                        ascii = frame.asciiFrame,
                        depth = frame.depthBuffer,
                        objectiveBearingError = frame.objectiveBearingError,
                        movedLastStep = frame.movedLastStep,
                        centerWallDist = frame.centerWallDist,
                        leftWallDist = frame.leftWallDist,
                        rightWallDist = frame.rightWallDist,
                        waitingAtDoor = frame.waitingAtDoor,
                        stuckNudgeActive = frame.stuckNudgeActive,
                        combatTargetBearing = frame.combatTargetBearing,
                        hasCombatTarget = frame.hasCombatTarget,
                        combatTargetDist = frame.combatTargetDist
                    )
                    simulator.applyAction(action)
                    DoomLiveWidgetController.publishSharedFrame(getApplication(), frame)

                    var bmp = bitmaps[backIdx]
                    if (bmp.width != frame.width || bmp.height != frame.height) {
                        bmp = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
                        bitmaps[backIdx] = bmp
                    }
                    bmp.setPixels(
                        frame.argbPixels,
                        0,
                        frame.width,
                        0,
                        0,
                        frame.width,
                        frame.height
                    )
                    backIdx = 1 - backIdx
                    frameCounter++

                    val showDepth = _uiState.value.showDepthTensor
                    val depthCopy = if (showDepth) {
                        inferenceEngine.lastQuantizedDepth.toList()
                    } else {
                        emptyList()
                    }
                    val navOverlay = if (_uiState.value.showNavMeshOverlay) {
                        simulator.captureNavMeshOverlay()
                    } else {
                        null
                    }

                    val currentMissions = DoomMissionCatalog.missions
                    _uiState.update { state ->
                        val updatedMissionCodes = if (
                            state.missionCodes.size == currentMissions.size &&
                            state.missionCodes.getOrNull(frame.missionIndex) == frame.missionCode
                        ) {
                            state.missionCodes
                        } else {
                            currentMissions.map { it.code }
                        }
                        state.copy(
                            frameImage = bmp.asImageBitmap(),
                            frameWidth = frame.width,
                            frameHeight = frame.height,
                            frameNumber = frameCounter,
                            delegateName = inferenceEngine.activeDelegateName,
                            latencyMs = inferenceEngine.lastLatencyMs,
                            activeAction = action.toList(),
                            actionProbs = inferenceEngine.lastActionProbs.toList(),
                            depthGrid = depthCopy,
                            navOverlayData = navOverlay,
                            navDiagnostics = frame.navDiagnostics,
                            activeWeaponLabel = frame.activeWeaponLabel,
                            health = frame.health,
                            ammo = frame.ammo,
                            armor = frame.armor,
                            kills = frame.kills,
                            missionIndex = frame.missionIndex,
                            missionCode = frame.missionCode,
                            missionTitle = frame.missionTitle,
                            missionCodes = updatedMissionCodes,
                            objectiveSummary = frame.objectiveSummary,
                            keycardsCollected = frame.keycardsCollected,
                            keycardsTotal = frame.keycardsTotal,
                            missionKills = frame.missionKills,
                            requiredKills = frame.requiredKills,
                            exitUnlocked = frame.exitUnlocked
                        )
                    }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    android.util.Log.e("DoomPreviewVM", "Frame step failed", t)
                    delay(50L)
                }

            val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
            delay((33L - elapsedMs).coerceAtLeast(1L))
        }
    }

    init {
        DoomLiveWidgetController.ensureRunning(application, renderImmediately = false)
    }

    fun updateViewportSize(widthPx: Int, heightPx: Int) {
        simulator.setViewportSize(widthPx, heightPx, maxPixels = 68_000)
    }

    fun setPaused(isPaused: Boolean) {
        paused = isPaused
        if (isPaused) {
            DoomLiveWidgetController.onCompanionAppPaused(getApplication())
        } else {
            DoomWidgetLiveService.sync(getApplication())
        }
    }

    fun toggleHudOverlay() {
        val next = !_uiState.value.showHudOverlay
        prefs.edit().putBoolean(DoomWallpaperService.KEY_SHOW_HUD, next).apply()
        _uiState.update { it.copy(showHudOverlay = next) }
    }

    fun toggleDepthTensor() {
        _uiState.update { it.copy(showDepthTensor = !it.showDepthTensor) }
    }

    fun toggleNavMeshOverlay() {
        _uiState.update { it.copy(showNavMeshOverlay = !it.showNavMeshOverlay) }
    }

    fun openRequirementsMenu() {
        _uiState.update { it.copy(showRequirementsMenu = true) }
    }

    fun closeRequirementsMenu() {
        _uiState.update { it.copy(showRequirementsMenu = false) }
    }

    fun dismissStartupBriefing(dontShowAgain: Boolean = true) {
        if (dontShowAgain) {
            prefs.edit().putBoolean(KEY_BRIEFING_SEEN, true).apply()
        }
        _uiState.update { it.copy(showStartupBriefing = false) }
    }

    fun toggleGzdoomMode() {
        val next = !_uiState.value.gzdoomEnhanced
        DoomRenderSettings.gzdoomEnhanced = next
        prefs.edit().putBoolean(DoomWallpaperService.KEY_GZDOOM_MODE, next).apply()
        _uiState.update { it.copy(gzdoomEnhanced = next) }
    }

    fun selectMission(index: Int) {
        simulator.selectMission(index)
    }

    fun resetSimulation() {
        simulator.reset()
    }

    fun syncFreedoomRepo(phase: Int = 1) {
        if (_uiState.value.graphicsSyncInProgress) return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    graphicsSyncInProgress = true,
                    graphicsSyncProgress = 0.02f,
                    graphicsSyncMessage = "Connecting to github.com/freedoom/freedoom (Phase $phase)..."
                )
            }
            val result = FreedoomRepoSync.syncFromGitHub(getApplication(), phase = phase) { msg, prog ->
                _uiState.update {
                    it.copy(
                        graphicsSyncMessage = msg,
                        graphicsSyncProgress = prog
                    )
                }
            }
            if (result.success) {
                val status = FreedoomRepoSync.currentStatus(getApplication())
                _uiState.update {
                    it.copy(
                        graphicsSyncInProgress = false,
                        graphicsSyncProgress = 1f,
                        graphicsPackName = status.packLabel,
                        isExternalGraphicsPack = true,
                        missionCodes = DoomMissionCatalog.missions.map { m -> m.code },
                        graphicsSyncMessage =
                            "Auto-started ${result.loadedLevels}-map campaign (${result.loadedWalls} walls, ${result.loadedSprites} sprites)"
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        graphicsSyncInProgress = false,
                        graphicsSyncProgress = 0f,
                        graphicsSyncMessage = result.errorMessage ?: "Sync failed"
                    )
                }
            }
        }
    }

    fun importLocalWad(uri: Uri) {
        if (_uiState.value.graphicsSyncInProgress) return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    graphicsSyncInProgress = true,
                    graphicsSyncProgress = 0.5f,
                    graphicsSyncMessage = "Reading WAD levels & assets..."
                )
            }
            val result = FreedoomRepoSync.importLocalWad(getApplication(), uri)
            if (result.success) {
                _uiState.update {
                    it.copy(
                        graphicsSyncInProgress = false,
                        graphicsSyncProgress = 1f,
                        graphicsPackName = result.packLabel,
                        isExternalGraphicsPack = true,
                        missionCodes = DoomMissionCatalog.missions.map { m -> m.code },
                        graphicsSyncMessage =
                            "Loaded ${result.loadedLevels} levels, ${result.loadedWalls} walls, ${result.loadedFlats} flats, ${result.loadedSprites} sprites"
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        graphicsSyncInProgress = false,
                        graphicsSyncProgress = 0f,
                        graphicsSyncMessage = result.errorMessage ?: "Invalid WAD file"
                    )
                }
            }
        }
    }

    fun resetGraphicsPack() {
        if (_uiState.value.graphicsSyncInProgress) return
        FreedoomRepoSync.resetToBuiltIn(getApplication())
        val status = FreedoomRepoSync.currentStatus(getApplication())
        _uiState.update {
            it.copy(
                graphicsPackName = status.packLabel,
                isExternalGraphicsPack = false,
                graphicsSyncProgress = 0f,
                missionCodes = DoomMissionCatalog.missions.map { m -> m.code },
                graphicsSyncMessage = status.detail
            )
        }
    }

    override fun onCleared() {
        paused = true
        renderLoopJob.cancel()
        super.onCleared()
        simulator.close()
        inferenceEngine.close()
    }
}
