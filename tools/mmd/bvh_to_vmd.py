"""Retarget a KineTrace BVH onto an MMD (PMX) character with MMD Tools and export a VMD motion.

Bone names in the VMD are the model's own Japanese MMD names (センター, 上半身, 左腕 ...). Leg IK bones
(足ＩＫ, つま先ＩＫ) are keyed at the captured ankle / toe positions so the motion plays as captured with
MMD's leg IK switched on, as MMD does by default.

World-space retargeting: every mapped target bone receives the source bone's world rotation relative to
its rest pose, after an alignment rotation that maps the target's rest direction onto the source's rest
direction (handles A-pose vs T-pose). Hip translation is scaled by leg height. MMD leg IK is muted.
"""
import sys, os, math, bpy
from mathutils import Matrix, Quaternion, Vector

pkg, pmx, bvh, out = sys.argv[1:5]
bpy.ops.wm.read_factory_settings(use_empty=True)
sys.path.insert(0, pkg)
import mmd_tools
mmd_tools.register()
sc = bpy.context.scene

# ---- target: MMD model ------------------------------------------------------------------------
SCALE = 0.08
bpy.ops.mmd_tools.import_model(filepath=pmx, types={'MESH', 'ARMATURE'}, scale=SCALE)
T = [o for o in sc.objects if o.type == 'ARMATURE'][0]
meshes = [o for o in sc.objects if o.type == 'MESH']
# relink textures (PMX paths are case-insensitive on Windows)
def resolve(path):
    if os.path.exists(path): return path
    cur = os.sep
    for p in os.path.normpath(path).split(os.sep)[1:]:
        try: m = next((e for e in os.listdir(cur) if e.lower() == p.lower()), None)
        except OSError: return None
        if m is None: return None
        cur = os.path.join(cur, m)
    return cur
for img in bpy.data.images:
    fp = bpy.path.abspath(img.filepath); r = resolve(fp) if fp else None
    if r and r != fp: img.filepath = r; img.reload()

# leg IK and its helpers would override the captured leg rotations
for pb in T.pose.bones:
    for c in pb.constraints:
        if c.type in ('IK', 'DAMPED_TRACK', 'LIMIT_ROTATION') and pb.name.split('.')[0] in ('ひざ', '足首', 'つま先'):
            c.mute = True

# ---- source: BVH ------------------------------------------------------------------------------
bpy.ops.import_anim.bvh(filepath=bvh, global_scale=0.01, frame_start=1, use_fps_scale=False,
                        update_scene_fps=True, update_scene_duration=True, rotate_mode='NATIVE', axis_forward='-Z', axis_up='Y')
S = [o for o in sc.objects if o.type == 'ARMATURE' and o != T][0]
f0, f1 = (int(x) for x in S.animation_data.action.frame_range)
# VMD runs at 30 frames per second: sample the source at t = n / 30 s whatever its own frame rate
src_fps = sc.render.fps / sc.render.fps_base
step = src_fps / 30.0
N = int((f1 - f0) / step + 1e-6)          # last VMD frame
print("source %.3f fps, %d frames -> VMD 30 fps, frames 0-%d (step %.3f)" % (src_fps, f1 - f0 + 1, N, step))

# ---- mapping (source -> target, target "child" used for rest direction, align?) -------------------
M = {}  # target -> (source, source_child_head_or_None(tail), target_child_head_or_None(tail), align)
def add(t, s, s_child, t_child, align=True): M[t] = (s, s_child, t_child, align)
add('下半身', 'Hips', None, None, False)
add('上半身', 'Spine1', None, None, False)
add('上半身2', 'Spine2', None, None, False)
add('首', 'Neck', None, None, False)
add('頭', 'Head', None, None, False)
for side, sl in (('L', 'Left'), ('R', 'Right')):
    add(f'肩.{side}', f'{sl}Shoulder', f'{sl}Arm', f'腕.{side}')
    add(f'腕.{side}', f'{sl}Arm', f'{sl}ForeArm', f'ひじ.{side}')
    add(f'ひじ.{side}', f'{sl}ForeArm', f'{sl}Hand', f'手首.{side}')
    add(f'手首.{side}', f'{sl}Hand', f'{sl}HandMiddle1', f'中指１.{side}')
    fingers = [('Thumb', ['親指０', '親指１', '親指２', '親指先']), ('Index', ['人指１', '人指２', '人指３', '人差指先']),
               ('Middle', ['中指１', '中指２', '中指３', '中指先']), ('Ring', ['薬指１', '薬指２', '薬指３', '薬指先']),
               ('Pinky', ['小指１', '小指２', '小指３', '小指先'])]
    for fs, tn in fingers:
        for k in range(3):
            add(f'{tn[k]}.{side}', f'{sl}Hand{fs}{k + 1}', f'{sl}Hand{fs}{k + 2}' if k < 2 else None, f'{tn[k + 1]}.{side}')
    add(f'足.{side}', f'{sl}UpLeg', f'{sl}Leg', f'ひざ.{side}')
    add(f'ひざ.{side}', f'{sl}Leg', f'{sl}Foot', f'足首.{side}')
    add(f'足首.{side}', f'{sl}Foot', f'{sl}ToeBase', f'つま先.{side}')
