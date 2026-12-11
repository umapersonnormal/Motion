#!/usr/bin/env python3
"""
Desktop mirror of the app's vision stage (VideoDecoder -> PoseDetection -> HandTracking).

Runs the same MediaPipe .task models used in the APK on a video file and writes a KTCAP capture
file (identical binary format to the app). Used to build real-data test fixtures for the JVM test
suite and to debug captures on a workstation.

Usage:
  python extract_capture.py VIDEO OUT.ktcap --models DIR [--fps 30] [--start S] [--end S]
         [--pose full|lite|heavy] [--no-hands] [--max-side 960]
"""
import argparse
import math
import struct
import sys

import cv2
import mediapipe as mp
import numpy as np
from mediapipe.tasks.python import BaseOptions
from mediapipe.tasks.python import vision

LEFT, RIGHT = True, False


def hand_roi(pose_lm, left, w, h, min_vis=0.2):
    """Same formula as com.kinetrace.core.capture.HandRoi.fromPose."""
    wrist, elbow, index, pinky = (15, 13, 19, 17) if left else (16, 14, 20, 18)
    if pose_lm[wrist].visibility < min_vis:
        return None
    px = lambda i: pose_lm[i].x * w
    py = lambda i: pose_lm[i].y * h
    wx, wy = px(wrist), py(wrist)
    kx, ky = (px(index) + px(pinky)) / 2, (py(index) + py(pinky)) / 2
    knuckle = math.hypot(kx - wx, ky - wy)
    forearm = math.hypot(px(elbow) - wx, py(elbow) - wy)
    shoulders = math.hypot(px(11) - px(12), py(11) - py(12))
    size = max(max(3.2 * knuckle, 0.9 * forearm), max(0.7 * shoulders, 32.0))
    cx, cy = wx + (kx - wx) * 1.1, wy + (ky - wy) * 1.1
    return cx, cy, size, wx, wy


def crop(img, cx, cy, size, out=256):
    x0, y0 = cx - size / 2, cy - size / 2
    s = out / size
    m = np.array([[s, 0, -x0 * s], [0, s, -y0 * s]], dtype=np.float32)
    return cv2.warpAffine(img, m, (out, out), flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("video"); ap.add_argument("out")
    ap.add_argument("--models", required=True)
    ap.add_argument("--fps", type=float, default=30.0)
    ap.add_argument("--start", type=float, default=0.0)
    ap.add_argument("--end", type=float, default=1e9)
    ap.add_argument("--pose", default="full")
    ap.add_argument("--no-hands", action="store_true")
    ap.add_argument("--max-side", type=int, default=960)
    a = ap.parse_args()

    cap = cv2.VideoCapture(a.video)
    src_fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
    fps = min(a.fps, src_fps)
    W0, H0 = int(cap.get(3)), int(cap.get(4))
    scale = min(1.0, a.max_side / max(W0, H0))
    W, H = int(round(W0 * scale)), int(round(H0 * scale))

    pose = vision.PoseLandmarker.create_from_options(vision.PoseLandmarkerOptions(
        base_options=BaseOptions(model_asset_path=f"{a.models}/pose_landmarker_{a.pose}.task"),
        running_mode=vision.RunningMode.VIDEO, num_poses=1,
        min_pose_detection_confidence=0.5, min_pose_presence_confidence=0.5, min_tracking_confidence=0.5))
    hands = None
    if not a.no_hands:
        hands = vision.HandLandmarker.create_from_options(vision.HandLandmarkerOptions(
            base_options=BaseOptions(model_asset_path=f"{a.models}/hand_landmarker.task"),
            running_mode=vision.RunningMode.IMAGE, num_hands=2,
            min_hand_detection_confidence=0.4, min_hand_presence_confidence=0.4))

    out = open(a.out, "wb")
    out.write(b"KTCAP"); out.write(struct.pack(">i", 1))
    out.write(struct.pack(">iidd", W, H, src_fps, fps))
    for s in (f"pose_landmarker_{a.pose}", "hand_landmarker" if hands else "none", a.video.split("/")[-1]):
        b = s.encode("utf-8"); out.write(struct.pack(">H", len(b))); out.write(b)

    next_t = a.start
    idx = 0; written = 0; with_pose = 0; with_hands = 0
    while True:
        ok, frame = cap.read()
        if not ok:
            break
        t = idx / src_fps
        idx += 1
        if t < a.start - 1e-6:
            continue
        if t > a.end:
            break
        if t + 0.5 / src_fps < next_t:
            continue
        next_t += 1.0 / fps
        if scale != 1.0:
            frame = cv2.resize(frame, (W, H), interpolation=cv2.INTER_AREA)
        rgb = cv2.cvtColor(frame, cv2.COLOR_BGR2RGB)
        ts_ms = int(round(t * 1000))
        res = pose.detect_for_video(mp.Image(image_format=mp.ImageFormat.SRGB, data=rgb), ts_ms)
        flags = 0
        payload = b""
        hand_payload = {LEFT: None, RIGHT: None}
        if res.pose_landmarks:
            flags |= 1; with_pose += 1
            lm = res.pose_landmarks[0]; wl = res.pose_world_landmarks[0]
            payload += struct.pack(">165f", *[v for p in lm for v in (p.x, p.y, p.z, p.visibility, p.presence)])
            payload += struct.pack(">99f", *[v for p in wl for v in (p.x, p.y, p.z)])
            if hands:
                for side in (LEFT, RIGHT):
                    roi = hand_roi(lm, side, W, H)
                    if roi is None:
                        continue
                    cx, cy, size, wx, wy = roi
                    c = crop(rgb, cx, cy, size)
                    hr = hands.detect(mp.Image(image_format=mp.ImageFormat.SRGB, data=np.ascontiguousarray(c)))
                    best = None; bestd = 1e9
                    x0, y0 = cx - size / 2, cy - size / 2
                    for k, hl in enumerate(hr.hand_landmarks):
                        fx, fy = x0 + hl[0].x * size, y0 + hl[0].y * size
                        d = math.hypot(fx - wx, fy - wy)
                        if d < bestd:
                            bestd, best = d, k
                    if best is None or bestd > 0.35 * size:
                        continue
                    hl = hr.hand_landmarks[best]; hw = hr.hand_world_landmarks[best]
                    score = hr.handedness[best][0].score
                    img = [v for p in hl for v in ((x0 + p.x * size) / W, (y0 + p.y * size) / H, p.z)]
                    hand_payload[side] = struct.pack(">f", score) + struct.pack(">63f", *img) + \
                        struct.pack(">63f", *[v for p in hw for v in (p.x, p.y, p.z)])
        if hand_payload[LEFT] is not None: flags |= 2
        if hand_payload[RIGHT] is not None: flags |= 4
        out.write(struct.pack(">qB", int(round(t * 1e6)), flags))
        out.write(payload)
        for side in (LEFT, RIGHT):
            if hand_payload[side] is not None:
                out.write(hand_payload[side]); with_hands += 1
        written += 1
    out.close()
    print(f"frames={written} pose={with_pose} hands={with_hands} size={W}x{H} fps={fps:.2f}", file=sys.stderr)


if __name__ == "__main__":
    main()
