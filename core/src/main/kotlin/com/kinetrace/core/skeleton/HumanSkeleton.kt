package com.kinetrace.core.skeleton

enum class Side { CENTER, LEFT, RIGHT }

enum class BodyPart { TORSO, HEAD, ARM, HAND, FINGER, LEG, FOOT }

data class JointDef(val name: String, val parent: Int, val side: Side, val part: BodyPart)

/**
 * Fixed 52-joint humanoid hierarchy (names follow the widespread "Hips/Spine/LeftUpLeg" convention so
 * that Blender, Unity Humanoid, Unreal retargeting and Godot recognise the bones automatically).
 */
object HumanSkeleton {
    val joints: List<JointDef>
    private val byName = HashMap<String, Int>()

    const val FINGER_COUNT = 5
    val FINGER_NAMES = listOf("Thumb", "Index", "Middle", "Ring", "Pinky")

    // Indices of the main joints (resolved at init).
    val HIPS: Int; val SPINE: Int; val SPINE1: Int; val SPINE2: Int; val NECK: Int; val HEAD: Int
    val L_SHOULDER: Int; val L_ARM: Int; val L_FOREARM: Int; val L_HAND: Int
    val R_SHOULDER: Int; val R_ARM: Int; val R_FOREARM: Int; val R_HAND: Int
    val L_UPLEG: Int; val L_LEG: Int; val L_FOOT: Int; val L_TOE: Int
    val R_UPLEG: Int; val R_LEG: Int; val R_FOOT: Int; val R_TOE: Int

    /** [side 0=left,1=right][finger][segment 0..2] -> joint index */
    val FINGERS: Array<Array<IntArray>>

    init {
        val list = ArrayList<JointDef>()
        fun add(name: String, parent: String?, side: Side, part: BodyPart): Int {
            val p = parent?.let { byName.getValue(it) } ?: -1
            list.add(JointDef(name, p, side, part))
            byName[name] = list.size - 1
            return list.size - 1
        }
        add("Hips", null, Side.CENTER, BodyPart.TORSO)
        add("Spine", "Hips", Side.CENTER, BodyPart.TORSO)
        add("Spine1", "Spine", Side.CENTER, BodyPart.TORSO)
        add("Spine2", "Spine1", Side.CENTER, BodyPart.TORSO)
        add("Neck", "Spine2", Side.CENTER, BodyPart.HEAD)
        add("Head", "Neck", Side.CENTER, BodyPart.HEAD)
        val fingers = Array(2) { Array(FINGER_COUNT) { IntArray(3) } }
        for ((si, sideName) in listOf("Left", "Right").withIndex()) {
            val side = if (si == 0) Side.LEFT else Side.RIGHT
            add("${sideName}Shoulder", "Spine2", side, BodyPart.ARM)
            add("${sideName}Arm", "${sideName}Shoulder", side, BodyPart.ARM)
            add("${sideName}ForeArm", "${sideName}Arm", side, BodyPart.ARM)
            add("${sideName}Hand", "${sideName}ForeArm", side, BodyPart.HAND)
            for ((fi, f) in FINGER_NAMES.withIndex()) {
                var parent = "${sideName}Hand"
                for (k in 1..3) {
                    val n = "${sideName}Hand$f$k"
                    fingers[si][fi][k - 1] = add(n, parent, side, BodyPart.FINGER)
                    parent = n
                }
            }
        }
        for (sideName in listOf("Left", "Right")) {
            val side = if (sideName == "Left") Side.LEFT else Side.RIGHT
            add("${sideName}UpLeg", "Hips", side, BodyPart.LEG)
            add("${sideName}Leg", "${sideName}UpLeg", side, BodyPart.LEG)
            add("${sideName}Foot", "${sideName}Leg", side, BodyPart.FOOT)
            add("${sideName}ToeBase", "${sideName}Foot", side, BodyPart.FOOT)
        }
        joints = list
        HIPS = idx("Hips"); SPINE = idx("Spine"); SPINE1 = idx("Spine1"); SPINE2 = idx("Spine2"); NECK = idx("Neck"); HEAD = idx("Head")
        L_SHOULDER = idx("LeftShoulder"); L_ARM = idx("LeftArm"); L_FOREARM = idx("LeftForeArm"); L_HAND = idx("LeftHand")
        R_SHOULDER = idx("RightShoulder"); R_ARM = idx("RightArm"); R_FOREARM = idx("RightForeArm"); R_HAND = idx("RightHand")
        L_UPLEG = idx("LeftUpLeg"); L_LEG = idx("LeftLeg"); L_FOOT = idx("LeftFoot"); L_TOE = idx("LeftToeBase")
        R_UPLEG = idx("RightUpLeg"); R_LEG = idx("RightLeg"); R_FOOT = idx("RightFoot"); R_TOE = idx("RightToeBase")
        FINGERS = fingers
    }

    val count get() = joints.size

    fun idx(name: String): Int = byName[name] ?: error("Unknown joint $name")
    fun indexOf(name: String): Int? = byName[name]

    fun children(j: Int): List<Int> = joints.indices.filter { joints[it].parent == j }

    fun shoulder(left: Boolean) = if (left) L_SHOULDER else R_SHOULDER
    fun arm(left: Boolean) = if (left) L_ARM else R_ARM
    fun foreArm(left: Boolean) = if (left) L_FOREARM else R_FOREARM
    fun hand(left: Boolean) = if (left) L_HAND else R_HAND
    fun upLeg(left: Boolean) = if (left) L_UPLEG else R_UPLEG
    fun leg(left: Boolean) = if (left) L_LEG else R_LEG
    fun foot(left: Boolean) = if (left) L_FOOT else R_FOOT
    fun toe(left: Boolean) = if (left) L_TOE else R_TOE

    /** Mirror joint (Left <-> Right), or itself for centre joints. */
    fun mirror(j: Int): Int {
        val n = joints[j].name
        return when {
            n.startsWith("Left") -> idx("Right" + n.removePrefix("Left"))
            n.startsWith("Right") -> idx("Left" + n.removePrefix("Right"))
            else -> j
        }
    }
}
