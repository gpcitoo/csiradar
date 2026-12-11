package com.example.csiradar

import android.content.Context
import androidx.compose.ui.geometry.Offset
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class SavedCalibrationProfile(
    val name: String,
    val createdAtMs: Long,
    val roomType: RoomType,
    val sensitivity: Float,
    val isRoomCalibrated: Boolean,
    val emptyRoomNoiseN1: Float,
    val emptyRoomNoiseN2: Float,
    val emptyRoomStdN1: Float,
    val emptyRoomStdN2: Float,
    val learnedGainN1: Float,
    val learnedGainN2: Float,
    val learnedSamplesCount: Int,
    val node1Pos: Offset,
    val node2Pos: Offset,
    val routerPos: Offset
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("created_at_ms", createdAtMs)
        put("room_type", roomType.name)
        put("sensitivity", sensitivity)
        put("is_room_calibrated", isRoomCalibrated)
        put("empty_noise_n1", emptyRoomNoiseN1)
        put("empty_noise_n2", emptyRoomNoiseN2)
        put("empty_std_n1", emptyRoomStdN1)
        put("empty_std_n2", emptyRoomStdN2)
        put("learned_gain_n1", learnedGainN1)
        put("learned_gain_n2", learnedGainN2)
        put("learned_samples_count", learnedSamplesCount)
        put("node1_x", node1Pos.x)
        put("node1_y", node1Pos.y)
        put("node2_x", node2Pos.x)
        put("node2_y", node2Pos.y)
        put("router_x", routerPos.x)
        put("router_y", routerPos.y)
    }

    companion object {
        fun fromState(profileName: String, state: RadarUiState): SavedCalibrationProfile {
            return SavedCalibrationProfile(
                name = profileName.trim(),
                createdAtMs = System.currentTimeMillis(),
                roomType = state.roomType,
                sensitivity = state.sensitivity,
                isRoomCalibrated = state.isRoomCalibrated,
                emptyRoomNoiseN1 = state.emptyRoomNoiseN1,
                emptyRoomNoiseN2 = state.emptyRoomNoiseN2,
                emptyRoomStdN1 = state.emptyRoomStdN1,
                emptyRoomStdN2 = state.emptyRoomStdN2,
                learnedGainN1 = state.learnedGainN1,
                learnedGainN2 = state.learnedGainN2,
                learnedSamplesCount = state.learnedSamplesCount,
                node1Pos = state.node1Pos,
                node2Pos = state.node2Pos,
                routerPos = state.routerPos
            )
        }

        fun fromJson(json: JSONObject): SavedCalibrationProfile? {
            val rawName = json.optString("name", "").trim()
            if (rawName.isEmpty()) return null
            val roomName = json.optString("room_type", RoomType.LIVING.name)
            val room = RoomType.entries.firstOrNull { it.name == roomName } ?: RoomType.LIVING

            return SavedCalibrationProfile(
                name = rawName,
                createdAtMs = json.optLong("created_at_ms", 0L),
                roomType = room,
                sensitivity = json.optDouble("sensitivity", 1.2).toFloat().coerceIn(0.3f, 2.5f),
                isRoomCalibrated = json.optBoolean("is_room_calibrated", false),
                emptyRoomNoiseN1 = json.optDouble("empty_noise_n1", 0.0).toFloat().coerceIn(0f, 0.80f),
                emptyRoomNoiseN2 = json.optDouble("empty_noise_n2", 0.0).toFloat().coerceIn(0f, 0.80f),
                emptyRoomStdN1 = json.optDouble("empty_std_n1", 0.02).toFloat().coerceIn(0.01f, 0.25f),
                emptyRoomStdN2 = json.optDouble("empty_std_n2", 0.02).toFloat().coerceIn(0.01f, 0.25f),
                learnedGainN1 = json.optDouble("learned_gain_n1", 1.0).toFloat().coerceIn(0.5f, 1.8f),
                learnedGainN2 = json.optDouble("learned_gain_n2", 1.0).toFloat().coerceIn(0.5f, 1.8f),
                learnedSamplesCount = json.optInt("learned_samples_count", 0).coerceAtLeast(0),
                node1Pos = Offset(
                    json.optDouble("node1_x", room.defaultN1.x.toDouble()).toFloat().coerceIn(-0.85f, 0.85f),
                    json.optDouble("node1_y", room.defaultN1.y.toDouble()).toFloat().coerceIn(-0.85f, 0.85f)
                ),
                node2Pos = Offset(
                    json.optDouble("node2_x", room.defaultN2.x.toDouble()).toFloat().coerceIn(-0.85f, 0.85f),
                    json.optDouble("node2_y", room.defaultN2.y.toDouble()).toFloat().coerceIn(-0.85f, 0.85f)
                ),
                routerPos = Offset(
                    json.optDouble("router_x", room.defaultRouter.x.toDouble()).toFloat().coerceIn(-0.85f, 0.85f),
                    json.optDouble("router_y", room.defaultRouter.y.toDouble()).toFloat().coerceIn(-0.85f, 0.85f)
                )
            )
        }
    }
}

class CalibrationProfileManager(context: Context) {

    private val storageFile: File = File(
        context.getExternalFilesDir(null) ?: context.filesDir,
        "calibration_profiles.json"
    )

    @Synchronized
    fun listProfiles(): List<SavedCalibrationProfile> {
        if (!storageFile.exists()) return emptyList()
        return try {
            val content = storageFile.readText(Charsets.UTF_8)
            if (content.isBlank()) return emptyList()
            val arr = JSONArray(content)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    SavedCalibrationProfile.fromJson(obj)?.let { add(it) }
                }
            }.sortedByDescending { it.createdAtMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun saveProfile(profile: SavedCalibrationProfile): List<SavedCalibrationProfile> {
        val cleanName = profile.name.trim()
        if (cleanName.isEmpty()) return listProfiles()
        val updatedEntry = profile.copy(name = cleanName, createdAtMs = System.currentTimeMillis())
        val current = listProfiles().filterNot { it.name.equals(cleanName, ignoreCase = true) }
        val nextList = listOf(updatedEntry) + current
        writeProfiles(nextList)
        return nextList
    }

    @Synchronized
    fun deleteProfile(name: String): List<SavedCalibrationProfile> {
        val nextList = listProfiles().filterNot { it.name.equals(name.trim(), ignoreCase = true) }
        writeProfiles(nextList)
        return nextList
    }

    private fun writeProfiles(profiles: List<SavedCalibrationProfile>) {
        val arr = JSONArray()
        profiles.forEach { arr.put(it.toJson()) }
        storageFile.parentFile?.mkdirs()
        storageFile.writeText(arr.toString(2), Charsets.UTF_8)
    }
}