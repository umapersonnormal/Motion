package com.kinetrace.core.motion

import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.skeleton.JointDef
import com.kinetrace.core.skeleton.Skeleton
import com.kinetrace.core.skeleton.BodyPart
import com.kinetrace.core.skeleton.Side
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Binary persistence of a [MotionClip] (project file). */
object ClipIO {
    private const val MAGIC = 0x4B54434C // "KTCL"
    /** 2 adds the face track; version 1 clips are still read. */
    private const val VERSION = 2

    fun write(clip: MotionClip, file: File) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.outputStream().use { write(clip, it) }
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    fun write(clip: MotionClip, out: OutputStream) {
        val d = DataOutputStream(BufferedOutputStream(out, 1 shl 16))
        d.writeInt(MAGIC); d.writeInt(VERSION)
        val sk = clip.skeleton
        d.writeInt(sk.size)
        for (j in 0 until sk.size) {
            val jd = sk.joints[j]
            d.writeUTF(jd.name); d.writeInt(jd.parent); d.writeByte(jd.side.ordinal); d.writeByte(jd.part.ordinal)
            writeVec(d, sk.restOffsets[j])
            val es = sk.endSites[j]
            d.writeBoolean(es != null)
            if (es != null) writeVec(d, es)
        }
        d.writeDouble(clip.fps); d.writeInt(clip.frameCount)
        for (v in clip.rootPositions) d.writeFloat(v)
        for (v in clip.rotations) d.writeFloat(v)
        for (v in clip.confidence) d.writeFloat(v)
        d.write(clip.contacts)
        for (v in clip.sourceTimesUs) d.writeLong(v)
        val m = clip.meta
        d.writeUTF(m.sourceName); d.writeDouble(m.horizontalFovDeg)
        writeVec(d, m.cameraPosition)
        d.writeDouble(m.cameraRotation.w); d.writeDouble(m.cameraRotation.x); d.writeDouble(m.cameraRotation.y); d.writeDouble(m.cameraRotation.z)
        d.writeDouble(m.cameraTiltDeg); d.writeDouble(m.floorFitQuality); d.writeBoolean(m.floorFromFit)
        d.writeDouble(m.poseDetectionRate); d.writeDouble(m.handDetectionRate)
        d.writeInt(m.interpolatedFrames); d.writeInt(m.anomaliesCorrected); d.writeDouble(m.inferredJointRatio)
        d.writeDouble(m.footSlideBefore); d.writeDouble(m.footSlideAfter)
        d.writeInt(m.notes.size); m.notes.forEach { d.writeUTF(it) }
        val loco = clip.locomotion
        d.writeBoolean(loco != null)
        if (loco != null) {
            d.writeInt(loco.segments.size)
            loco.segments.forEach { d.writeInt(it.start); d.writeInt(it.end); d.writeByte(it.state.ordinal) }
            d.writeInt(loco.steps); d.writeDouble(loco.distanceMeters); d.writeDouble(loco.averageSpeed)
            d.writeDouble(loco.maxSpeed); d.writeDouble(loco.cadenceStepsPerMin)
        }
        val face = clip.face
        d.writeBoolean(face != null)
        if (face != null) {
            d.writeInt(FaceTrack.CH)
            for (v in face.weights) d.writeFloat(v)
            for (v in face.confidence) d.writeFloat(v)
        }
        d.flush()
    }

    fun read(file: File): MotionClip = file.inputStream().use { read(it) }

    fun read(input: InputStream): MotionClip {
        val d = DataInputStream(BufferedInputStream(input, 1 shl 16))
        require(d.readInt() == MAGIC) { "Not a KineTrace clip" }
        val version = d.readInt()
        require(version in 1..VERSION) { "Unsupported clip version" }
        val n = d.readInt()
        val joints = ArrayList<JointDef>(n)
        val offsets = Array(n) { Vec3.ZERO }
        val ends = HashMap<Int, Vec3>()
        for (j in 0 until n) {
            val name = d.readUTF(); val parent = d.readInt()
            val side = Side.entries[d.readByte().toInt()]; val part = BodyPart.entries[d.readByte().toInt()]
            joints.add(JointDef(name, parent, side, part))
            offsets[j] = readVec(d)
            if (d.readBoolean()) ends[j] = readVec(d)
        }
        val sk = Skeleton(joints, offsets, ends)
        val fps = d.readDouble(); val fc = d.readInt()
        val root = FloatArray(fc * 3) { d.readFloat() }
        val rot = FloatArray(fc * n * 4) { d.readFloat() }
        val conf = FloatArray(fc * n) { d.readFloat() }
        val contacts = ByteArray(fc * 2); d.readFully(contacts)
        val times = LongArray(fc) { d.readLong() }
        val meta = ClipMeta(
            sourceName = d.readUTF(), horizontalFovDeg = d.readDouble(), cameraPosition = readVec(d),
            cameraRotation = Quat(d.readDouble(), d.readDouble(), d.readDouble(), d.readDouble()),
            cameraTiltDeg = d.readDouble(), floorFitQuality = d.readDouble(), floorFromFit = d.readBoolean(),
            poseDetectionRate = d.readDouble(), handDetectionRate = d.readDouble(),
            interpolatedFrames = d.readInt(), anomaliesCorrected = d.readInt(), inferredJointRatio = d.readDouble(),
            footSlideBefore = d.readDouble(), footSlideAfter = d.readDouble(),
            notes = List(d.readInt()) { d.readUTF() }
        )
        val loco = if (d.readBoolean()) {
            val segs = List(d.readInt()) { LocomotionSegment(d.readInt(), d.readInt(), LocomotionState.entries[d.readByte().toInt()]) }
            LocomotionSummary(segs, d.readInt(), d.readDouble(), d.readDouble(), d.readDouble(), d.readDouble())
        } else null
        val face = if (version >= 2 && d.readBoolean()) {
            val ch = d.readInt()
            require(ch == FaceTrack.CH) { "Unsupported face channel count $ch" }
            FaceTrack(fc, FloatArray(fc * ch) { d.readFloat() }, FloatArray(fc) { d.readFloat() })
        } else null
        return MotionClip(sk, fps, fc, root, rot, conf, contacts, times, meta, loco, face)
    }

    private fun writeVec(d: DataOutputStream, v: Vec3) { d.writeDouble(v.x); d.writeDouble(v.y); d.writeDouble(v.z) }
    private fun readVec(d: DataInputStream) = Vec3(d.readDouble(), d.readDouble(), d.readDouble())
}