M = {t: v for t, v in M.items() if t in T.data.bones and v[0] in S.data.bones}
print("mapped bones:", len(M))

RS = S.matrix_world.to_3x3().normalized()
RT = T.matrix_world.to_3x3().normalized()
def s_rest_head(n): return S.matrix_world @ S.data.bones[n].head_local
def s_rest_dir(n, child):
    b = S.data.bones[n]
    end = S.matrix_world @ (S.data.bones[child].head_local if child else b.tail_local)
    return (end - s_rest_head(n)).normalized()
def t_rest_dir(n, child):
    b = T.data.bones[n]
    end = T.data.bones[child].head_local if child in T.data.bones else b.tail_local
    return (RT @ (end - b.head_local)).normalized()

align = {}
for t, (s, sc_, tc, al) in M.items():
    align[t] = t_rest_dir(t, tc).rotation_difference(s_rest_dir(s, sc_)).to_matrix() if al else Matrix.Identity(3)

# scale: hip-joint height above the toes, source rest vs target rest
s_hip = (s_rest_head('LeftUpLeg') + s_rest_head('RightUpLeg')) / 2
s_toe = (s_rest_head('LeftToeBase') + s_rest_head('RightToeBase')) / 2
t_hip_rest = (T.data.bones['足.L'].head_local + T.data.bones['足.R'].head_local) / 2
t_toe = (T.data.bones['つま先.L'].head_local + T.data.bones['つま先.R'].head_local) / 2
k = (t_hip_rest.z - t_toe.z) / (s_hip.z - s_toe.z)
print("scale k=%.4f (target hip %.3f m / source %.3f m)" % (k, t_hip_rest.z - t_toe.z, s_hip.z - s_toe.z))

# ---- per-frame solve ---------------------------------------------------------------------------
order = []
def visit(b):
    order.append(b); [visit(c) for c in b.children]
for b in T.data.bones:
    if b.parent is None: visit(b)
rest = {b.name: b.matrix_local.copy() for b in T.data.bones}
s_rest_rot = {s: (RS @ S.data.bones[s].matrix_local.to_3x3()) for (s, *_ ) in M.values()}
for pb in T.pose.bones: pb.rotation_mode = 'QUATERNION'
center = T.pose.bones['センター']
keyed = list(M.keys())

