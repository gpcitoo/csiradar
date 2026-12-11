package com.example.csiradar

import android.content.Context
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sqrt

enum class RoomType(
    val label: String,
    val aspectRatio: Float,
    val defaultN1: Offset,
    val defaultN2: Offset,
    val defaultRouter: Offset
) {
    LIVING(
        label = "Sala / Living",
        aspectRatio = 1.25f,
        defaultN1 = Offset(-0.65f, 0.25f),
        defaultN2 = Offset(0.65f, 0.25f),
        defaultRouter = Offset(0.0f, -0.68f)
    ),
    BEDROOM(
        label = "Dormitorio",
        aspectRatio = 1.05f,
        defaultN1 = Offset(-0.60f, -0.35f),
        defaultN2 = Offset(0.60f, 0.35f),
        defaultRouter = Offset(-0.60f, 0.55f)
    ),
    HALLWAY(
        label = "Pasillo / Oficina",
        aspectRatio = 1.50f,
        defaultN1 = Offset(-0.72f, 0.0f),
        defaultN2 = Offset(0.72f, 0.0f),
        defaultRouter = Offset(0.0f, -0.55f)
    )
}

enum class LearningTarget(val label: String) {
    NONE("Auto"),
    EMPTY("Aprender vacío"),
    NEAR_N1("Aprender cerca N1"),
    NEAR_N2("Aprender cerca N2")
}

data class DetectionEcho(
    val id: String,
    val pos: Offset,
    val intensity: Float,
    val alpha: Float,
    val isPrimary: Boolean = false
)

