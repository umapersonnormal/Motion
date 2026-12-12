"""Oracle: MMD Tools camera under a camera VMD; prints eye, forward, up (MMD coords) and fov per frame."""
import sys, json, bpy, math
from mathutils import Vector
pkg, motion, out = sys.argv[1], sys.argv[2], sys.argv[3]
frames = [int(f) for f in sys.argv[4].split(",")]
bpy.ops.wm.read_factory_settings(use_empty=True)
sys.path.insert(0, pkg)
import mmd_tools
mmd_tools.register()
bpy.ops.object.camera_add()
cam = bpy.context.active_object
assert bpy.ops.mmd_tools.convert_to_mmd_camera(scale=1.0) == {'FINISHED'}
root = cam.parent
for o in bpy.context.scene.objects: o.select_set(False)
cam.select_set(True); bpy.context.view_layer.objects.active = cam
assert bpy.ops.mmd_tools.import_vmd(filepath=motion, scale=1.0) == {'FINISHED'}
def mmd(v): return [v.x, v.z, v.y]
root = cam.parent
res = {}
for f in frames:
    bpy.context.scene.frame_set(f)
    m = cam.matrix_world
    eye = m.translation
    fwd = (m.to_3x3() @ Vector((0, 0, -1))).normalized()
    up = (m.to_3x3() @ Vector((0, 1, 0))).normalized()
    res[str(f)] = dict(eye=mmd(eye), fwd=mmd(fwd), up=mmd(up), target=mmd(root.matrix_world.translation),
                       angle=math.degrees(root.mmd_camera.angle), dist=cam.location.y, rot=list(root.rotation_euler))
json.dump(res, open(out, "w"))
print("ok", len(res))
