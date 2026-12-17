package com.kinetrace.core.export

import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.motion.MotionClip
import java.io.Writer
import java.util.Locale

/** CSV with world-space joint coordinates (metres, Y-up), per-joint confidence and foot contacts. */
object CsvExporter {
    fun write(clip: MotionClip, out: Writer) {
        val sk = clip.skeleton
        val sb = StringBuilder("frame,time_s,source_time_s")
        for (j in 0 until sk.size) {
            val n = sk.name(j)
            sb.append(",${n}_x,${n}_y,${n}_z,${n}_conf")
        }
        sb.append(",contact_left,contact_right")
        val face = clip.face
        if (face != null) { for (c in com.kinetrace.core.capture.FaceLm.CHANNELS) sb.append(",face_").append(c); sb.append(",face_confidence") }
        sb.append('\n')
        out.write(sb.toString())
        val pos = Array(sk.size) { Vec3.ZERO }
        val rot = Array(sk.size) { Quat.IDENTITY }
        for (f in 0 until clip.frameCount) {
            sb.setLength(0)
            sk.forwardKinematics(clip.root(f), clip.localRotations(f), pos, rot)
            sb.append(f).append(',').append(String.format(Locale.US, "%.5f", clip.timeOf(f)))
                .append(',').append(String.format(Locale.US, "%.5f", clip.sourceTimesUs[f] / 1e6))
            for (j in 0 until sk.size) {
                val p = pos[j]
                sb.append(String.format(Locale.US, ",%.5f,%.5f,%.5f,%.3f", p.x, p.y, p.z, clip.confidence(f, j)))
            }
            sb.append(',').append(if (clip.contact(f, true)) 1 else 0).append(',').append(if (clip.contact(f, false)) 1 else 0)
            if (face != null) {
                for (c in 0 until com.kinetrace.core.motion.FaceTrack.CH) sb.append(String.format(Locale.US, ",%.3f", face.get(f, c)))
                sb.append(String.format(Locale.US, ",%.2f", face.confidence[f]))
            }
            sb.append('\n')
            out.write(sb.toString())
        }
        out.flush()
    }
}
