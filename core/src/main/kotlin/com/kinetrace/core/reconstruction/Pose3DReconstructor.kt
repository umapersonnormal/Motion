package com.kinetrace.core.reconstruction

import com.kinetrace.core.capture.CaptureData
import com.kinetrace.core.capture.PoseLm
import com.kinetrace.core.depth.FloorEstimator
import com.kinetrace.core.filtering.QuatFilters
import com.kinetrace.core.ik.FootContactDetector
import com.kinetrace.core.ik.FootLocker
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.motion.ClipMeta
import com.kinetrace.core.motion.LocomotionAnalyzer
import com.kinetrace.core.motion.MotionClip
import com.kinetrace.core.skeleton.BodyPart
import com.kinetrace.core.skeleton.HumanSkeleton

class NoBodyDetectedException : Exception("Nenhum corpo humano foi detectado no trecho analisado.")

/**
 * Full monocular 3D reconstruction pipeline: raw capture -> rigged, animated skeleton.
 *
 * Depth sources (all inferred, never measured):
 *  - per-joint depth relative to the hips: BlazePose GHUM 3D world landmarks (learned prior),
 *  - subject-to-camera distance: perspective fit of 3D landmarks to 2D detections ([com.kinetrace.core.depth.RootDepthSolver]),
 *  - ground plane / camera tilt: robust plane fit on foot contacts ([FloorEstimator]),
 *  - temporal and bone-length constraints reduce depth noise.
 */
class Pose3DReconstructor(private val params: ReconstructionParams = ReconstructionParams()) {
    companion object {
        /** Max angular speed (rad/s) allowed for joints whose position is inferred rather than observed. */
        const val MAX_INFERRED_SPEED = 10.0
    }


    fun interface Progress { fun update(stage: String, fraction: Double) }