data class RadarUiState(
    val node1Intensity: Float = 0f,
    val node2Intensity: Float = 0f,
    val node1Packets: Long = 0L,
    val node2Packets: Long = 0L,
    val sensitivity: Float = 1.2f,
    val isListening: Boolean = true,
    val lastError: String? = null,
    val roomType: RoomType = RoomType.LIVING,
    val node1Pos: Offset = RoomType.LIVING.defaultN1,
    val node2Pos: Offset = RoomType.LIVING.defaultN2,
    val routerPos: Offset = RoomType.LIVING.defaultRouter,
    val editPositionsMode: Boolean = false,
    val isCalibratingEmptyRoom: Boolean = false,
    val calibrationProgress: Float = 0f,
    val isRoomCalibrated: Boolean = false,
    val emptyRoomNoiseN1: Float = 0f,
    val emptyRoomNoiseN2: Float = 0f,
    val emptyRoomStdN1: Float = 0.02f,
    val emptyRoomStdN2: Float = 0.02f,
    val adaptiveAiEnabled: Boolean = true,
    val learnedGainN1: Float = 1.0f,
    val learnedGainN2: Float = 1.0f,
    val activeLearningTarget: LearningTarget = LearningTarget.NONE,
    val learnedSamplesCount: Int = 0,
    val smoothedTargetPos: Offset = Offset(0f, 0.18f),
    val smoothedWeights: Triple<Float, Float, Float> = Triple(0f, 0f, 0f),
    val trailHistory: List<Offset> = emptyList(),
    val isLoggingSession: Boolean = false,
    val logFilePath: String? = null,
    val savedProfiles: List<SavedCalibrationProfile> = emptyList(),
    val activeProfileName: String? = null
) {
    private fun calibratedIntensity(
        raw: Float,
        noiseFloor: Float,
        noiseStd: Float,
        learnedGain: Float
    ): Float {
        val base = if (isRoomCalibrated) {
            val threshold = (noiseFloor + noiseStd * 1.8f + 0.025f).coerceIn(0.03f, 0.85f)
            if (raw <= threshold) {
                0f
            } else {
                ((raw - threshold) / (1f - threshold)).coerceIn(0f, 1f)
            }
        } else {
            val uncalibratedFloor = 0.04f
            if (raw <= uncalibratedFloor) {
                0f
            } else {
                ((raw - uncalibratedFloor) / (1f - uncalibratedFloor)).coerceIn(0f, 1f)
            }
        }
        return (base * learnedGain).coerceIn(0f, 1f)
    }

    val n1: Float
        get() {
            val v = (calibratedIntensity(node1Intensity, emptyRoomNoiseN1, emptyRoomStdN1, learnedGainN1) * sensitivity)
                .coerceIn(0f, 1f)
            return if (v < 0.05f) 0f else v
        }

    val n2: Float
        get() {
            val v = (calibratedIntensity(node2Intensity, emptyRoomNoiseN2, emptyRoomStdN2, learnedGainN2) * sensitivity)
                .coerceIn(0f, 1f)
            return if (v < 0.05f) 0f else v
        }

    val activity: Float
        get() {
            val maxVal = maxOf(n1, n2).coerceIn(0f, 1f)
            return if (maxVal < 0.06f) 0f else maxVal
        }

    fun computeInstantSpatialWeights(): Triple<Float, Float, Float> {
        if (activity < 0.06f) {
            return Triple(0f, 0f, 0f)
        }

        val total = (n1 + n2).coerceAtLeast(0.0001f)
        val balance = 1f - (abs(n1 - n2) / total).coerceIn(0f, 1f)
        val wRouter = (balance * minOf(n1, n2) * 2.2f).coerceIn(0f, 0.85f)

        val dom1 = ((n1 - n2 * 0.65f).coerceAtLeast(0f)).toDouble().pow(1.6).toFloat()
        val dom2 = ((n2 - n1 * 0.65f).coerceAtLeast(0f)).toDouble().pow(1.6).toFloat()

        val remaining = (1f - wRouter).coerceAtLeast(0.15f)
        val domSum = dom1 + dom2

        return if (domSum < 0.001f) {
            Triple(wRouter, remaining * 0.5f, remaining * 0.5f)
        } else {
            Triple(
                wRouter,
                remaining * (dom1 / domSum),
                remaining * (dom2 / domSum)
            )
        }
    }

    val spatialWeights: Triple<Float, Float, Float>
        get() = smoothedWeights

    fun computeInstantTargetPos(): Offset {
        if (activity < 0.06f) {
            return Offset(0f, 0.18f)
        }
        val (wR, w1, w2) = computeInstantSpatialWeights()
        val normSum = (wR + w1 + w2).coerceAtLeast(0.0001f)

        val x = (routerPos.x * wR + node1Pos.x * w1 + node2Pos.x * w2) / normSum
        val y = (routerPos.y * wR + node1Pos.y * w1 + node2Pos.y * w2) / normSum

        return Offset(
            x = x.coerceIn(-0.84f, 0.84f),
            y = y.coerceIn(-0.82f, 0.82f)
        )
    }

    val targetPos: Offset
        get() = smoothedTargetPos

    val echoes: List<DetectionEcho>
        get() {
            val list = mutableListOf<DetectionEcho>()

            if (activity >= 0.06f) {
                list.add(
                    DetectionEcho(
                        id = "primary",
                        pos = targetPos,
                        intensity = activity,
                        alpha = (0.40f + activity * 0.60f).coerceIn(0f, 1f),
                        isPrimary = true
                    )
                )
            }

            if (n1 >= 0.08f) {
                val nearN1 = Offset(
                    x = (node1Pos.x * 0.82f + routerPos.x * 0.18f).coerceIn(-0.84f, 0.84f),
                    y = (node1Pos.y * 0.82f + routerPos.y * 0.18f).coerceIn(-0.82f, 0.82f)
                )
                list.add(
                    DetectionEcho(
                        id = "echo_n1",
                        pos = nearN1,
                        intensity = n1,
                        alpha = (n1 * 0.85f).coerceIn(0f, 0.90f)
                    )
                )
            }

            if (n2 >= 0.08f) {
                val nearN2 = Offset(
                    x = (node2Pos.x * 0.82f + routerPos.x * 0.18f).coerceIn(-0.84f, 0.84f),
                    y = (node2Pos.y * 0.82f + routerPos.y * 0.18f).coerceIn(-0.82f, 0.82f)
                )
                list.add(
                    DetectionEcho(
                        id = "echo_n2",
                        pos = nearN2,
                        intensity = n2,
                        alpha = (n2 * 0.85f).coerceIn(0f, 0.90f)
                    )
                )
            }

            if (n1 >= 0.16f && n2 >= 0.16f) {
                val crossPos = Offset(
                    x = ((node1Pos.x + node2Pos.x) * 0.5f).coerceIn(-0.75f, 0.75f),
                    y = ((node1Pos.y + node2Pos.y + routerPos.y) / 3f).coerceIn(-0.72f, 0.72f)
                )
                val crossIntensity = ((n1 + n2) * 0.5f).coerceIn(0f, 1f)
                list.add(
                    DetectionEcho(
                        id = "echo_cross",
                        pos = crossPos,
                        intensity = crossIntensity,
                        alpha = (crossIntensity * 0.70f).coerceIn(0f, 0.80f)
                    )
                )
            }

            return list
        }

    val motionPatternLabel: String
        get() {
            val diff = abs(n1 - n2)
            val (wR, _, _) = spatialWeights
            return when {
                isCalibratingEmptyRoom -> "Calibrando sala vacía..."
                activeLearningTarget != LearningTarget.NONE -> "Aprendiendo: ${activeLearningTarget.label}"
                activity < 0.08f -> "En reposo (sin movimiento)"
                wR >= 0.45f && activity >= 0.20f -> "Cerca / movimiento en zona Router"
                n1 >= 0.22f && n2 >= 0.22f && diff < 0.25f -> "Movimiento amplio / cruce central"
                activity >= 0.65f -> "Movimiento intenso o cercano"
                activity < 0.25f -> "Presencia / micro-movimiento"
                n1 > n2 -> "Cerca / movimiento en Node 1"
                else -> "Cerca / movimiento en Node 2"
            }
        }

    val statusLabel: String get() = motionPatternLabel
}

