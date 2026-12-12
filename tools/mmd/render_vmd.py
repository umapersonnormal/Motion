import sys, math, bpy
from mathutils import Vector, Matrix
import os
pkg, pmx, vmdf, bvh, k, out, frames = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4], float(sys.argv[5]), sys.argv[6], [int(x) for x in sys.argv[7].split(",")]
bpy.ops.wm.read_factory_settings(use_empty=True)
sys.path.insert(0, pkg)
import mmd_tools
mmd_tools.register()
sc = bpy.context.scene
bpy.ops.mmd_tools.import_model(filepath=pmx, types={'MESH', 'ARMATURE'}, scale=0.08)
T = [o for o in sc.objects if o.type == 'ARMATURE'][0]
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
root = T.parent
bpy.ops.object.select_all(action='DESELECT'); root.select_set(True); bpy.context.view_layer.objects.active = root
assert bpy.ops.mmd_tools.import_vmd(filepath=vmdf, scale=0.08) == {'FINISHED'}
bpy.ops.import_anim.bvh(filepath=bvh, global_scale=0.01 * k, frame_start=1, use_fps_scale=False, update_scene_fps=True,
                        update_scene_duration=False, rotate_mode='NATIVE', axis_forward='-Z', axis_up='Y')
S = [o for o in sc.objects if o.type == 'ARMATURE' and o != T][0]
# the VMD starts on the stage centre: move the source by its first-frame hip offset, then beside the character
sc.frame_set(int(S.animation_data.action.frame_range[0]))
h0 = S.matrix_world @ ((S.pose.bones['LeftUpLeg'].head + S.pose.bones['RightUpLeg'].head) / 2)
S.location.x += 1.1 - h0.x; S.location.y -= h0.y
mat = bpy.data.materials.new("stick"); mat.use_nodes = True
mat.node_tree.nodes["Principled BSDF"].inputs["Base Color"].default_value = (0.05, 0.75, 0.7, 1)
PAIRS = [("Hips", "Spine"), ("Spine", "Spine1"), ("Spine1", "Spine2"), ("Spine2", "Neck"), ("Neck", "Head")]
for sl in ("Left", "Right"):
    PAIRS += [("Spine2", f"{sl}Shoulder"), (f"{sl}Shoulder", f"{sl}Arm"), (f"{sl}Arm", f"{sl}ForeArm"), (f"{sl}ForeArm", f"{sl}Hand"),
              ("Hips", f"{sl}UpLeg"), (f"{sl}UpLeg", f"{sl}Leg"), (f"{sl}Leg", f"{sl}Foot"), (f"{sl}Foot", f"{sl}ToeBase")]
    for fg in ("Thumb", "Index", "Middle", "Ring", "Pinky"):
        PAIRS += [(f"{sl}Hand", f"{sl}Hand{fg}1"), (f"{sl}Hand{fg}1", f"{sl}Hand{fg}2"), (f"{sl}Hand{fg}2", f"{sl}Hand{fg}3")]
sticks = []
for a, b in PAIRS:
    bpy.ops.mesh.primitive_cylinder_add(vertices=8, radius=0.006 if "Hand" in b and not b.endswith("Hand") else 0.02, depth=1)
    c = bpy.context.object; c.data.materials.append(mat); sticks.append((c, a, b))
bpy.ops.mesh.primitive_uv_sphere_add(radius=0.1); headball = bpy.context.object; headball.data.materials.append(mat)
def place_sticks():
    for c, a, b in sticks:
        pa = S.matrix_world @ S.pose.bones[a].head; pb = S.matrix_world @ S.pose.bones[b].head
        d = pb - pa
        c.location = (pa + pb) / 2; c.scale = (1, 1, max(d.length, 1e-4))
        c.rotation_mode = 'QUATERNION'; c.rotation_quaternion = Vector((0, 0, 1)).rotation_difference(d.normalized())
    headball.location = S.matrix_world @ S.pose.bones["Head"].head + Vector((0, 0, 0.1))
sc.render.engine = 'CYCLES'; sc.cycles.samples = 12; sc.cycles.device = 'CPU'
sc.render.resolution_x, sc.render.resolution_y = 520, 480
w = bpy.data.worlds.new('w'); sc.world = w; w.use_nodes = True
w.node_tree.nodes["Background"].inputs[0].default_value = (0.75, 0.77, 0.8, 1)
sun = bpy.data.objects.new('sun', bpy.data.lights.new('sun', 'SUN')); sc.collection.objects.link(sun); sun.rotation_euler = (0.7, 0.2, 0.3); sun.data.energy = 3
bpy.ops.mesh.primitive_plane_add(size=30); floor = bpy.context.object
cam = bpy.data.objects.new('cam', bpy.data.cameras.new('cam')); sc.collection.objects.link(cam); sc.camera = cam; cam.data.lens = 30
f0s = int(S.animation_data.action.frame_range[0])
step = (sc.render.fps / sc.render.fps_base) / 30.0   # source frames per VMD frame
for f in frames:                                        # f = VMD frame
    sf = f0s + f * step; sc.frame_set(int(sf), subframe=sf - int(sf)); place_sticks()
    sc.frame_set(f + 1)                                 # MMD Tools: VMD frame 0 -> Blender frame 1
    hip = T.matrix_world @ ((T.pose.bones['足.L'].head + T.pose.bones['足.R'].head) / 2)
    tgt = hip + Vector((0.55, 0, 0)); tgt.z = 0.8
    cam.location = tgt + Vector((0, -3.9, 0.35)); cam.rotation_euler = (math.radians(85), 0, 0)
    sc.render.filepath = f"{out}_{f}.png"; bpy.ops.render.render(write_still=True)
