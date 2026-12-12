#!/bin/sh
# Checks exported files with Assimp (the import library used by many 3D apps, incl. mobile ones).
# Usage: tools/validation/validate_assimp.sh core/build/export-samples/*.{fbx,glb,bvh}   (needs `assimp` CLI)
fail=0
for f in "$@"; do
  out=$(assimp info "$f" 2>&1)
  anim=$(echo "$out" | sed -n 's/^Animations: *//p'); ch=$(echo "$out" | sed -n 's/^Animation Channels: *//p')
  meshes=$(echo "$out" | sed -n 's/^Meshes: *//p'); bones=$(echo "$out" | sed -n 's/^Bones: *//p')
  echo "$f: animations=$anim channels=$ch meshes=$meshes bones=$bones"
  [ "${anim:-0}" -ge 1 ] && [ "${ch:-0}" -ge 52 ] || { echo "  FAIL: animation missing"; fail=1; }
done
exit $fail