class UdpRadarListener(
    private val port: Int = 4210,
    private val sessionLogger: RadarSessionLogger? = null,
    private val profileManager: CalibrationProfileManager? = null
) {

    private val _state = MutableStateFlow(
        RadarUiState(savedProfiles = profileManager?.listProfiles().orEmpty())
    )
    val state: StateFlow<RadarUiState> = _state.asStateFlow()

    private var calibSamplesN1 = mutableListOf<Float>()
    private var calibSamplesN2 = mutableListOf<Float>()
    private var calibStartMs = 0L
    private val calibrationDurationMs = 3000L

    fun toggleSessionLogging() {
        val cur = _state.value
        if (cur.isLoggingSession) {
            sessionLogger?.stopSession()
            _state.value = cur.copy(isLoggingSession = false)
        } else {
            val file = sessionLogger?.startNewSession(cur.roomType)
            _state.value = cur.copy(
                isLoggingSession = file != null,
                logFilePath = file?.absolutePath
            )
        }
    }

    fun getRecentLogPreview(): String {
        return sessionLogger?.getRecentSummaryText(30)
            ?: "Logger no inicializado."
    }

    fun saveCurrentStateAsProfile(profileName: String): Boolean {
        val clean = profileName.trim()
        if (clean.isEmpty()) return false
        val manager = profileManager ?: return false
        val profile = SavedCalibrationProfile.fromState(clean, _state.value)
        val updated = manager.saveProfile(profile)
        _state.value = _state.value.copy(
            savedProfiles = updated,
            activeProfileName = clean
        )
        return true
    }

    fun applySavedProfile(profile: SavedCalibrationProfile) {
        calibSamplesN1.clear()
        calibSamplesN2.clear()
        _state.value = _state.value.copy(
            isCalibratingEmptyRoom = false,
            calibrationProgress = 0f,
            roomType = profile.roomType,
            sensitivity = profile.sensitivity,
            isRoomCalibrated = profile.isRoomCalibrated,
            emptyRoomNoiseN1 = profile.emptyRoomNoiseN1,
            emptyRoomNoiseN2 = profile.emptyRoomNoiseN2,
            emptyRoomStdN1 = profile.emptyRoomStdN1,
            emptyRoomStdN2 = profile.emptyRoomStdN2,
            learnedGainN1 = profile.learnedGainN1,
            learnedGainN2 = profile.learnedGainN2,
            learnedSamplesCount = profile.learnedSamplesCount,
            node1Pos = profile.node1Pos,
            node2Pos = profile.node2Pos,
            routerPos = profile.routerPos,
            smoothedTargetPos = Offset(0f, 0.18f),
            smoothedWeights = Triple(0f, 0f, 0f),
            trailHistory = emptyList(),
            activeProfileName = profile.name
        )
    }

    fun deleteSavedProfile(name: String) {
        val manager = profileManager ?: return
        val updated = manager.deleteProfile(name)
        val curActive = _state.value.activeProfileName
        _state.value = _state.value.copy(
            savedProfiles = updated,
            activeProfileName = if (curActive.equals(name, ignoreCase = true)) null else curActive
        )
    }

    fun startEmptyRoomCalibration() {
        calibSamplesN1.clear()
        calibSamplesN2.clear()
        calibStartMs = System.currentTimeMillis()
        _state.value = _state.value.copy(
            isCalibratingEmptyRoom = true,
            calibrationProgress = 0f
        )
    }

    fun clearRoomCalibration() {
        calibSamplesN1.clear()
        calibSamplesN2.clear()
        _state.value = _state.value.copy(
            isCalibratingEmptyRoom = false,
            calibrationProgress = 0f,
            isRoomCalibrated = false,
            emptyRoomNoiseN1 = 0f,
            emptyRoomNoiseN2 = 0f,
            emptyRoomStdN1 = 0.02f,
            emptyRoomStdN2 = 0.02f,
            learnedGainN1 = 1.0f,
            learnedGainN2 = 1.0f,
            learnedSamplesCount = 0,
            activeProfileName = null
        )
    }

    fun setAdaptiveAiEnabled(enabled: Boolean) {
        _state.value = _state.value.copy(adaptiveAiEnabled = enabled)
    }

    fun setLearningTarget(target: LearningTarget) {
        _state.value = _state.value.copy(activeLearningTarget = target)
    }

    fun setSensitivity(value: Float) {
        _state.value = _state.value.copy(sensitivity = value.coerceIn(0.3f, 2.5f))
    }

    fun setListening(listening: Boolean) {
        _state.value = _state.value.copy(isListening = listening)
    }

    fun setRoomType(roomType: RoomType) {
        _state.value = _state.value.copy(
            roomType = roomType,
            node1Pos = roomType.defaultN1,
            node2Pos = roomType.defaultN2,
            routerPos = roomType.defaultRouter,
            smoothedTargetPos = Offset(0f, 0.18f),
            smoothedWeights = Triple(0f, 0f, 0f),
            trailHistory = emptyList()
        )
    }

    fun toggleEditPositions() {
        _state.value = _state.value.copy(editPositionsMode = !_state.value.editPositionsMode)
    }

    fun updateNode1Pos(pos: Offset) {
        _state.value = _state.value.copy(
            node1Pos = Offset(pos.x.coerceIn(-0.85f, 0.85f), pos.y.coerceIn(-0.85f, 0.85f))
        )
    }

    fun updateNode2Pos(pos: Offset) {
        _state.value = _state.value.copy(
            node2Pos = Offset(pos.x.coerceIn(-0.85f, 0.85f), pos.y.coerceIn(-0.85f, 0.85f))
        )
    }

    fun updateRouterPos(pos: Offset) {
        _state.value = _state.value.copy(
            routerPos = Offset(pos.x.coerceIn(-0.85f, 0.85f), pos.y.coerceIn(-0.85f, 0.85f))
        )
    }

    fun moveNearestAnchorTo(normalizedPos: Offset) {
        val cur = _state.value
        val d1 = hypot((cur.node1Pos.x - normalizedPos.x).toDouble(), (cur.node1Pos.y - normalizedPos.y).toDouble())
        val d2 = hypot((cur.node2Pos.x - normalizedPos.x).toDouble(), (cur.node2Pos.y - normalizedPos.y).toDouble())
        val dR = hypot((cur.routerPos.x - normalizedPos.x).toDouble(), (cur.routerPos.y - normalizedPos.y).toDouble())

        when {
            d1 <= d2 && d1 <= dR -> updateNode1Pos(normalizedPos)
            d2 <= d1 && d2 <= dR -> updateNode2Pos(normalizedPos)
            else -> updateRouterPos(normalizedPos)
        }
    }

    suspend fun startListening() = withContext(Dispatchers.IO) {
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket(port).apply {
                soTimeout = 300
            }
            val buffer = ByteArray(512)

            while (true) {
                tickCalibrationIfNeeded()

                if (!_state.value.isListening) {
                    kotlinx.coroutines.delay(150)
                    continue
                }

                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    val text = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                    parsePayload(text)
                } catch (_: SocketTimeoutException) {
                    tickCalibrationIfNeeded()
                }
            }
        } catch (e: Exception) {
            _state.value = _state.value.copy(lastError = "Error UDP: ${e.message}")
        } finally {
            sessionLogger?.stopSession()
            socket?.close()
        }
    }

    private fun computeStd(samples: List<Float>, mean: Float): Float {
        if (samples.size < 2) return 0.02f
        val variance = samples.map { (it - mean) * (it - mean) }.average().toFloat()
        return sqrt(variance).coerceIn(0.01f, 0.25f)
    }

    private fun tickCalibrationIfNeeded() {
        val cur = _state.value
        if (!cur.isCalibratingEmptyRoom) return

        val elapsed = System.currentTimeMillis() - calibStartMs
        val progress = (elapsed.toFloat() / calibrationDurationMs.toFloat()).coerceIn(0f, 1f)

        if (elapsed >= calibrationDurationMs) {
            val avgN1 = if (calibSamplesN1.isNotEmpty()) calibSamplesN1.average().toFloat() else cur.node1Intensity
            val avgN2 = if (calibSamplesN2.isNotEmpty()) calibSamplesN2.average().toFloat() else cur.node2Intensity
            val stdN1 = computeStd(calibSamplesN1, avgN1)
            val stdN2 = computeStd(calibSamplesN2, avgN2)

            _state.value = cur.copy(
                isCalibratingEmptyRoom = false,
                calibrationProgress = 1f,
                isRoomCalibrated = true,
                emptyRoomNoiseN1 = avgN1.coerceIn(0f, 0.80f),
                emptyRoomNoiseN2 = avgN2.coerceIn(0f, 0.80f),
                emptyRoomStdN1 = stdN1,
                emptyRoomStdN2 = stdN2
            )
        } else {
            _state.value = cur.copy(calibrationProgress = progress)
        }
    }

    private fun applyOnlineLearning(current: RadarUiState, id: String, rawIntensity: Float): RadarUiState {
        if (!current.adaptiveAiEnabled) return current

        var noise1 = current.emptyRoomNoiseN1
        var noise2 = current.emptyRoomNoiseN2
        var gain1 = current.learnedGainN1
        var gain2 = current.learnedGainN2
        var samples = current.learnedSamplesCount

        when (current.activeLearningTarget) {
            LearningTarget.EMPTY -> {
                if (id == "node_1" && rawIntensity < 0.25f) {
                    noise1 = 0.94f * noise1 + 0.06f * rawIntensity
                    samples += 1
                }
                if (id == "node_2" && rawIntensity < 0.25f) {
                    noise2 = 0.94f * noise2 + 0.06f * rawIntensity
                    samples += 1
                }
            }
            LearningTarget.NEAR_N1 -> {
                if (id == "node_1" && rawIntensity > 0.15f) {
                    val desiredGain = (0.75f / rawIntensity).coerceIn(0.6f, 1.8f)
                    gain1 = 0.94f * gain1 + 0.06f * desiredGain
                    samples += 1
                }
            }
            LearningTarget.NEAR_N2 -> {
                if (id == "node_2" && rawIntensity > 0.15f) {
                    val desiredGain = (0.75f / rawIntensity).coerceIn(0.6f, 1.8f)
                    gain2 = 0.94f * gain2 + 0.06f * desiredGain
                    samples += 1
                }
            }
            LearningTarget.NONE -> {
                if (current.isRoomCalibrated) {
                    if (id == "node_1" && rawIntensity < noise1 + 0.03f) {
                        noise1 = 0.985f * noise1 + 0.015f * rawIntensity
                    }
                    if (id == "node_2" && rawIntensity < noise2 + 0.03f) {
                        noise2 = 0.985f * noise2 + 0.015f * rawIntensity
                    }
                }
            }
        }

        return current.copy(
            emptyRoomNoiseN1 = noise1.coerceIn(0f, 0.80f),
            emptyRoomNoiseN2 = noise2.coerceIn(0f, 0.80f),
            learnedGainN1 = gain1.coerceIn(0.5f, 1.8f),
            learnedGainN2 = gain2.coerceIn(0.5f, 1.8f),
            learnedSamplesCount = samples
        )
    }

    private fun smoothTargetAndWeights(state: RadarUiState): RadarUiState {
        val instantPos = state.computeInstantTargetPos()
        val (instWR, instW1, instW2) = state.computeInstantSpatialWeights()
        val (prevWR, prevW1, prevW2) = state.smoothedWeights

        val posAlpha = if (state.activity >= 0.06f) 0.42f else 0.16f
        val weightAlpha = 0.35f

        val nextPos = Offset(
            x = (1f - posAlpha) * state.smoothedTargetPos.x + posAlpha * instantPos.x,
            y = (1f - posAlpha) * state.smoothedTargetPos.y + posAlpha * instantPos.y
        )

        val nextWeights = Triple(
            (1f - weightAlpha) * prevWR + weightAlpha * instWR,
            (1f - weightAlpha) * prevW1 + weightAlpha * instW1,
            (1f - weightAlpha) * prevW2 + weightAlpha * instW2
        )

        return state.copy(
            smoothedTargetPos = nextPos,
            smoothedWeights = nextWeights
        )
    }

    private fun parsePayload(raw: String) {
        try {
            val json = JSONObject(raw)
            val id = json.optString("id", "")
            val intensity = json.optDouble("intensity", 0.0).toFloat().coerceIn(0f, 1f)
            val pkts = json.optLong("pkts", 0L)

            val current = _state.value
            if (current.isCalibratingEmptyRoom) {
                when (id) {
                    "node_1" -> calibSamplesN1.add(intensity)
                    "node_2" -> calibSamplesN2.add(intensity)
                }
            }

            val baseUpdated = when (id) {
                "node_1" -> current.copy(
                    node1Intensity = intensity,
                    node1Packets = if (pkts > 0) pkts else current.node1Packets,
                    lastError = null
                )
                "node_2" -> current.copy(
                    node2Intensity = intensity,
                    node2Packets = if (pkts > 0) pkts else current.node2Packets,
                    lastError = null
                )
                else -> current
            }

            val aiUpdated = applyOnlineLearning(baseUpdated, id, intensity)
            val smoothedState = smoothTargetAndWeights(aiUpdated)

            val nextTrail = if (smoothedState.activity >= 0.06f) {
                val pt = smoothedState.targetPos
                val lastPt = smoothedState.trailHistory.lastOrNull()
                val movedEnough = lastPt == null ||
                        hypot((pt.x - lastPt.x).toDouble(), (pt.y - lastPt.y).toDouble()) > 0.03
                if (movedEnough) {
                    (smoothedState.trailHistory + pt).takeLast(14)
                } else {
                    smoothedState.trailHistory
                }
            } else {
                smoothedState.trailHistory.drop(1)
            }

            val nextState = smoothedState.copy(trailHistory = nextTrail)
            _state.value = nextState
            sessionLogger?.logSample(nextState)
        } catch (_: Exception) {
            // Ignora tramas no JSON o incompletas
        }
    }
}

