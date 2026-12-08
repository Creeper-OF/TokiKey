#!/usr/bin/env python3
from collections import deque
import os
import sys
from pathlib import Path
from PIL import Image

ROOT = str(Path(__file__).resolve().parent.parent)
SRC = sys.argv[1] if len(sys.argv) > 1 else os.path.join(ROOT, "assets", "tokikey_logo.png")

os.makedirs(f"{ROOT}/assets", exist_ok=True)
os.makedirs(f"{ROOT}/desktop/src/assets", exist_ok=True)
os.makedirs(f"{ROOT}/desktop/src-tauri/icons", exist_ok=True)

im = Image.open(SRC).convert("RGBA")
w, h = im.size
px = im.load()

# Flood-fill pure black exterior from borders only (preserves dark charcoal emblem interior)
visited = bytearray(w * h)
bg = bytearray(w * h)
q = deque()

def try_seed(x, y):
    idx = y * w + x
    if visited[idx]:
        return
    r, g, b, _ = px[x, y]
    if max(r, g, b) <= 18:
        visited[idx] = 1
        bg[idx] = 1
        q.append((x, y))

for x in range(w):
    try_seed(x, 0)
    try_seed(x, h - 1)
for y in range(h):
    try_seed(0, y)
    try_seed(w - 1, y)

while q:
    cx, cy = q.popleft()
    for nx, ny in ((cx - 1, cy), (cx + 1, cy), (cx, cy - 1), (cx, cy + 1)):
        if 0 <= nx < w and 0 <= ny < h:
            idx = ny * w + nx
            if not visited[idx]:
                visited[idx] = 1
                r, g, b, _ = px[nx, ny]
                if max(r, g, b) <= 18:
                    bg[idx] = 1
                    q.append((nx, ny))

# Apply transparency + gentle 1px feather on exterior-adjacent dark edge pixels
for y in range(h):
    for x in range(w):
        idx = y * w + x
        if bg[idx]:
            px[x, y] = (0, 0, 0, 0)
        else:
            r, g, b, a = px[x, y]
            # Check if adjacent to exterior background
            adj_bg = False
            for nx, ny in ((x - 1, y), (x + 1, y), (x, y - 1), (x, y + 1)):
                if 0 <= nx < w and 0 <= ny < h and bg[ny * w + nx]:
                    adj_bg = True
                    break
            if adj_bg and max(r, g, b) < 36:
                px[x, y] = (r, g, b, int(a * 0.45))

bbox = im.getbbox()
if bbox:
    im = im.crop(bbox)

cw, ch = im.size
side = int(max(cw, ch) * 1.06)
canvas = Image.new("RGBA", (side, side), (0, 0, 0, 0))
canvas.paste(im, ((side - cw) // 2, (side - ch) // 2), im)

img256 = canvas.resize((256, 256), Image.Resampling.LANCZOS)
img128 = canvas.resize((128, 128), Image.Resampling.LANCZOS)
img32 = canvas.resize((32, 32), Image.Resampling.LANCZOS)

img256.save(f"{ROOT}/assets/tokikey_logo.png")
img256.save(f"{ROOT}/desktop/src/assets/logo.png")
img256.save(f"{ROOT}/desktop/src-tauri/icons/icon.png")
img128.save(f"{ROOT}/desktop/src-tauri/icons/128x128.png")
img32.save(f"{ROOT}/desktop/src-tauri/icons/32x32.png")
img256.save(
    f"{ROOT}/desktop/src-tauri/icons/icon.ico",
    format="ICO",
    sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)],
)
print("Processed TokiKey logo & ICO successfully:", canvas.size, "-> 256/128/32 + multi-size ICO")
