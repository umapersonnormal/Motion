"""
Imports KineTrace exports with Blender's own importers (BVH, glTF/GLB, FBX) and checks that the
animated bone positions Blender computes match the reference joint positions in the JSON export.

Run with the Blender Python module:  python validate_blender.py <export_dir> <basename>
(pip install bpy) — e.g. python validate_blender.py core/build/export-samples people-detection
"""
import json
import math
import sys

import bpy
from mathutils import Vector

export_dir, base = sys.argv[1], sys.argv[2]
ref = json.load(open(f"{export_dir}/{base}.json"))
fps = ref["fps"]
names = [j["name"] for j in ref["skeleton"]["joints"]]
frames = ref["frames"]
n = len(frames)


def to_ours(v):
    # Blender is Z-up; our files are Y-up (+Z forward): (x, y, z)_blender -> (x, z, -y)_ours
    return (v.x, v.z, -v.y)


def reset():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    sc = bpy.context.scene
    sc.render.fps = max(1, int(round(fps)))
    sc.render.fps_base = sc.render.fps / fps


def armature():
    arms = [o for o in bpy.context.scene.objects if o.type == 'ARMATURE']
    assert len(arms) == 1, f"expected one armature, got {len(arms)}"
    return arms[0]


def measure(arm, frame_of):
    sc = bpy.context.scene
    errs = []
    worst = 0.0
    sample = list(range(0, n, max(1, n // 25)))
    for f in sample:
        fr = frame_of(f)
        sc.frame_set(int(math.floor(fr)), subframe=fr - math.floor(fr))
        pos = frames[f]["positions"]
        for j, name in enumerate(names):
            pb = arm.pose.bones.get(name)
            if pb is None:
                continue
            h = arm.matrix_world @ pb.head
            o = to_ours(h)
            e = math.dist(o, pos[j])
            errs.append(e)
            worst = max(worst, e)
    return sum(errs) / len(errs), worst, len(sample)


def skin_check(arm):
    """Deformed mesh must follow the bones: centroid of each limb's vertex group stays near its joint."""
    meshes = [o for o in bpy.context.scene.objects if o.type == 'MESH' and any(m.type == 'ARMATURE' for m in o.modifiers)]
    if not meshes:
        return None
    sc = bpy.context.scene
    worst = 0.0
    for f in list(range(0, n, max(1, n // 10))):
        sc.frame_set(f + 1)
        dg = bpy.context.evaluated_depsgraph_get()
        for ob in meshes:
            ev = ob.evaluated_get(dg)
            me = ev.to_mesh()
            for name in ("LeftHand", "RightHand", "LeftFoot", "RightFoot", "Head", "LeftLeg", "RightForeArm"):
                vg = ob.vertex_groups.get(name)
                if vg is None:
                    continue
                pts = [ev.matrix_world @ me.vertices[v.index].co for v in ob.data.vertices if any(g.group == vg.index and g.weight > 0.5 for g in v.groups)]
                if not pts:
                    continue
                c = sum(pts, Vector()) / len(pts)
                j = names.index(name)
                # centroid of a capsule spanning joint -> child lies within ~0.25 m of the joint
                d = math.dist(to_ours(c), frames[f]["positions"][j])
                worst = max(worst, d)
            ev.to_mesh_clear()
    return worst


results = {}
ok = True

# ---- BVH --------------------------------------------------------------------------------------
reset()
bpy.ops.import_anim.bvh(filepath=f"{export_dir}/{base}.bvh", global_scale=0.01, frame_start=1,
                        use_fps_scale=False, update_scene_fps=False, update_scene_duration=True,
                        rotate_mode='NATIVE', axis_forward='-Z', axis_up='Y')
arm = armature()
act = arm.animation_data.action
results["bvh"] = dict(bones=len(arm.data.bones), frame_range=tuple(act.frame_range), err=measure(arm, lambda f: f + 1))

# ---- GLB --------------------------------------------------------------------------------------
reset()
bpy.ops.import_scene.gltf(filepath=f"{export_dir}/{base}.glb")
arm = armature()
meshes = [o for o in bpy.context.scene.objects if o.type == 'MESH']
best = None
for off in (0.0, 1.0):
    e = measure(arm, lambda f, off=off: f + off)
    if best is None or e[0] < best[0]:
        best = e
act = arm.animation_data.action if arm.animation_data else None
results["glb"] = dict(bones=len(arm.data.bones), meshes=len(meshes), skin_worst_m=round(skin_check(arm) or -1, 3),
                      skinned=bool(meshes and any(m.type == 'ARMATURE' for m in meshes[0].modifiers)),
                      frame_range=tuple(act.frame_range) if act else None, err=best)

# ---- FBX --------------------------------------------------------------------------------------
reset()
bpy.ops.import_scene.fbx(filepath=f"{export_dir}/{base}.fbx", automatic_bone_orientation=False)
arm = armature()
best = None
for off in (0.0, 1.0):
    e = measure(arm, lambda f, off=off: f + off)
    if best is None or e[0] < best[0]:
        best = e
act = arm.animation_data.action if arm.animation_data else None
sw = skin_check(arm)
results["fbx"] = dict(bones=len(arm.data.bones), skinned_mesh=sw is not None, skin_worst_m=round(sw, 3) if sw is not None else None,
                      frame_range=tuple(act.frame_range) if act else None, err=best)
if sw is None or sw > 0.3:
    ok = False

for k, r in results.items():
    mean, worst, samples = r["err"]
    status = "OK" if (r["bones"] == len(names) and mean < 0.01 and worst < 0.03) else "FAIL"
    if status == "FAIL":
        ok = False
    extra = {kk: vv for kk, vv in r.items() if kk not in ("err",)}
    print(f"[{status}] {base}.{k}: {extra} mean joint error={mean*100:.3f} cm worst={worst*100:.3f} cm over {samples} frames")
print(f"reference: {len(names)} joints, {n} frames @ {fps} fps")
sys.exit(0 if ok else 1)