for n in range(0, N + 1):
    sf = f0 + n * step
    sc.frame_set(int(sf), subframe=sf - int(sf))
    f = f0 + n  # (only used for "first frame" tests below)
    target_rot = {}
    for t, (s, *_r) in M.items():
        Rw = RS @ S.pose.bones[s].matrix.to_3x3()
        D = Rw @ s_rest_rot[s].inverted()                    # world rotation of the source bone since rest
        Dt = RT.inverted() @ D @ RT                            # in target armature space
        target_rot[t] = Dt @ align[t] @ rest[t].to_3x3()      # target pose rotation (armature space)
    # FK over the whole hierarchy, unmapped bones keep their rest offset relative to the parent
    pose = {}; basis = {}
    for b in order:
        p = b.parent
        rel = rest[b.name] if p is None else rest[p.name].inverted() @ rest[b.name]
        parent_pose = Matrix.Identity(4) if p is None else pose[p.name]
        if b.name in target_rot:
            want = target_rot[b.name].to_4x4()
            nat = parent_pose @ rel
            want.translation = nat.translation
            basis[b.name] = (parent_pose @ rel).inverted() @ want
            pose[b.name] = want
        else:
            pose[b.name] = parent_pose @ rel
    # root translation: put the hip-joint centre where the (scaled) source hips are
    s_hipc = S.matrix_world @ ((S.pose.bones['LeftUpLeg'].head + S.pose.bones['RightUpLeg'].head) / 2)
    want_hip = RT.inverted() @ (s_hipc * k)
    # start on the centre of the stage: remove the first frame's horizontal offset (height is kept)
    if f == f0: origin = Vector((want_hip.x, want_hip.y, 0.0))
    want_hip = want_hip - origin
    have_hip = (pose['足.L'].translation + pose['足.R'].translation) / 2
    delta = want_hip - have_hip
    center.location = rest['センター'].to_3x3().inverted() @ delta
    center.keyframe_insert('location', frame=n, group='センター')
    for t in keyed:
        q = basis[t].to_quaternion()
        pb = T.pose.bones[t]
        if (pb.rotation_quaternion.dot(q) if f > f0 else 1) < 0: q.negate()
        pb.rotation_quaternion = q
        pb.keyframe_insert('rotation_quaternion', frame=n, group=t)  # animation starts at time 0
S.animation_data_clear()  # the source is no longer needed; avoid it shifting the scene range
sc.render.fps, sc.render.fps_base = 30, 1.0
sc.frame_start, sc.frame_end = 0, N
print("keyed frames 0-%d" % N)

# ---- leg IK bones follow the captured feet ----------------------------------------------------
ik_pairs = [(n, t) for n, t in (('足ＩＫ.L', '足首.L'), ('足ＩＫ.R', '足首.R'), ('つま先ＩＫ.L', 'つま先.L'), ('つま先ＩＫ.R', 'つま先.R'))
            if n in T.pose.bones and t in T.pose.bones]
print("ik bones:", [n for n, _ in ik_pairs])
for n, _ in ik_pairs: T.pose.bones[n].rotation_mode = 'QUATERNION'
vl = bpy.context.view_layer
for fr in range(0, N + 1):
    sc.frame_set(fr)
    for n, t in ik_pairs:                         # 足ＩＫ before つま先ＩＫ (its child)
        vl.update()
        pb = T.pose.bones[n]
        want = pb.matrix.copy()
        want.translation = T.pose.bones[t].head   # armature space
        pb.matrix = want
        vl.update()
        pb.keyframe_insert('location', frame=fr, group=n)
        pb.keyframe_insert('rotation_quaternion', frame=fr, group=n)

# leg IK OFF from frame 0 (VMD "表示・IK" key): MMD then plays the captured leg rotations exactly; the IK bones
# above still sit on the feet, so switching IK back on in MMD keeps the legs close to the capture
for n, _ in ik_pairs:
    pb = T.pose.bones[n]
    if n.startswith('足ＩＫ') or n.startswith('つま先ＩＫ'):
        pb.mmd_ik_toggle = False
        pb.keyframe_insert('mmd_ik_toggle', frame=0)

# ---- export VMD (root selected: armature animation; names = mmd_bone.name_j) -------------------
root = T.parent
bpy.ops.object.select_all(action='DESELECT')
root.select_set(True); bpy.context.view_layer.objects.active = root
r = bpy.ops.mmd_tools.export_vmd(filepath=out, scale=1.0 / SCALE,  # exporter multiplies: undo the import scale
                                   use_pose_mode=False, use_frame_range=False)
print("EXPORT", r, out, os.path.getsize(out), "frames 0-%d" % N)

# ---- reference pose for validation: FK bone heads (MMD units, MMD axes) for every frame ----------
ref = out + ".ref.tsv"
with open(ref, "w") as fh:
    for fr in range(0, N + 1):
        sc.frame_set(fr)
        for pb in T.pose.bones:
            nj = pb.mmd_bone.name_j
            if not nj or getattr(pb, "is_mmd_shadow_bone", False): continue
            h = T.matrix_world @ pb.head / SCALE
            fh.write("%d\t%s\t%f\t%f\t%f\n" % (fr, nj, h.x, h.z, h.y))
print("REF", ref)
