package com.kinetrace.core.export

import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.motion.MotionClip
import java.io.Writer
import java.util.Locale

/** Complete skeleton + animation data as JSON (streamed; safe for long clips). */
object JsonExporter {
    private fun esc(s: String) = buildString {
        append('"')
        for (c in s) when (c) {
            '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
            else -> if (c < ' ') append(String.format("\\u%04x", c.code)) else append(c)
        }
        append('"')
    }

    private fun n(v: Double) = if (v.isFinite()) String.format(Locale.US, "%.6g", v) else "null"
    private fun v3(v: Vec3) = "[${n(v.x)},${n(v.y)},${n(v.z)}]"
    private fun q(v: Quat) = "[${n(v.w)},${n(v.x)},${n(v.y)},${n(v.z)}]"

    fun write(clip: MotionClip, out: Writer, includePositions: Boolean = true) {
        val sk = clip.skeleton
        val m = clip.meta
        out.write("{\n\"format\":\"KineTrace Motion JSON\",\"version\":1,\n")
        out.write("\"fps\":${n(clip.fps)},\"frameCount\":${clip.frameCount},\"durationSeconds\":${n(clip.durationSeconds)},\n")
        out.write("\"coordinateSystem\":{\"up\":\"+Y\",\"forward\":\"+Z\",\"handedness\":\"right\",\"units\":\"meters\",\"rotationFormat\":\"quaternion [w,x,y,z], local, relative to rest pose\"},\n")
        out.write("\"skeleton\":{\"joints\":[\n")
        for (j in 0 until sk.size) {
            val jd = sk.joints[j]
            out.write("{\"index\":$j,\"name\":${esc(jd.name)},\"parent\":${jd.parent},\"side\":${esc(jd.side.name)},\"part\":${esc(jd.part.name)},\"restOffset\":${v3(sk.restOffsets[j])}")
            sk.endSites[j]?.let { out.write(",\"endSite\":${v3(it)}") }
            out.write(if (j < sk.size - 1) "},\n" else "}\n")
        }
        out.write("]},\n")
        out.write("\"capture\":{\"source\":${esc(m.sourceName)},\"horizontalFovDeg\":${n(m.horizontalFovDeg)},\"cameraPosition\":${v3(m.cameraPosition)},\"cameraRotation\":${q(m.cameraRotation)},")
        out.write("\"cameraTiltDeg\":${n(m.cameraTiltDeg)},\"floorFromFit\":${m.floorFromFit},\"poseDetectionRate\":${n(m.poseDetectionRate)},\"handDetectionRate\":${n(m.handDetectionRate)},")
        out.write("\"interpolatedFrames\":${m.interpolatedFrames},\"anomaliesCorrected\":${m.anomaliesCorrected},\"inferredJointRatio\":${n(m.inferredJointRatio)},")
        out.write("\"footSlideBefore\":${n(m.footSlideBefore)},\"footSlideAfter\":${n(m.footSlideAfter)},")
        out.write("\"depthIsInferred\":true,\"notes\":[${m.notes.joinToString(",") { esc(it) }}]},\n")
        clip.locomotion?.let { l ->
            out.write("\"locomotion\":{\"steps\":${l.steps},\"distanceMeters\":${n(l.distanceMeters)},\"averageSpeed\":${n(l.averageSpeed)},\"maxSpeed\":${n(l.maxSpeed)},\"cadenceStepsPerMin\":${n(l.cadenceStepsPerMin)},\"segments\":[")
            out.write(l.segments.joinToString(",") { "{\"start\":${it.start},\"end\":${it.end},\"state\":${esc(it.state.name)}}" })
            out.write("]},\n")
        }
        clip.face?.let { fc ->
            out.write("\"face\":{\"model\":\"MediaPipe Face Landmarker blendshapes\",\"coverage\":${n(fc.coverage())},\"channels\":[")
            out.write(com.kinetrace.core.capture.FaceLm.CHANNELS.joinToString(",") { esc(it) })
            out.write("],\"note\":\"Left/Right are the subject's own sides; per frame: face weights 0..1 and faceConfidence (0 = not seen, relaxed to neutral)\"},\n")
        }
        out.write("\"frames\":[\n")
        val pos = Array(sk.size) { Vec3.ZERO }
        val rot = Array(sk.size) { Quat.IDENTITY }
        val sb = StringBuilder()
        for (f in 0 until clip.frameCount) {
            sb.setLength(0)
            val local = clip.localRotations(f)
            sb.append("{\"frame\":").append(f).append(",\"time\":").append(n(clip.timeOf(f)))
                .append(",\"sourceTimeUs\":").append(clip.sourceTimesUs[f])
                .append(",\"root\":").append(v3(clip.root(f)))
                .append(",\"rotations\":[").append(local.joinToString(",") { q(it) }).append(']')
            if (includePositions) {
                sk.forwardKinematics(clip.root(f), local, pos, rot)
                sb.append(",\"positions\":[").append(pos.joinToString(",") { v3(it) }).append(']')
            }
            sb.append(",\"confidence\":[").append((0 until sk.size).joinToString(",") { String.format(Locale.US, "%.3f", clip.confidence(f, it)) }).append(']')
            sb.append(",\"contacts\":[").append(clip.contact(f, true)).append(',').append(clip.contact(f, false)).append(']')
            clip.face?.let { fc ->
                sb.append(",\"face\":[")
                for (c in 0 until com.kinetrace.core.motion.FaceTrack.CH) { if (c > 0) sb.append(','); sb.append(String.format(Locale.US, "%.3f", fc.get(f, c))) }
                sb.append("],\"faceConfidence\":").append(String.format(Locale.US, "%.2f", fc.confidence[f]))
            }
            sb.append('}')
            if (f < clip.frameCount - 1) sb.append(',')
            sb.append('\n')
            out.write(sb.toString())
        }
        out.write("]\n}\n")
        out.flush()
    }
}
