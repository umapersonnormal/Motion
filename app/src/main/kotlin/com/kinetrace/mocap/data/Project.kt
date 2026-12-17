package com.kinetrace.mocap.data

import org.json.JSONObject

enum class ProjectStatus { NEW, ANALYZING, READY, FAILED }

/** Analysis settings chosen for a project (kept so a project can be re-processed identically). */
data class AnalysisConfig(
    val trimStartMs: Long = 0,
    val trimEndMs: Long = Long.MAX_VALUE,
    val fps: Double = 30.0,
    val poseModel: String = "pose_landmarker_full.task",
    val trackHands: Boolean = true,
    val trackFace: Boolean = true,
    val maxSide: Int = 960,
    val useGpu: Boolean = true,
    val fovDeg: Double = 69.0,
    val smoothing: Double = 0.8,
    val footLocking: Boolean = true,
    val rootMotion: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("trimStartMs", trimStartMs); put("trimEndMs", trimEndMs); put("fps", fps); put("poseModel", poseModel)
        put("trackHands", trackHands); put("trackFace", trackFace); put("maxSide", maxSide); put("useGpu", useGpu); put("fovDeg", fovDeg)
        put("smoothing", smoothing); put("footLocking", footLocking); put("rootMotion", rootMotion)
    }

    companion object {
        fun fromJson(o: JSONObject?) = if (o == null) AnalysisConfig() else AnalysisConfig(
            trimStartMs = o.optLong("trimStartMs", 0), trimEndMs = o.optLong("trimEndMs", Long.MAX_VALUE),
            fps = o.optDouble("fps", 30.0), poseModel = o.optString("poseModel", "pose_landmarker_full.task"),
            trackHands = o.optBoolean("trackHands", true), trackFace = o.optBoolean("trackFace", true), maxSide = o.optInt("maxSide", 960), useGpu = o.optBoolean("useGpu", true),
            fovDeg = o.optDouble("fovDeg", 69.0), smoothing = o.optDouble("smoothing", 0.8),
            footLocking = o.optBoolean("footLocking", true), rootMotion = o.optBoolean("rootMotion", true)
        )
    }
}

data class VideoInfo(
    val uri: String,
    val displayName: String,
    val mimeType: String,
    val durationMs: Long,
    /** Size as displayed (rotation applied). */
    val width: Int,
    val height: Int,
    val rotation: Int,
    val frameRate: Double,
    val sizeBytes: Long
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("uri", uri); put("displayName", displayName); put("mimeType", mimeType); put("durationMs", durationMs)
        put("width", width); put("height", height); put("rotation", rotation); put("frameRate", frameRate); put("sizeBytes", sizeBytes)
    }

    companion object {
        fun fromJson(o: JSONObject) = VideoInfo(
            o.getString("uri"), o.optString("displayName"), o.optString("mimeType"), o.optLong("durationMs"),
            o.optInt("width"), o.optInt("height"), o.optInt("rotation"), o.optDouble("frameRate", 30.0), o.optLong("sizeBytes")
        )
    }
}

data class Project(
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val video: VideoInfo,
    val config: AnalysisConfig,
    val status: ProjectStatus,
    val frameCount: Int = 0,
    val durationSec: Double = 0.0,
    val error: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name); put("createdAt", createdAt); put("updatedAt", updatedAt)
        put("video", video.toJson()); put("config", config.toJson()); put("status", status.name)
        put("frameCount", frameCount); put("durationSec", durationSec); error?.let { put("error", it) }
    }

    companion object {
        fun fromJson(o: JSONObject) = Project(
            id = o.getString("id"), name = o.optString("name"), createdAt = o.optLong("createdAt"), updatedAt = o.optLong("updatedAt"),
            video = VideoInfo.fromJson(o.getJSONObject("video")), config = AnalysisConfig.fromJson(o.optJSONObject("config")),
            status = runCatching { ProjectStatus.valueOf(o.optString("status")) }.getOrDefault(ProjectStatus.NEW),
            frameCount = o.optInt("frameCount"), durationSec = o.optDouble("durationSec", 0.0),
            error = if (o.has("error")) o.getString("error") else null
        )
    }
}