class RadarSessionLogger(context: Context) {

    private val logDir: File = File(
        context.getExternalFilesDir(null) ?: context.filesDir,
        "csi_logs"
    )
        .apply { mkdirs() }

    private var currentFile: File? = null
    private var lastWriteMs: Long = 0L
    private var entryCount: Int = 0

    fun isRecording(): Boolean = synchronized(this) { currentFile != null }

    fun currentFilePath(): String? = synchronized(this) { currentFile?.absolutePath }

    fun startNewSession(roomType: RoomType): File = synchronized(this) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(logDir, "csi_log_${roomType.name.lowercase()}_$stamp.jsonl")
        currentFile = file
        entryCount = 0
        lastWriteMs = 0L

        appendRawLineLocked(
            file,
            JSONObject().apply {
                put("type", "session_start")
                put("ts_ms", System.currentTimeMillis())
                put("room_type", roomType.name)
            }.toString()
        )
        return file
    }

    fun stopSession() = synchronized(this) {
        val file = currentFile ?: return@synchronized
        appendRawLineLocked(
            file,
            JSONObject().apply {
                put("type", "session_end")
                put("ts_ms", System.currentTimeMillis())
                put("entries", entryCount)
            }.toString()
        )
        currentFile = null
    }

    fun logSample(state: RadarUiState, minIntervalMs: Long = 150L) {
        synchronized(this) {
            val file = currentFile ?: return@synchronized
            val now = System.currentTimeMillis()
            if (now - lastWriteMs < minIntervalMs) return@synchronized
            lastWriteMs = now

            val (wR, w1, w2) = state.spatialWeights
            val line = JSONObject().apply {
                put("type", "sample")
                put("ts_ms", now)
                put("room", state.roomType.name)
                put("raw_n1", state.node1Intensity)
                put("raw_n2", state.node2Intensity)
                put("n1", state.n1)
                put("n2", state.n2)
                put("activity", state.activity)
                put("pkts_n1", state.node1Packets)
                put("pkts_n2", state.node2Packets)
                put("target_x", state.targetPos.x)
                put("target_y", state.targetPos.y)
                put("w_router", wR)
                put("w_n1", w1)
                put("w_n2", w2)
                put("calibrated", state.isRoomCalibrated)
                put("noise_n1", state.emptyRoomNoiseN1)
                put("noise_n2", state.emptyRoomNoiseN2)
                put("gain_n1", state.learnedGainN1)
                put("gain_n2", state.learnedGainN2)
                put("learn_target", state.activeLearningTarget.name)
                put("status", state.statusLabel)
            }.toString()

            appendRawLineLocked(file, line)
            entryCount++
        }
    }

    fun getRecentSummaryText(maxLines: Int = 40): String {
        val file = currentFilePath()?.let { File(it) } ?: logDir.listFiles()
            ?.filter { it.extension == "jsonl" }
            ?.maxByOrNull { it.lastModified() }
        ?: return "No hay archivos de log todavía."

        val lines = file.readLines()
        val tail = lines.takeLast(maxLines)
        return buildString {
            appendLine("Archivo: ${file.name} (total líneas: ${lines.size})")
            tail.forEach { appendLine(it) }
        }
    }

    private fun appendRawLineLocked(target: File, line: String) {
        try {
            FileWriter(target, true).use { writer ->
                writer.append(line).append('\n')
                writer.flush()
            }
        } catch (_: Exception) {
            // Evita fallos en el hilo de red si el almacenamiento no está disponible
        }
    }
}