    fun reconstruct(capture: CaptureData, progress: Progress = Progress { _, _ -> }): MotionClip {
        val first = capture.frames.indexOfFirst { it.pose != null }
        val last = capture.frames.indexOfLast { it.pose != null }
        if (first < 0) throw NoBodyDetectedException()
        val trimmed = CaptureData(capture.header, capture.frames.subList(first, last + 1))
        val n = trimmed.size
        val fps = capture.header.analysisFps

        progress.update("Limpando e filtrando landmarks", 0.05)
        val tracks = LandmarkTracks.build(trimmed, params)

        // ---- floor & camera tilt -------------------------------------------------------------
        progress.update("Estimando chão e inclinação da câmera", 0.25)
        val candidates = ArrayList<Vec3>()
        val footIdx = listOf(
            intArrayOf(PoseLm.LEFT_ANKLE, PoseLm.LEFT_HEEL, PoseLm.LEFT_FOOT_INDEX),
            intArrayOf(PoseLm.RIGHT_ANKLE, PoseLm.RIGHT_HEEL, PoseLm.RIGHT_FOOT_INDEX)
        )
        val step = maxOf(1, n / 1500)
        for (f in 1 until n - 1 step step) {
            if (!tracks.hasPose[f]) continue
            val b = tracks.body[f]
            val lows = footIdx.map { idx -> idx.map { b[it] }.minBy { it.y } }
            val minY = lows.minOf { it.y }
            for ((s, idx) in footIdx.withIndex()) {
                val p = lows[s]
                if (p.y > minY + 0.05) continue
                if (idx.any { tracks.bodyConfidence[f][it] < 0.5f }) continue
                val v = tracks.body[f + 1][idx[0]].distanceTo(tracks.body[f - 1][idx[0]]) * fps / 2
                if (v < 0.6) candidates.add(p)
            }
        }
        if (candidates.size < 3) {
            // Very short clips: no velocity estimate possible, use the lowest foot point of every frame.
            for (f in 0 until n) if (tracks.hasPose[f]) candidates.add(footIdx.flatMap { idx -> idx.map { tracks.body[f][it] } }.minBy { it.y })
        }
        var floor = if (params.estimateFloor) FloorEstimator.estimate(candidates) else FloorEstimator.estimate(emptyList())
        if (params.estimateFloor && !floor.fromFit) {
            // Ground plane unobservable (e.g. straight path across the view): use posture as gravity cue.
            val axes = ArrayList<Vec3>()
            for (f in 0 until n step step) {
                if (!tracks.hasPose[f]) continue
                val b = tracks.body[f]; val c = tracks.bodyConfidence[f]
                if (listOf(PoseLm.LEFT_ANKLE, PoseLm.RIGHT_ANKLE, PoseLm.LEFT_SHOULDER, PoseLm.RIGHT_SHOULDER, PoseLm.LEFT_KNEE, PoseLm.RIGHT_KNEE).any { c[it] < 0.5f }) continue
                var straight = true
                for ((h, k, a) in listOf(Triple(PoseLm.LEFT_HIP, PoseLm.LEFT_KNEE, PoseLm.LEFT_ANKLE), Triple(PoseLm.RIGHT_HIP, PoseLm.RIGHT_KNEE, PoseLm.RIGHT_ANKLE))) {
                    val cosK = (b[h] - b[k]).normalized() dot (b[a] - b[k]).normalized()
                    if (cosK > -0.85) straight = false // knee flexed more than ~30 deg
                }
                if (!straight) continue
                axes.add((Vec3.mid(b[PoseLm.LEFT_SHOULDER], b[PoseLm.RIGHT_SHOULDER]) - Vec3.mid(b[PoseLm.LEFT_ANKLE], b[PoseLm.RIGHT_ANKLE])).normalized())
            }
            FloorEstimator.fromPosture(axes, candidates)?.let { floor = it }
        }
        val align = floor.alignment
        // Align in place (no second copy of the landmark arrays: matters for long videos on phones).
        val floorOffset = Vec3(0.0, floor.floorHeight, 0.0)
        for (f in 0 until n) {
            val b = tracks.body[f]
            for (j in b.indices) b[j] = align.rotate(b[j]) - floorOffset
            for (s in 0 until 2) tracks.hands[s][f]?.let { lm -> for (k in lm.indices) lm[k] = align.rotate(lm[k]) }
        }
        val world = tracks.body
        val hands = tracks.hands

        // ---- skeleton fit ------------------------------------------------------------------------
        progress.update("Medindo proporções do corpo", 0.35)
        val alignedTracks = LandmarkTracks(n, fps, world, tracks.bodyConfidence, tracks.hasPose, hands, tracks.handConfidence,
            tracks.interpolatedFrames, tracks.anomalies, tracks.meanReprojectionErrorPx)
        val proportions = BodyProportions.measure(alignedTracks)
        val skeleton = proportions.buildSkeleton()
        val J = skeleton.size
        val clip = MotionClip(skeleton, fps, n, sourceTimesUs = LongArray(n) { trimmed.frames[it].timestampUs })

        // ---- per-frame rotations -----------------------------------------------------------------
        progress.update("Calculando rotações das articulações", 0.45)
        val solver = JointSolver(skeleton, fps)
        val globals = Array(J) { Quat.IDENTITY }
        val pos = Array(J) { Vec3.ZERO }
        val roots = Array(n) { Vec3.ZERO }
        for (f in 0 until n) {
            solver.solve(world[f], arrayOf(hands[0][f], hands[1][f]), f, fps, globals, pos)
            roots[f] = pos[HumanSkeleton.HIPS]
            for (j in 0 until J) {
                val p = skeleton.parent(j)
                clip.setRotation(f, j, if (p < 0) globals[j] else globals[p].conjugate() * globals[j])
            }
            writeConfidence(clip, f, tracks)
            if (f % 200 == 0) progress.update("Calculando rotações das articulações", 0.45 + 0.25 * f / n)
        }
        progress.update("Suavizando rotações", 0.72)
        var spikes = 0
        val spikeRun = maxOf(1, (0.25 * fps).toInt())
        for (j in 0 until J) {
            val local = Array(n) { clip.rotation(it, j) } // one joint track at a time keeps memory low
            QuatFilters.enforceContinuity(local)
            val repaired = QuatFilters.repairSpikes(local, fps, spikeRun)
            for (f in 0 until n) if (repaired[f]) { spikes++; clip.setConfidence(f, j, minOf(clip.confidence(f, j), 0.4f)) }
            // Low-confidence (inferred) joints may not move faster than a human plausibly can.
            val lowConf = BooleanArray(n) { f -> clip.confidence(f, j) < 0.5f || (f > 0 && clip.confidence(f - 1, j) < 0.5f) }
            QuatFilters.limitRate(local, fps, MAX_INFERRED_SPEED, lowConf)
            val track = if (params.rotationSmoothing > 0.01) {
                val fingers = skeleton.joints[j].part == BodyPart.FINGER
                QuatFilters.oneEuro(local, fps, (if (fingers) 5.0 else 4.0) / params.rotationSmoothing, 4.0 / params.rotationSmoothing)
            } else local
            for (f in 0 until n) clip.setRotation(f, j, track[f])
        }
        // Cross-fade finger/hand rotations where hand tracking starts or stops, so fingers never pop.
        for (s in 0 until 2) {
            val avail = BooleanArray(n) { hands[s][it] != null }
            val radius = maxOf(2, (0.2 * fps).toInt())
            val handJoints = listOf(HumanSkeleton.hand(s == 0)) + HumanSkeleton.FINGERS[s].flatMap { it.toList() }
            for (f in 1 until n) if (avail[f] != avail[f - 1]) {
                val a = maxOf(0, f - radius); val b = minOf(n - 1, f + radius)
                for (j in handJoints) {
                    val track = Array(b - a + 1) { clip.rotation(a + it, j) }
                    val sm = QuatFilters.gaussianSmooth(track, radius / 2.0)
                    for (k in a..b) {
                        val w = 1.0 - kotlin.math.abs(k - f).toDouble() / (radius + 1)
                        clip.setRotation(k, j, Quat.slerp(track[k - a], sm[k - a], w))
                    }
                }
            }
        }
        for (f in 0 until n) {
            val r = roots[f]
            clip.setRoot(f, if (params.rootMotion) r else Vec3(0.0, r.y, 0.0))
        }

        // ---- contacts & foot locking --------------------------------------------------------------
        progress.update("Detectando contato com o chão", 0.8)
        FootContactDetector.detect(clip)
        val slideBefore = FootContactDetector.slideMetric(clip)
        var slideAfter = slideBefore
        if (params.footLocking && params.rootMotion) {
            progress.update("Travando os pés (foot locking + IK)", 0.86)
            FootLocker.apply(clip, params.rootStabilization, grounding = params.grounding)
            slideAfter = FootContactDetector.slideMetric(clip)
        }
        clip.face = com.kinetrace.core.face.FaceReconstruction.build(trimmed.frames, fps)
        progress.update("Analisando locomoção", 0.94)
        clip.locomotion = LocomotionAnalyzer.analyze(clip)

        var lowConf = 0
        for (i in clip.confidence.indices) if (clip.confidence[i] < 0.5f) lowConf++
        val notes = ArrayList<String>()
        notes += "Profundidade (eixo Z) de todas as articulações é inferida por IA a partir de vídeo monocular; não é medida."
        notes += "Distância até a câmera estimada por ajuste de perspectiva assumindo FOV de ${"%.0f".format(params.horizontalFovDeg)}°."
        notes += when {
            floor.fromFit -> "Chão estimado por ajuste de plano nos contatos dos pés (inclinação da câmera ≈ ${"%.1f".format(floor.tiltDeg)}°)."
            floor.fromPosture -> "Plano do chão não observável; vertical estimada pela postura média do corpo (inclinação ≈ ${"%.1f".format(floor.tiltDeg)}°, menos precisa)."
            else -> "Não foi possível estimar o chão: assumida câmera nivelada."
        }
        if (!proportions.handsMeasured) notes += "Mãos não detectadas com confiança suficiente: dedos usam proporções padrão e pose neutra."
        if (tracks.interpolatedFrames > 0) notes += "${tracks.interpolatedFrames} quadro(s) sem corpo detectado foram interpolados (baixa confiança)."

        val camPos = Vec3(0.0, -floor.floorHeight, 0.0)
        clip.meta = ClipMeta(
            sourceName = capture.header.sourceName,
            horizontalFovDeg = params.horizontalFovDeg,
            cameraPosition = camPos,
            cameraRotation = align,
            cameraTiltDeg = floor.tiltDeg,
            floorFitQuality = floor.inlierRatio,
            floorFromFit = floor.fromFit,
            poseDetectionRate = capture.poseDetectionRate(),
            handDetectionRate = capture.handDetectionRate(),
            interpolatedFrames = tracks.interpolatedFrames,
            anomaliesCorrected = tracks.anomalies + spikes,
            inferredJointRatio = lowConf.toDouble() / clip.confidence.size,
            footSlideBefore = slideBefore,
            footSlideAfter = slideAfter,
            notes = notes
        )
        progress.update("Concluído", 1.0)
        return clip
    }

