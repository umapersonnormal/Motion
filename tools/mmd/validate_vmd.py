import sys, math, bpy
from mathutils import Vector
"""Independent check of the VMD: MMD Tools loads it onto a fresh Teto (honouring its IK keys) and the result is
compared with the source BVH (segment directions, hip path relative to the first frame) and with the
retarget's reference pose (round trip)."""
pkg, pmx, vmdf, bvh, k, ref = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4], float(sys.argv[5]), sys.argv[6]
bpy.ops.wm.read_factory_settings(use_empty=True)
sys.path.insert(0, pkg)
import mmd_tools
mmd_tools.register()
sc = bpy.context.scene
bpy.ops.mmd_tools.import_model(filepath=pmx, types={'MESH', 'ARMATURE'}, scale=0.08)
T = [o for o in sc.objects if o.type == 'ARMATURE'][0]
root = T.parent
bpy.ops.object.select_all(action='DESELECT'); root.select_set(True); bpy.context.view_layer.objects.active = root
assert bpy.ops.mmd_tools.import_vmd(filepath=vmdf, scale=0.08) == {'FINISHED'}
act = T.animation_data.action
ik_off = [pb.name for pb in T.pose.bones if hasattr(pb, 'mmd_ik_toggle') and not pb.mmd_ik_toggle]
print("VMD carregado pelo MMD Tools | IK desligado em:", ik_off)
# MMD Tools names pose bones like 腕.L; map them by their Japanese MMD name for the round trip
byj = {pb.mmd_bone.name_j: pb.name for pb in T.pose.bones if pb.mmd_bone.name_j}
bpy.ops.import_anim.bvh(filepath=bvh, global_scale=0.01, frame_start=1, use_fps_scale=False, update_scene_fps=True,
                        update_scene_duration=False, rotate_mode='NATIVE', axis_forward='-Z', axis_up='Y')
S = [o for o in sc.objects if o.type == 'ARMATURE' and o != T][0]
segs = {}
for side, sl in (('L', 'Left'), ('R', 'Right')):
    segs[f'braço {side}'] = ((f'腕.{side}', f'ひじ.{side}'), (f'{sl}Arm', f'{sl}ForeArm'))
    segs[f'antebraço {side}'] = ((f'ひじ.{side}', f'手首.{side}'), (f'{sl}ForeArm', f'{sl}Hand'))
    segs[f'mão {side}'] = ((f'手首.{side}', f'中指１.{side}'), (f'{sl}Hand', f'{sl}HandMiddle1'))
    segs[f'indicador {side}'] = ((f'人指１.{side}', f'人指２.{side}'), (f'{sl}HandIndex1', f'{sl}HandIndex2'))
    segs[f'coxa {side}'] = ((f'足.{side}', f'ひざ.{side}'), (f'{sl}UpLeg', f'{sl}Leg'))
    segs[f'canela {side}'] = ((f'ひざ.{side}', f'足首.{side}'), (f'{sl}Leg', f'{sl}Foot'))
    segs[f'pé {side}'] = ((f'足首.{side}', f'つま先.{side}'), (f'{sl}Foot', f'{sl}ToeBase'))
segs['pescoço'] = (('首', '頭'), ('Neck', 'Head'))
def head(o, n): return o.matrix_world @ o.pose.bones[n].head
def tdir(a, b): return (head(T, b) - head(T, a)).normalized()
def sdir(a, b): return (head(S, b) - head(S, a)).normalized()
def torso_t(): return (head(T, '首') - (head(T, '足.L') + head(T, '足.R')) / 2).normalized()
def torso_s(): return (head(S, 'Neck') - (head(S, 'LeftUpLeg') + head(S, 'RightUpLeg')) / 2).normalized()
def ang(a, b): return math.degrees(a.angle(b))
f0, f1 = (int(x) for x in S.animation_data.action.frame_range)
# FBX import can start the action at frame 0 or 1: pick the offset that matches
best = None
for off in (0, 1, -1):
    e = []
    for f in range(f0 + 5, f1, 40):
        sc.frame_set(f); s = sdir(f'LeftArm', f'LeftForeArm')
        sc.frame_set(f + off); e.append(ang(tdir('腕.L', 'ひじ.L'), s))
    m = sum(e) / len(e)
    if best is None or m < best[1]: best = (off, m)
off = best[0]
sc.frame_set(f0); s_hip0 = (head(S, 'LeftUpLeg') + head(S, 'RightUpLeg')) / 2 * k; s_hip0.z = 0
sc.frame_set(f0 + off); t_hip0 = (head(T, '足.L') + head(T, '足.R')) / 2; t_hip0.z = 0
errs = {n: [] for n in segs}; errs['tronco'] = []
hip_err = []; frames = list(range(f0, f1 + 1))
for f in frames:
    sc.frame_set(f)
    sd = {n: sdir(*sp) for n, (tp, sp) in segs.items()}; st = torso_s()
    shc = (head(S, 'LeftUpLeg') + head(S, 'RightUpLeg')) / 2 * k - s_hip0
    sc.frame_set(f + off)
    for n, (tp, sp) in segs.items(): errs[n].append(ang(tdir(*tp), sd[n]))
    errs['tronco'].append(ang(torso_t(), st))
    thc = (head(T, '足.L') + head(T, '足.R')) / 2 - t_hip0
    hip_err.append((thc - shc).length)
print("frame offset", off, "| frames compared", len(frames))
print("%-14s %8s %8s %8s" % ("segmento", "média°", "p95°", "máx°"))
for n, e in errs.items():
    e2 = sorted(e)
    print("%-14s %8.2f %8.2f %8.2f" % (n, sum(e) / len(e), e2[int(0.95 * (len(e2) - 1))], e2[-1]))
print("trajeto do quadril (escalado, relativo ao 1º quadro): média %.1f mm, máx %.1f mm" % (1000 * sum(hip_err) / len(hip_err), 1000 * max(hip_err)))
# motion range sanity: the character really moves
sc.frame_set(f0 + off); a = (head(T, '足.L') + head(T, '足.R')) / 2
sc.frame_set(f1 + off); b = (head(T, '足.L') + head(T, '足.R')) / 2
print("deslocamento do quadril do 1º ao último quadro: %.2f m" % (b - a).length)

# round trip against the retarget's own pose (MMD units, MMD axes; Blender frame = VMD frame + 1 here)
refp = {}
for l in open(ref, encoding="utf-8"):
    fr, n, x, y, z = l.rstrip("\n").split("\t")
    if int(fr) % 25 == 0: refp.setdefault(int(fr), {})[n] = Vector((float(x), float(y), float(z)))
worst = 0.0; wn = ""
for fr, bones in refp.items():
    sc.frame_set(fr + 1)  # MMD Tools: VMD frame 0 -> Blender frame 1
    for n, p in bones.items():
        if n not in byj: continue
        h = T.matrix_world @ T.pose.bones[byj[n]].head / 0.08
        e = (Vector((h.x, h.z, h.y)) - p).length
        if e > worst: worst, wn = e, "%s@%d" % (n, fr)
print("ida e volta (MMD Tools x pose de referência, %d quadros, todos os ossos): erro máx %.4f unidades MMD (%s)" % (len(refp), worst, wn))
