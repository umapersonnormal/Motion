// Validates GLB files with the official Khronos glTF-Validator.
// Usage: node validate_gltf.mjs file1.glb [file2.glb ...]   (needs `npm install gltf-validator`)
import fs from 'fs';
import validator from 'gltf-validator';

let failed = false;
for (const path of process.argv.slice(2)) {
  const data = new Uint8Array(fs.readFileSync(path));
  const report = await validator.validateBytes(data, { maxIssues: 50 });
  const i = report.issues;
  console.log(`${path}: errors=${i.numErrors} warnings=${i.numWarnings} infos=${i.numInfos} hints=${i.numHints}` +
    ` | animations=${report.info.animationCount} skins=${report.info.hasSkins} nodes=${report.info.nodeCount ?? '?'} ` +
    `vertices=${report.info.totalVertexCount} triangles=${report.info.totalTriangleCount}`);
  for (const m of i.messages) if (m.severity <= 1) console.log(`   [${m.severity === 0 ? 'ERROR' : 'WARN'}] ${m.code}: ${m.message} @ ${m.pointer}`);
  if (i.numErrors > 0) failed = true;
}
process.exit(failed ? 1 : 0);
