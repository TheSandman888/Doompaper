package com.vagosolutions.doomwallpaper

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.os.Build
import android.util.Log
import org.json.JSONObject
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.CompatibilityList
import org.tensorflow.lite.gpu.GpuDelegate
import org.tensorflow.lite.nnapi.NnApiDelegate
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.exp

class ModelInferenceEngine(
    context: Context,
    modelAssetName: String = "sauerkraut_doom_model.tflite",
    tokenizerAssetName: String = "tokenizer.json",
    private val matchUpstreamAsciiQuirk: Boolean = false,
) {
    companion object {
        private const val TAG = "DoomInference"
        const val GRID_W = 40
        const val GRID_H = 25
        const val SEQ_LEN = 1026
        const val DEPTH_SPECIAL_BIN = 16
        const val ACT_SHOOT = 0
        const val ACT_MOVE_FORWARD = 1
        const val ACT_TURN_LEFT = 2
        const val ACT_TURN_RIGHT = 3
        const val LOCAL_SLM_FILENAME = "slm_model.tflite"
    }

    private data class CharTokenizer(
        val charToId: Map<Char, Int>,
        val clsId: Int,
        val sepId: Int,
        val unkId: Int,
        val newlineId: Int,
        val atId: Int,
        val enemyId: Int
    )

    private enum class DelegateTier {
        NPU,
        GPU,
        CPU,
        MULTIVEC
    }

    private val appContext: Context = context.applicationContext
    private val tokenizer: CharTokenizer = loadTokenizer(context, tokenizerAssetName)

    // Dedicated single-thread executor owns LiteRT Interpreter + NPU/GPU delegate lifecycle
    // so (1) GPU/NNAPI contexts stay strictly thread-affine, (2) startup never blocks the UI,
    // and (3) the 30 FPS raycast+GL wallpaper never stutters waiting for SLM inference.
    private val slmExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "DoomSlmNpuWorker").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }
    private val closed = AtomicBoolean(false)
    private val slmInFlight = AtomicBoolean(false)

    @Volatile
    private var interpreter: Interpreter? = null
    private var nnApiDelegate: NnApiDelegate? = null
    private var gpuDelegate: GpuDelegate? = null
    private var cachedModelBuffer: MappedByteBuffer? = null
    private var cachedModelToken: String = modelAssetName
    private var activeTier: DelegateTier = DelegateTier.MULTIVEC

    private val inputIds = IntArray(SEQ_LEN)
    private val depthIds = IntArray(SEQ_LEN)
    private val workerInputIds = IntArray(SEQ_LEN)
    private val workerDepthIds = IntArray(SEQ_LEN)
    private val inputIdsBuffer: ByteBuffer = ByteBuffer.allocateDirect(SEQ_LEN * 4).order(ByteOrder.nativeOrder())
    private val depthIdsBuffer: ByteBuffer = ByteBuffer.allocateDirect(SEQ_LEN * 4).order(ByteOrder.nativeOrder())
    private val outputLogits = Array(1) { FloatArray(4) }
    private val latestSlmLogits = FloatArray(4)
    private val slmLogitsLock = Any()

    @Volatile
    private var hasSlmPrediction = false

    private val downsampledDepth = FloatArray(GRID_W * GRID_H)
    private val policyLogitsScratch = FloatArray(4)
    private val slmReadScratch = FloatArray(4)
    private val fusedLogitsScratch = FloatArray(4)
    private val probsScratch = FloatArray(4)
    private val actionScratch = IntArray(4)
    private val multiInputs: Array<Any> = arrayOf(inputIdsBuffer, depthIdsBuffer)
    private val multiOutputs: HashMap<Int, Any> = hashMapOf(0 to outputLogits)

    private var stalledFrames = 0

    @Volatile
    var hardwareNpuDetected: Boolean = false
        private set

    @Volatile
    var activeDelegateName: String = "Auto AI • Loading..."
        private set

    @Volatile
    var lastLatencyMs: Double = 0.0
        private set

    @Volatile
    var lastActionProbs: FloatArray = FloatArray(4)
        private set
    val lastQuantizedDepth: FloatArray
        get() = downsampledDepth

    init {
        hardwareNpuDetected = detectHardwareNpu()
        slmExecutor.execute {
            if (!closed.get()) {
                initModelWithFallback(appContext, modelAssetName)
            }
        }
    }

    /**
     * Detects whether this device exposes a dedicated mobile NPU/TPU/DSP accelerator
     * (Qualcomm Hexagon, Google Tensor TPU, Samsung Exynos NPU, MediaTek APU) on Android 9+.
     */
    private fun detectHardwareNpu(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val socInfo = buildString {
            append(Build.HARDWARE)
            append(' ')
            append(Build.BOARD)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                append(' ')
                append(Build.SOC_MANUFACTURER)
                append(' ')
                append(Build.SOC_MODEL)
            }
        }.lowercase(Locale.US)
        val isKnownNpuSoc = socInfo.contains("tensor") ||
            socInfo.contains("qcom") ||
            socInfo.contains("qualcomm") ||
            socInfo.contains("snapdragon") ||
            socInfo.contains("sm8") ||
            socInfo.contains("sm7") ||
            socInfo.contains("exynos") ||
            socInfo.contains("mediatek") ||
            socInfo.contains("dimensity") ||
            socInfo.contains("mt6") ||
            socInfo.contains("kirin")
        return isKnownNpuSoc && !Build.FINGERPRINT.contains("generic", ignoreCase = true)
    }

    /**
     * Automatic hardware accelerator selector tuned for battery life on live wallpaper & widgets:
     * 1. Hardware NPU/DSP via NNAPI (EXECUTION_PREFERENCE_LOW_POWER, FP16, no CPU emulation)
     * 2. Mobile GPU via LiteRT GPU delegate (FP16, sustained speed for thermal efficiency)
     * 3. CPU via XNNPACK (2 efficiency threads)
     * 4. Lightweight zero-allocation MultiVec 40x25 tactical policy fallback
     */
    private fun initModelWithFallback(context: Context, assetName: String) {
        val loaded = loadSlmModelBuffer(context, assetName)
        if (loaded != null) {
            val (modelBuffer, modelToken) = loaded
            cachedModelBuffer = modelBuffer
            cachedModelToken = modelToken
            initFromTier(DelegateTier.NPU)
            return
        }
        activeTier = DelegateTier.MULTIVEC
        activeDelegateName = "MultiVec (Auto)"
    }

    private fun initFromTier(startTier: DelegateTier) {
        releaseInterpreterOnWorker()
        val buf = cachedModelBuffer
        if (buf != null) {
            if (startTier == DelegateTier.NPU && tryInitNpu(appContext, buf, cachedModelToken)) {
                hardwareNpuDetected = true
                activeTier = DelegateTier.NPU
                return
            }
            if (startTier.ordinal <= DelegateTier.GPU.ordinal && tryInitGpu(buf)) {
                activeTier = DelegateTier.GPU
                return
            }
            if (startTier.ordinal <= DelegateTier.CPU.ordinal && tryInitCpu(buf)) {
                activeTier = DelegateTier.CPU
                return
            }
        }
        activeTier = DelegateTier.MULTIVEC
        hasSlmPrediction = false
        activeDelegateName = "MultiVec (Auto)"
    }

    private fun failoverToNextTierOnWorker() {
        val next = when (activeTier) {
            DelegateTier.NPU -> DelegateTier.GPU
            DelegateTier.GPU -> DelegateTier.CPU
            DelegateTier.CPU -> DelegateTier.MULTIVEC
            DelegateTier.MULTIVEC -> return
        }
        Log.i(TAG, "Auto-switching AI accelerator from $activeTier -> $next")
        initFromTier(next)
    }

    private fun releaseInterpreterOnWorker() {
        runCatching { interpreter?.close() }
        runCatching { nnApiDelegate?.close() }
        runCatching { gpuDelegate?.close() }
        interpreter = null
        nnApiDelegate = null
        gpuDelegate = null
    }

    private fun loadSlmModelBuffer(context: Context, assetName: String): Pair<MappedByteBuffer, String>? {
        val localFile = File(context.filesDir, LOCAL_SLM_FILENAME)
        if (localFile.exists() && localFile.length() > 0L) {
            val mapped = runCatching { mapFileReadOnly(localFile) }.getOrNull()
            if (mapped != null) return mapped to LOCAL_SLM_FILENAME
        }
        val candidates = listOf(assetName, LOCAL_SLM_FILENAME).distinct()
        for (candidate in candidates) {
            val mapped = runCatching { loadMappedAsset(context, candidate) }.getOrNull()
            if (mapped != null) return mapped to candidate
        }
        return null
    }

    private fun mapFileReadOnly(file: File): MappedByteBuffer {
        FileInputStream(file).use { fis ->
            val channel = fis.channel
            return channel.map(FileChannel.MapMode.READ_ONLY, 0L, channel.size())
        }
    }

    @Suppress("DEPRECATION")
    private fun tryInitNpu(context: Context, modelBuffer: MappedByteBuffer, modelToken: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        var delegate: NnApiDelegate? = null
        return try {
            val nnOpts = NnApiDelegate.Options().apply {
                executionPreference = NnApiDelegate.Options.EXECUTION_PREFERENCE_LOW_POWER
                allowFp16 = true
                // Prevent NNAPI from silently falling back to slow CPU emulation;
                // only engage if a real hardware NPU/DSP/accelerator driver accepts the graph.
                useNnapiCpu = false
                cacheDir = context.codeCacheDir.absolutePath
                this.modelToken = modelToken
            }
            delegate = NnApiDelegate(nnOpts)
            val options = Interpreter.Options().apply {
                addDelegate(delegate)
                numThreads = 2
            }
            val interp = Interpreter(modelBuffer, options)
            // Verify NPU delegate actually owns tensors cleanly via allocateTensors()
            interp.allocateTensors()
            interpreter = interp
            nnApiDelegate = delegate
            activeDelegateName = "1.3M SLM • NPU (Auto)"
            true
        } catch (t: Throwable) {
            runCatching { delegate?.close() }
            Log.i(TAG, "Hardware NPU delegate unavailable, falling back to GPU/CPU: ${t.message}")
            false
        }
    }

    private fun tryInitGpu(modelBuffer: MappedByteBuffer): Boolean {
        var delegate: GpuDelegate? = null
        return try {
            val compatList = CompatibilityList()
            if (!compatList.isDelegateSupportedOnThisDevice) return false
            val gpuOpts = compatList.bestOptionsForThisDevice.apply {
                setPrecisionLossAllowed(true) // FP16 halves GPU memory bandwidth & power
                setInferencePreference(GpuDelegate.Options.INFERENCE_PREFERENCE_SUSTAINED_SPEED)
            }
            delegate = GpuDelegate(gpuOpts)
            val options = Interpreter.Options().apply {
                addDelegate(delegate)
            }
            val interp = Interpreter(modelBuffer, options)
            interp.allocateTensors()
            interpreter = interp
            gpuDelegate = delegate
            activeDelegateName = "1.3M SLM • GPU (Auto)"
            true
        } catch (t: Throwable) {
            runCatching { delegate?.close() }
            Log.w(TAG, "GPU unavailable: ${t.message}")
            false
        }
    }

    private fun tryInitCpu(modelBuffer: MappedByteBuffer): Boolean {
        return try {
            val options = Interpreter.Options().apply {
                numThreads = 2 // Cap to 2 threads to stay on efficiency cores & reduce heat
                useXNNPACK = true
            }
            val interp = Interpreter(modelBuffer, options)
            interp.allocateTensors()
            interpreter = interp
            activeDelegateName = "1.3M SLM • CPU (Auto)"
            true
        } catch (t: Throwable) {
            Log.w(TAG, "CPU LiteRT unavailable: ${t.message}")
            false
        }
    }

    private fun loadMappedAsset(context: Context, assetName: String): MappedByteBuffer {
        val fd: AssetFileDescriptor = context.assets.openFd(assetName)
        FileInputStream(fd.fileDescriptor).use { fis ->
            val channel = fis.channel
            return channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        }
    }

    fun predict(
        ascii: String,
        depth: FloatArray,
        objectiveBearingError: Float = 0f,
        movedLastStep: Boolean = true,
        centerWallDist: Float = 4f,
        leftWallDist: Float = 4f,
        rightWallDist: Float = 4f,
        waitingAtDoor: Boolean = false,
        stuckNudgeActive: Boolean = false,
        combatTargetBearing: Float = 0f,
        hasCombatTarget: Boolean = false,
        combatTargetDist: Float = 99f
    ): IntArray {
        val t0 = System.nanoTime()
        encodeFrame(ascii, depth)
        val activeInterpreter = interpreter
        if (activeInterpreter != null && !closed.get() && slmInFlight.compareAndSet(false, true)) {
            System.arraycopy(inputIds, 0, workerInputIds, 0, SEQ_LEN)
            System.arraycopy(depthIds, 0, workerDepthIds, 0, SEQ_LEN)
            runCatching {
                slmExecutor.execute {
                    try {
                        val interp = interpreter
                        if (!closed.get() && interp != null) {
                            val slmT0 = System.nanoTime()
                            inputIdsBuffer.clear()
                            depthIdsBuffer.clear()
                            for (i in 0 until SEQ_LEN) {
                                inputIdsBuffer.putInt(workerInputIds[i])
                                depthIdsBuffer.putInt(workerDepthIds[i])
                            }
                            inputIdsBuffer.rewind()
                            depthIdsBuffer.rewind()
                            interp.runForMultipleInputsOutputs(multiInputs, multiOutputs)
                            val raw = outputLogits[0]
                            val finite = raw[0].isFinite() && raw[1].isFinite() && raw[2].isFinite() && raw[3].isFinite()
                            if (!finite) {
                                throw IllegalStateException("Non-finite SLM logits on $activeTier")
                            }
                            synchronized(slmLogitsLock) {
                                latestSlmLogits[0] = raw[0]
                                latestSlmLogits[1] = raw[1]
                                latestSlmLogits[2] = raw[2]
                                latestSlmLogits[3] = raw[3]
                            }
                            hasSlmPrediction = true
                            lastLatencyMs = ((System.nanoTime() - slmT0) / 1_000_000.0).coerceAtLeast(0.1)
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "SLM inference failed on $activeTier, auto-failing over: ${t.message}")
                        if (!closed.get()) {
                            failoverToNextTierOnWorker()
                        }
                    } finally {
                        slmInFlight.set(false)
                    }
                }
            }.onFailure {
                slmInFlight.set(false)
            }
        }

        // Automatically fuse the 1.3M neural SLM logits with the tactical/NavMesh policy so
        // combat, door waiting, corridor navigation, and stuck recovery are seamless with zero switches.
        val tactical = runMultiVecTacticalPolicy(
            objectiveBearingError = objectiveBearingError,
            movedLastStep = movedLastStep,
            centerWallDist = centerWallDist,
            waitingAtDoor = waitingAtDoor,
            stuckNudgeActive = stuckNudgeActive,
            combatTargetBearing = combatTargetBearing,
            hasCombatTarget = hasCombatTarget,
            combatTargetDist = combatTargetDist
        )

        val logits = if (activeInterpreter != null && hasSlmPrediction && !stuckNudgeActive && !waitingAtDoor) {
            synchronized(slmLogitsLock) {
                slmReadScratch[0] = latestSlmLogits[0]
                slmReadScratch[1] = latestSlmLogits[1]
                slmReadScratch[2] = latestSlmLogits[2]
                slmReadScratch[3] = latestSlmLogits[3]
            }
            // Scale SLM's small logits (~[-0.5, 0.5]) into the same dynamic range and blend automatically:
            // heavier neural control during open combat/aiming, stronger NavMesh authority near walls.
            val slmGain = if (hasCombatTarget) 3.2f else 2.2f
            val navWeight = if (centerWallDist < 1.1f) 0.72f else if (hasCombatTarget) 0.45f else 0.55f
            val slmWeight = 1f - navWeight
            for (i in 0 until 4) {
                fusedLogitsScratch[i] = (slmReadScratch[i] * slmGain) * slmWeight + tactical[i] * navWeight
            }
            fusedLogitsScratch
        } else {
            if (!hasSlmPrediction) {
                lastLatencyMs = ((System.nanoTime() - t0) / 1_000_000.0).coerceAtLeast(0.1)
            }
            tactical
        }
        return decodeCompositeAction(logits)
    }

    private fun runMultiVecTacticalPolicy(
        objectiveBearingError: Float,
        movedLastStep: Boolean,
        centerWallDist: Float,
        waitingAtDoor: Boolean,
        stuckNudgeActive: Boolean,
        combatTargetBearing: Float,
        hasCombatTarget: Boolean,
        combatTargetDist: Float
    ): FloatArray {
        var enemyWeightedX = 0f
        var enemyCount = 0

        if (!hasCombatTarget) {
            for (r in 5..17) {
                val seqRowOffset = 1 + r * (GRID_W + 1)
                for (c in 0 until GRID_W) {
                    if (inputIds[seqRowOffset + c] == tokenizer.enemyId) {
                        enemyCount++
                        enemyWeightedX += (c - GRID_W * 0.5f)
                    }
                }
            }
        }

        if (!movedLastStep && !waitingAtDoor) {
            stalledFrames++
        } else {
            stalledFrames = 0
        }

        var shootLogit = -3.0f
        var forwardLogit = 3.0f
        var leftLogit = -2.6f
        var rightLogit = -2.6f

        val engageCombat = hasCombatTarget && !stuckNudgeActive &&
            (combatTargetDist < 5.8f || abs(combatTargetBearing) < 0.90f)

        val desiredErr = if (engageCombat) combatTargetBearing else objectiveBearingError

        if (hasCombatTarget && abs(combatTargetBearing) < 0.36f) {
            shootLogit = 3.8f
        } else if (!hasCombatTarget && enemyCount > 0) {
            val avgOffset = enemyWeightedX / enemyCount
            if (abs(avgOffset) < 4.5f) shootLogit = 2.9f
        }

        if (waitingAtDoor) {
            forwardLogit = 0.8f
            if (abs(desiredErr) > 0.08f) {
                if (desiredErr < 0f) leftLogit = 2.2f else rightLogit = 2.2f
            }
            return fillPolicyLogits(shootLogit, forwardLogit, leftLogit, rightLogit)
        }

        if (stuckNudgeActive) {
            forwardLogit = 3.1f
            if (abs(objectiveBearingError) > 0.08f) {
                if (objectiveBearingError < 0f) leftLogit = 2.8f else rightLogit = 2.8f
            }
            return fillPolicyLogits(shootLogit, forwardLogit, leftLogit, rightLogit)
        }

        if (engageCombat) {
            forwardLogit = if (combatTargetDist < 1.85f) -0.4f else 2.8f
            if (abs(combatTargetBearing) > 0.06f) {
                if (combatTargetBearing < 0f) leftLogit = 2.6f else rightLogit = 2.6f
            }
        } else {
            val sharpTurnAtWall = centerWallDist < 0.55f && abs(desiredErr) > 1.85f
            forwardLogit = if (sharpTurnAtWall) -0.5f else 3.1f
            if (abs(desiredErr) > 0.06f) {
                if (desiredErr < 0f) leftLogit = 2.6f else rightLogit = 2.6f
            }
        }

        return fillPolicyLogits(shootLogit, forwardLogit, leftLogit, rightLogit)
    }

    private fun fillPolicyLogits(shoot: Float, fwd: Float, left: Float, right: Float): FloatArray {
        policyLogitsScratch[0] = shoot
        policyLogitsScratch[1] = fwd
        policyLogitsScratch[2] = left
        policyLogitsScratch[3] = right
        return policyLogitsScratch
    }

    private fun encodeFrame(ascii: String, depth: FloatArray) {
        quantizeDepth40x25(depth, downsampledDepth)
        var pos = 0

        inputIds[pos] = tokenizer.clsId
        depthIds[pos] = DEPTH_SPECIAL_BIN
        pos++

        // Zero-allocation linear scan over ascii rows (avoids ascii.split('\n') per frame)
        val len = ascii.length
        var strIdx = 0
        for (r in 0 until GRID_H) {
            val rowOff = r * GRID_W
            var lineEnd = strIdx
            while (lineEnd < len && ascii[lineEnd] != '\n') lineEnd++
            val rowLen = lineEnd - strIdx
            for (c in 0 until GRID_W) {
                inputIds[pos] = if (matchUpstreamAsciiQuirk) {
                    tokenizer.atId
                } else {
                    val ch = if (c < rowLen) ascii[strIdx + c] else ' '
                    tokenizer.charToId[ch] ?: tokenizer.unkId
                }
                depthIds[pos] = downsampledDepth[rowOff + c].toInt().coerceIn(0, 15)
                pos++
            }
            strIdx = if (lineEnd < len) lineEnd + 1 else len
            if (r < GRID_H - 1) {
                inputIds[pos] = tokenizer.newlineId
                depthIds[pos] = DEPTH_SPECIAL_BIN
                pos++
            }
        }

        inputIds[pos] = tokenizer.sepId
        depthIds[pos] = DEPTH_SPECIAL_BIN
    }

    private fun quantizeDepth40x25(raw: FloatArray, outBins: FloatArray) {
        if (raw.isEmpty()) {
            outBins.fill(15f)
            return
        }
        if (raw.size == GRID_W * GRID_H) {
            System.arraycopy(raw, 0, outBins, 0, outBins.size)
        } else {
            val srcW = when (raw.size) {
                640 * 480 -> 640
                640 * 400 -> 640
                320 * 240, 320 * 200 -> 320
                else -> kotlin.math.sqrt(raw.size * (GRID_W.toFloat() / GRID_H)).toInt().coerceAtLeast(GRID_W)
            }
            val srcH = (raw.size / srcW).coerceAtLeast(GRID_H)
            val bw = srcW / GRID_W
            val bh = srcH / GRID_H
            for (gy in 0 until GRID_H) {
                for (gx in 0 until GRID_W) {
                    var sum = 0f
                    var cnt = 0
                    for (dy in 0 until bh) {
                        val rowOff = (gy * bh + dy) * srcW + (gx * bw)
                        for (dx in 0 until bw) {
                            if (rowOff + dx < raw.size) {
                                sum += raw[rowOff + dx]
                                cnt++
                            }
                        }
                    }
                    outBins[gy * GRID_W + gx] = if (cnt > 0) sum / cnt else 0f
                }
            }
        }
        var minD = Float.MAX_VALUE
        var maxD = -Float.MAX_VALUE
        for (v in outBins) {
            if (v < minD) minD = v
            if (v > maxD) maxD = v
        }
        val span = (maxD - minD).coerceAtLeast(1e-6f)
        val invSpan255 = 255f / span
        for (i in outBins.indices) {
            val u8 = ((outBins[i] - minD) * invSpan255).toInt().coerceIn(0, 255)
            outBins[i] = (u8 ushr 4).coerceIn(0, 15).toFloat()
        }
    }

    private fun decodeCompositeAction(logits: FloatArray): IntArray {
        val probs = softmaxIntoScratch(logits)
        lastActionProbs = probs
        val out = actionScratch
        out[0] = 0
        out[1] = 0
        out[2] = 0
        out[3] = 0
        if (interpreter == null || !hasSlmPrediction) {
            if (logits[ACT_SHOOT] > 0f) out[ACT_SHOOT] = 1
            if (logits[ACT_MOVE_FORWARD] > 0f) out[ACT_MOVE_FORWARD] = 1
            if (logits[ACT_TURN_LEFT] > 0f && logits[ACT_TURN_LEFT] >= logits[ACT_TURN_RIGHT]) {
                out[ACT_TURN_LEFT] = 1
            } else if (logits[ACT_TURN_RIGHT] > 0f) {
                out[ACT_TURN_RIGHT] = 1
            }
            if (out[0] == 0 && out[1] == 0 && out[2] == 0 && out[3] == 0) out[ACT_MOVE_FORWARD] = 1
            return out
        }
        var best0 = 0
        var best1 = 1
        if (probs[1] > probs[0]) {
            best0 = 1
            best1 = 0
        }
        for (i in 2..3) {
            if (probs[i] > probs[best0]) {
                best1 = best0
                best0 = i
            } else if (probs[i] > probs[best1]) {
                best1 = i
            }
        }
        out[best0] = 1
        if (probs[best1] > 0.12f && categoryOf(best0) != categoryOf(best1)) {
            out[best1] = 1
        }
        return out
    }

    private fun categoryOf(idx: Int) = when (idx) {
        ACT_SHOOT -> 0
        ACT_MOVE_FORWARD -> 1
        else -> 2
    }

    private fun softmaxIntoScratch(logits: FloatArray): FloatArray {
        var maxV = Float.NEGATIVE_INFINITY
        for (i in 0 until 4) if (logits[i] > maxV) maxV = logits[i]
        var sum = 0f
        for (i in 0 until 4) {
            val e = exp((logits[i] - maxV).toDouble()).toFloat()
            probsScratch[i] = e
            sum += e
        }
        val inv = if (sum > 0f) 1f / sum else 0f
        for (i in 0 until 4) probsScratch[i] *= inv
        return probsScratch
    }

    private fun loadTokenizer(context: Context, assetName: String): CharTokenizer {
        val vocab = JSONObject(context.assets.open(assetName).bufferedReader().use { it.readText() })
            .getJSONObject("model").getJSONObject("vocab")
        val map = HashMap<Char, Int>(vocab.length())
        val keys = vocab.keys()
        while (keys.hasNext()) {
            val t = keys.next()
            if (t.length == 1) map[t[0]] = vocab.getInt(t)
        }
        return CharTokenizer(
            charToId = map,
            clsId = vocab.optInt("[CLS]", vocab.optInt("<s>", 2)),
            sepId = vocab.optInt("[SEP]", vocab.optInt("</s>", 3)),
            unkId = vocab.optInt("[UNK]", 1),
            newlineId = map['\n'] ?: vocab.optInt("[UNK]", 1),
            atId = map['@'] ?: vocab.optInt("[UNK]", 1),
            enemyId = map['E'] ?: vocab.optInt("[UNK]", 1)
        )
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching {
            slmExecutor.execute {
                runCatching { interpreter?.close() }
                runCatching { nnApiDelegate?.close() }
                runCatching { gpuDelegate?.close() }
                interpreter = null
                nnApiDelegate = null
                gpuDelegate = null
            }
            slmExecutor.shutdown()
            slmExecutor.awaitTermination(300, TimeUnit.MILLISECONDS)
        }
    }
}
