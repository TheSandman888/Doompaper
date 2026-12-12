package com.vagosolutions.doomwallpaper

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.util.Log
import org.json.JSONObject
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.CompatibilityList
import org.tensorflow.lite.gpu.GpuDelegate
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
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

    private val tokenizer: CharTokenizer = loadTokenizer(context, tokenizerAssetName)
    private var interpreter: Interpreter? = null
    private var gpuDelegate: GpuDelegate? = null

    private val inputIds = IntArray(SEQ_LEN)
    private val depthIds = IntArray(SEQ_LEN)
    private val inputIdsBuffer: ByteBuffer = ByteBuffer.allocateDirect(SEQ_LEN * 4).order(ByteOrder.nativeOrder())
    private val depthIdsBuffer: ByteBuffer = ByteBuffer.allocateDirect(SEQ_LEN * 4).order(ByteOrder.nativeOrder())
    private val outputLogits = Array(1) { FloatArray(4) }
    private val downsampledDepth = FloatArray(GRID_W * GRID_H)

    private var committedTurnDir = 0 // -1 = left, +1 = right, 0 = none
    private var turnCommitTicks = 0
    private var stalledFrames = 0
    private var exploreBias = 1
    private var exploreSwitchTicks = 0

    var activeDelegateName: String = "UNINITIALIZED"
        private set
    var lastLatencyMs: Double = 0.0
        private set
    var lastActionProbs: FloatArray = FloatArray(4)
        private set
    val lastQuantizedDepth: FloatArray
        get() = downsampledDepth

    init {
        initModelWithFallback(context, modelAssetName)
    }

    private fun initModelWithFallback(context: Context, assetName: String) {
        val modelBuffer = runCatching { loadMappedAsset(context, assetName) }.getOrNull()
        if (modelBuffer != null) {
            if (tryInitGpu(modelBuffer)) return
            if (tryInitCpu(modelBuffer)) return
        }
        activeDelegateName = "MultiVec (40x25)"
    }

    private fun tryInitGpu(modelBuffer: MappedByteBuffer): Boolean {
        return try {
            val compatList = CompatibilityList()
            if (!compatList.isDelegateSupportedOnThisDevice) return false
            val delegate = GpuDelegate(compatList.bestOptionsForThisDevice)
            val options = Interpreter.Options().apply {
                addDelegate(delegate)
            }
            interpreter = Interpreter(modelBuffer, options)
            gpuDelegate = delegate
            activeDelegateName = "GPU (LiteRT)"
            true
        } catch (t: Throwable) {
            Log.w(TAG, "GPU unavailable: ${t.message}")
            false
        }
    }

    private fun tryInitCpu(modelBuffer: MappedByteBuffer): Boolean {
        return try {
            val options = Interpreter.Options().apply {
                numThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            }
            interpreter = Interpreter(modelBuffer, options)
            activeDelegateName = "CPU (XNNPACK)"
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
        val logits = if (activeInterpreter != null) {
            inputIdsBuffer.clear()
            depthIdsBuffer.clear()
            for (i in 0 until SEQ_LEN) {
                inputIdsBuffer.putInt(inputIds[i])
                depthIdsBuffer.putInt(depthIds[i])
            }
            inputIdsBuffer.rewind()
            depthIdsBuffer.rewind()
            val inputs = arrayOf<Any>(inputIdsBuffer, depthIdsBuffer)
            val outputs = hashMapOf<Int, Any>(0 to outputLogits)
            activeInterpreter.runForMultipleInputsOutputs(inputs, outputs)
            lastLatencyMs = ((System.nanoTime() - t0) / 1_000_000.0).coerceAtLeast(0.1)
            val raw = outputLogits[0]
            if (stuckNudgeActive) {
                runMultiVecTacticalPolicy(
                    objectiveBearingError = objectiveBearingError,
                    movedLastStep = movedLastStep,
                    centerWallDist = centerWallDist,
                    leftWallDist = leftWallDist,
                    rightWallDist = rightWallDist,
                    waitingAtDoor = waitingAtDoor,
                    stuckNudgeActive = true,
                    combatTargetBearing = combatTargetBearing,
                    hasCombatTarget = hasCombatTarget,
                    combatTargetDist = combatTargetDist
                )
            } else {
                raw
            }
        } else {
            val out = runMultiVecTacticalPolicy(
                objectiveBearingError = objectiveBearingError,
                movedLastStep = movedLastStep,
                centerWallDist = centerWallDist,
                leftWallDist = leftWallDist,
                rightWallDist = rightWallDist,
                waitingAtDoor = waitingAtDoor,
                stuckNudgeActive = stuckNudgeActive,
                combatTargetBearing = combatTargetBearing,
                hasCombatTarget = hasCombatTarget,
                combatTargetDist = combatTargetDist
            )
            lastLatencyMs = ((System.nanoTime() - t0) / 1_000_000.0).coerceAtLeast(0.1)
            out
        }
        return decodeCompositeAction(logits)
    }

    private fun runMultiVecTacticalPolicy(
        objectiveBearingError: Float,
        movedLastStep: Boolean,
        centerWallDist: Float,
        leftWallDist: Float,
        rightWallDist: Float,
        waitingAtDoor: Boolean,
        stuckNudgeActive: Boolean,
        combatTargetBearing: Float,
        hasCombatTarget: Boolean,
        combatTargetDist: Float
    ): FloatArray {
        var enemyWeightedX = 0f
        var enemyCount = 0

        for (r in 5..17) {
            val seqRowOffset = 1 + r * (GRID_W + 1)
            for (c in 0 until GRID_W) {
                if (inputIds[seqRowOffset + c] == tokenizer.enemyId) {
                    enemyCount++
                    enemyWeightedX += (c - GRID_W * 0.5f)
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

        // Hold cleanly only at rising doors while still aiming/firing through gaps
        if (waitingAtDoor) {
            forwardLogit = 0.8f
            if (abs(desiredErr) > 0.08f) {
                if (desiredErr < 0f) leftLogit = 2.2f else rightLogit = 2.2f
            }
            return floatArrayOf(shootLogit, forwardLogit, leftLogit, rightLogit)
        }

        // During active NavMesh escape or combat, keep moving continuously
        if (stuckNudgeActive) {
            forwardLogit = 3.1f
            if (abs(objectiveBearingError) > 0.08f) {
                if (objectiveBearingError < 0f) leftLogit = 2.8f else rightLogit = 2.8f
            }
            return floatArrayOf(shootLogit, forwardLogit, leftLogit, rightLogit)
        }

        if (engageCombat) {
            // Keep moving aggressively unless point-blank (<1.85 units), where circle-strafe handles range
            forwardLogit = if (combatTargetDist < 1.85f) -0.4f else 2.8f
            if (abs(combatTargetBearing) > 0.06f) {
                if (combatTargetBearing < 0f) leftLogit = 2.6f else rightLogit = 2.6f
            }
        } else {
            // Always advance along NavMesh; only ease off forward for sharp >105deg turns right in front of a wall
            val sharpTurnAtWall = centerWallDist < 0.55f && abs(desiredErr) > 1.85f
            forwardLogit = if (sharpTurnAtWall) -0.5f else 3.1f
            if (abs(desiredErr) > 0.06f) {
                if (desiredErr < 0f) leftLogit = 2.6f else rightLogit = 2.6f
            }
        }

        return floatArrayOf(shootLogit, forwardLogit, leftLogit, rightLogit)
    }

    private fun encodeFrame(ascii: String, depth: FloatArray) {
        quantizeDepth40x25(depth, downsampledDepth)
        val lines = ascii.split('\n')
        var pos = 0

        inputIds[pos] = tokenizer.clsId
        depthIds[pos] = DEPTH_SPECIAL_BIN
        pos++

        for (r in 0 until GRID_H) {
            val rowStr = lines.getOrNull(r) ?: ""
            for (c in 0 until GRID_W) {
                inputIds[pos] = if (matchUpstreamAsciiQuirk) {
                    tokenizer.atId
                } else {
                    val ch = if (c < rowStr.length) rowStr[c] else ' '
                    tokenizer.charToId[ch] ?: tokenizer.unkId
                }
                depthIds[pos] = downsampledDepth[r * GRID_W + c].toInt().coerceIn(0, 15)
                pos++
            }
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
        for (i in outBins.indices) {
            val u8 = (((outBins[i] - minD) / span) * 255f).toInt().coerceIn(0, 255)
            outBins[i] = (u8 / 16).coerceIn(0, 15).toFloat()
        }
    }

    private fun decodeCompositeAction(logits: FloatArray): IntArray {
        val probs = softmax(logits)
        lastActionProbs = probs
        val out = IntArray(4)
        if (interpreter == null) {
            if (logits[ACT_SHOOT] > 0f) out[ACT_SHOOT] = 1
            if (logits[ACT_MOVE_FORWARD] > 0f) out[ACT_MOVE_FORWARD] = 1
            if (logits[ACT_TURN_LEFT] > 0f && logits[ACT_TURN_LEFT] >= logits[ACT_TURN_RIGHT]) {
                out[ACT_TURN_LEFT] = 1
            } else if (logits[ACT_TURN_RIGHT] > 0f) {
                out[ACT_TURN_RIGHT] = 1
            }
            if (out.all { it == 0 }) out[ACT_MOVE_FORWARD] = 1
            return out
        }
        val order = arrayOf(0, 1, 2, 3).sortedByDescending { probs[it] }
        out[order[0]] = 1
        if (probs[order[1]] > 0.12f && categoryOf(order[0]) != categoryOf(order[1])) {
            out[order[1]] = 1
        }
        return out
    }

    private fun categoryOf(idx: Int) = when (idx) {
        ACT_SHOOT -> 0
        ACT_MOVE_FORWARD -> 1
        else -> 2
    }

    private fun softmax(logits: FloatArray): FloatArray {
        var maxV = Float.NEGATIVE_INFINITY
        for (v in logits) if (v > maxV) maxV = v
        val probs = FloatArray(logits.size)
        var sum = 0f
        for (i in logits.indices) {
            val e = exp((logits[i] - maxV).toDouble()).toFloat()
            probs[i] = e
            sum += e
        }
        val inv = if (sum > 0f) 1f / sum else 0f
        for (i in probs.indices) probs[i] *= inv
        return probs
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
        runCatching { interpreter?.close() }
        runCatching { gpuDelegate?.close() }
    }
}
