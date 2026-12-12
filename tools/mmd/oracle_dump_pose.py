"""Oracle: Blender + MMD Tools pose of a model under a VMD; prints bone head positions (MMD coords) as JSON."""
import sys, json, bpy
pkg, model, motion, out = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
frames = [int(f) for f in sys.argv[5].split(",")]
bpy.ops.wm.read_factory_settings(use_empty=True)
sys.path.insert(0, pkg)
import mmd_tools
mmd_tools.register()
assert bpy.ops.mmd_tools.import_model(filepath=model, types={'MESH', 'ARMATURE', 'MORPHS'}, scale=1.0) == {'FINISHED'}
arm = [o for o in bpy.context.scene.objects if o.type == 'ARMATURE'][0]
root = arm.parent
bpy.context.view_layer.objects.active = root if root else arm
for o in bpy.context.scene.objects: o.select_set(False)
(root or arm).select_set(True)
if motion != "-":
    assert bpy.ops.mmd_tools.import_vmd(filepath=motion, scale=1.0) == {'FINISHED'}
res = {"rest": {}, "frames": {}}
for pb in arm.pose.bones:
    n = pb.mmd_bone.name_j or pb.name
    if pb.is_mmd_shadow_bone if hasattr(pb, "is_mmd_shadow_bone") else False: continue
    h = arm.matrix_world @ pb.bone.head_local
    res["rest"][n] = [h.x, h.z, h.y]
for f in frames:
    bpy.context.scene.frame_set(f)
    d = {}
    for pb in arm.pose.bones:
        n = pb.mmd_bone.name_j or pb.name
        if n in d: continue
        h = arm.matrix_world @ pb.head
        d[n] = [h.x, h.z, h.y]
    res["frames"][str(f)] = d
json.dump(res, open(out, "w"), ensure_ascii=False)
print("ok", len(res["rest"]))
