package com.kinetrace.core.capture

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * Compact big-endian binary format ("KTCAP") for raw captures. Frames are streamed to disk during
 * analysis so long videos never need to be held in memory.
 *
 * Layout: magic "KTCAP" | int version | header fields | frames until EOF.
 * Frame: long tsUs | byte flags (1=pose, 2=left hand, 4=right hand, 8=face, 16=face matrix) | payloads.
 * Version 2 adds the face (blendshapes, optional matrix); version 1 files are still read.
 */
object CaptureIO {
    private val MAGIC = byteArrayOf('K'.code.toByte(), 'T'.code.toByte(), 'C'.code.toByte(), 'A'.code.toByte(), 'P'.code.toByte())
    const val VERSION = 2

    class Writer(out: OutputStream, header: CaptureHeader) : Closeable {
        private val dos = DataOutputStream(BufferedOutputStream(out, 1 shl 16))
        var framesWritten = 0
            private set

        init {
            dos.write(MAGIC)
            dos.writeInt(VERSION)
            dos.writeInt(header.frameWidth)
            dos.writeInt(header.frameHeight)
            dos.writeDouble(header.sourceFps)
            dos.writeDouble(header.analysisFps)
            dos.writeUTF(header.poseModel)
            dos.writeUTF(header.handModel)
            dos.writeUTF(header.sourceName)
        }

        fun write(frame: CaptureFrame) {
            dos.writeLong(frame.timestampUs)
            var flags = 0
            if (frame.pose != null) flags = flags or 1
            if (frame.leftHand != null) flags = flags or 2
            if (frame.rightHand != null) flags = flags or 4
            if (frame.face != null) flags = flags or 8
            if (frame.face?.transform != null) flags = flags or 16
            dos.writeByte(flags)
            frame.pose?.let { p ->
                for (v in p.image) dos.writeFloat(v)
                for (v in p.world) dos.writeFloat(v)
            }
            for (h in listOf(frame.leftHand, frame.rightHand)) {
                if (h == null) continue
                dos.writeFloat(h.score)
                for (v in h.image) dos.writeFloat(v)
                for (v in h.world) dos.writeFloat(v)
            }
            frame.face?.let { fc ->
                dos.writeFloat(fc.score)
                for (v in fc.blendshapes) dos.writeFloat(v)
                fc.transform?.let { m -> for (v in m) dos.writeFloat(v) }
            }
            framesWritten++
        }

        fun flush() = dos.flush()
        override fun close() = dos.close()
    }

    fun writer(file: File, header: CaptureHeader) = Writer(FileOutputStream(file), header)

    fun read(file: File): CaptureData = FileInputStream(file).use { read(it) }

    fun read(input: InputStream): CaptureData {
        val dis = DataInputStream(BufferedInputStream(input, 1 shl 16))
        val magic = ByteArray(5)
        dis.readFully(magic)
        require(magic.contentEquals(MAGIC)) { "Not a KineTrace capture file" }
        val version = dis.readInt()
        require(version in 1..VERSION) { "Unsupported capture version $version" }
        val header = CaptureHeader(
            frameWidth = dis.readInt(),
            frameHeight = dis.readInt(),
            sourceFps = dis.readDouble(),
            analysisFps = dis.readDouble(),
            poseModel = dis.readUTF(),
            handModel = dis.readUTF(),
            sourceName = dis.readUTF()
        )
        val frames = ArrayList<CaptureFrame>()
        while (true) {
            val ts = try { dis.readLong() } catch (e: EOFException) { break }
            val flags = dis.readUnsignedByte()
            try {
                val pose = if (flags and 1 != 0) {
                    PoseObservation(readFloats(dis, PoseLm.COUNT * 5), readFloats(dis, PoseLm.COUNT * 3))
                } else null
                val left = if (flags and 2 != 0) readHand(dis) else null
                val right = if (flags and 4 != 0) readHand(dis) else null
                val face = if (flags and 8 != 0) {
                    val score = dis.readFloat()
                    val bs = readFloats(dis, FaceLm.COUNT)
                    FaceObservation(score, bs, if (flags and 16 != 0) readFloats(dis, 16) else null)
                } else null
                frames.add(CaptureFrame(ts, pose, left, right, face))
            } catch (e: EOFException) {
                break // truncated last frame (e.g. analysis interrupted): keep what is complete
            }
        }
        return CaptureData(header, frames)
    }

    private fun readHand(dis: DataInputStream): HandObservation {
        val score = dis.readFloat()
        return HandObservation(score, readFloats(dis, HandLm.COUNT * 3), readFloats(dis, HandLm.COUNT * 3))
    }

    private fun readFloats(dis: DataInputStream, n: Int): FloatArray {
        val a = FloatArray(n)
        for (i in 0 until n) a[i] = dis.readFloat()
        return a
    }
}
