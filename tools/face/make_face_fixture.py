"""Builds a KineTrace capture (KTCAP v2) with body pose and face blendshapes from a video, using the same
MediaPipe models as the app (pose landmarker; face landmarker on a head crop predicted from the pose).
Used to create test fixtures; run with: python -I make_face_fixture.py video pose.task face.task out.ktcap [step]"""
import sys, struct
import numpy as np, cv2, mediapipe as mp
from mediapipe.tasks import python as mpt
from mediapipe.tasks.python import vision

CHANNELS = ["_neutral", "browDownLeft", "browDownRight", "browInnerUp", "browOuterUpLeft", "browOuterUpRight",
    "cheekPuff", "cheekSquintLeft", "cheekSquintRight", "eyeBlinkLeft", "eyeBlinkRight",
    "eyeLookDownLeft", "eyeLookDownRight", "eyeLookInLeft", "eyeLookInRight", "eyeLookOutLeft", "eyeLookOutRight",
    "eyeLookUpLeft", "eyeLookUpRight", "eyeSquintLeft", "eyeSquintRight", "eyeWideLeft", "eyeWideRight",
    "jawForward", "jawLeft", "jawOpen", "jawRight", "mouthClose", "mouthDimpleLeft", "mouthDimpleRight",
    "mouthFrownLeft", "mouthFrownRight", "mouthFunnel", "mouthLeft", "mouthLowerDownLeft", "mouthLowerDownRight",
    "mouthPressLeft", "mouthPressRight", "mouthPucker", "mouthRight", "mouthRollLower", "mouthRollUpper",
    "mouthShrugLower", "mouthShrugUpper", "mouthSmileLeft", "mouthSmileRight", "mouthStretchLeft", "mouthStretchRight",
    "mouthUpperUpLeft", "mouthUpperUpRight", "noseSneerLeft", "noseSneerRight"]

def utf(s):
    b = s.encode("utf-8"); return struct.pack(">H", len(b)) + b

def main(video, pose_model, face_model, out, step=1):
    pose = vision.PoseLandmarker.create_from_options(vision.PoseLandmarkerOptions(
        base_options=mpt.BaseOptions(model_asset_path=pose_model), running_mode=vision.RunningMode.VIDEO))
    face = vision.FaceLandmarker.create_from_options(vision.FaceLandmarkerOptions(
        base_options=mpt.BaseOptions(model_asset_path=face_model), running_mode=vision.RunningMode.IMAGE,
        output_face_blendshapes=True, output_facial_transformation_matrixes=True, num_faces=1,
        min_face_detection_confidence=0.4, min_face_presence_confidence=0.5))
    cap = cv2.VideoCapture(video); fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
    w = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH)); h = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
    o = open(out, "wb")
    o.write(b"KTCAP" + struct.pack(">iiidd", 2, w, h, fps, fps / step) + utf("pose_landmarker_full.task") + utf("") + utf(video.split("/")[-1]))
    i = -1; nf = nfaces = 0
    while True:
        ok, frame = cap.read()
        if not ok: break
        i += 1
        if i % step: continue
        ts = int(i * 1_000_000 / fps)
        rgb = cv2.cvtColor(frame, cv2.COLOR_BGR2RGB)
        pr = pose.detect_for_video(mp.Image(image_format=mp.ImageFormat.SRGB, data=rgb), ts // 1000)
        flags = 0; payload = b""
        if pr.pose_landmarks:
            flags |= 1
            lm = pr.pose_landmarks[0]; wl = pr.pose_world_landmarks[0]
            payload += b"".join(struct.pack(">5f", p.x, p.y, p.z, p.visibility or 0.0, p.presence or 0.0) for p in lm)
            payload += b"".join(struct.pack(">3f", p.x, p.y, p.z) for p in wl)
            # head crop from the pose face points (same rule as FaceRoi in the app)
            pts = [(lm[k].x * w, lm[k].y * h) for k in range(11) if (lm[k].visibility or 0) >= 0.3]
            if len(pts) >= 3:
                cx = sum(p[0] for p in pts) / len(pts); cy = sum(p[1] for p in pts) / len(pts)
                ears = np.hypot((lm[7].x - lm[8].x) * w, (lm[7].y - lm[8].y) * h)
                eyem = np.hypot((lm[2].x - lm[9].x) * w, (lm[2].y - lm[9].y) * h)
                size = max(ears * 2.8, eyem * 5.0, 32.0); s = int(size)
                x0, y0 = int(cx - size / 2), int(cy - size / 2)
                crop = np.zeros((s, s, 3), np.uint8)
                xa, ya, xb, yb = max(0, x0), max(0, y0), min(w, x0 + s), min(h, y0 + s)
                if xb > xa and yb > ya:
                    crop[ya - y0:yb - y0, xa - x0:xb - x0] = rgb[ya:yb, xa:xb]
                    fr = face.detect(mp.Image(image_format=mp.ImageFormat.SRGB, data=cv2.resize(crop, (256, 256))))
                    if fr.face_landmarks and fr.face_blendshapes:
                        bs = {c.category_name: c.score for c in fr.face_blendshapes[0]}
                        flags |= 8
                        payload += struct.pack(">f", 1.0) + b"".join(struct.pack(">f", bs.get(c, 0.0)) for c in CHANNELS)
                        if fr.facial_transformation_matrixes:
                            flags |= 16
                            payload += b"".join(struct.pack(">f", float(v)) for v in np.asarray(fr.facial_transformation_matrixes[0]).flatten())
                        nfaces += 1
        o.write(struct.pack(">qB", ts, flags) + payload); nf += 1
    o.close()
    print("frames", nf, "faces", nfaces)

if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4], int(sys.argv[5]) if len(sys.argv) > 5 else 1)
