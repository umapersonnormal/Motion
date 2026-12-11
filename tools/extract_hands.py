#!/usr/bin/env python3
"""Runs the hand landmarker on still images and writes one text line per detected hand:
name score <63 world floats> (metres, MediaPipe axes). Used for finger-reconstruction tests."""
import sys
import mediapipe as mp
from mediapipe.tasks.python import BaseOptions, vision

models, out = sys.argv[1], sys.argv[2]
det = vision.HandLandmarker.create_from_options(vision.HandLandmarkerOptions(
    base_options=BaseOptions(model_asset_path=f"{models}/hand_landmarker.task"), num_hands=1))
with open(out, "w") as f:
    for path in sys.argv[3:]:
        r = det.detect(mp.Image.create_from_file(path))
        name = path.split("/")[-1].rsplit(".", 1)[0]
        if not r.hand_world_landmarks:
            print("no hand in", path, file=sys.stderr); continue
        w = r.hand_world_landmarks[0]
        f.write(name + " " + r.handedness[0][0].category_name + " " + f"{r.handedness[0][0].score:.4f} " +
                " ".join(f"{v:.6f}" for p in w for v in (p.x, p.y, p.z)) + "\n")