    private fun writeConfidence(clip: MotionClip, f: Int, t: LandmarkTracks) {
        val H = HumanSkeleton
        val c = t.bodyConfidence[f]
        fun m(vararg i: Int) = i.minOf { c[it] }
        fun avg(vararg i: Int) = i.map { c[it] }.average().toFloat()
        val torso = avg(PoseLm.LEFT_HIP, PoseLm.RIGHT_HIP, PoseLm.LEFT_SHOULDER, PoseLm.RIGHT_SHOULDER)
        clip.setConfidence(f, H.HIPS, m(PoseLm.LEFT_HIP, PoseLm.RIGHT_HIP))
        clip.setConfidence(f, H.SPINE, torso); clip.setConfidence(f, H.SPINE1, torso); clip.setConfidence(f, H.SPINE2, torso)
        clip.setConfidence(f, H.NECK, m(PoseLm.LEFT_SHOULDER, PoseLm.RIGHT_SHOULDER))
        clip.setConfidence(f, H.HEAD, avg(PoseLm.NOSE, PoseLm.LEFT_EAR, PoseLm.RIGHT_EAR))
        for (left in listOf(true, false)) {
            val si = if (left) 0 else 1
            val sh = if (left) PoseLm.LEFT_SHOULDER else PoseLm.RIGHT_SHOULDER
            val el = if (left) PoseLm.LEFT_ELBOW else PoseLm.RIGHT_ELBOW
            val wr = if (left) PoseLm.LEFT_WRIST else PoseLm.RIGHT_WRIST
            val ix = if (left) PoseLm.LEFT_INDEX else PoseLm.RIGHT_INDEX
            val pk = if (left) PoseLm.LEFT_PINKY else PoseLm.RIGHT_PINKY
            val hp = if (left) PoseLm.LEFT_HIP else PoseLm.RIGHT_HIP
            val kn = if (left) PoseLm.LEFT_KNEE else PoseLm.RIGHT_KNEE
            val an = if (left) PoseLm.LEFT_ANKLE else PoseLm.RIGHT_ANKLE
            val he = if (left) PoseLm.LEFT_HEEL else PoseLm.RIGHT_HEEL
            val to = if (left) PoseLm.LEFT_FOOT_INDEX else PoseLm.RIGHT_FOOT_INDEX
            clip.setConfidence(f, H.shoulder(left), c[sh])
            clip.setConfidence(f, H.arm(left), m(sh, el))
            clip.setConfidence(f, H.foreArm(left), m(el, wr))
            val handC = t.handConfidence[si][f]
            val hasHand = t.hands[si][f] != null
            clip.setConfidence(f, H.hand(left), if (hasHand) minOf(handC, c[wr]) else m(wr, ix, pk) * 0.6f)
            for (fi in 0 until 5) for (k in 0 until 3) clip.setConfidence(f, H.FINGERS[si][fi][k], if (hasHand) handC else 0.1f)
            clip.setConfidence(f, H.upLeg(left), m(hp, kn))
            clip.setConfidence(f, H.leg(left), m(kn, an))
            clip.setConfidence(f, H.foot(left), m(an, he, to))
            clip.setConfidence(f, H.toe(left), m(he, to))
        }
    }
}
