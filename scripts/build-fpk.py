#!/usr/bin/env python3
"""Build Go sync servers (3 platforms) and authentic fnOS .fpk packages (x86 + arm)."""

import hashlib
import io
import os
import re
import subprocess
import tarfile
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SERVER_DIR = ROOT / "server"
FPK_SRC = SERVER_DIR / "deploy" / "fpk"
OUT_DIR = ROOT / "releases" / "server"
OUT_DIR.mkdir(parents=True, exist_ok=True)


def run(cmd: list[str], cwd: Path, env: dict | None = None) -> None:
    print("+", " ".join(cmd))
    subprocess.run(cmd, cwd=str(cwd), env=env, check=True)


def add_bytes(tf: tarfile.TarFile, arcname: str, data: bytes, mode: int = 0o644) -> None:
    ti = tarfile.TarInfo(name=arcname)
    ti.size = len(data)
    ti.mode = mode
    ti.mtime = int(time.time())
    ti.uname = "root"
    ti.gname = "root"
    tf.addfile(ti, io.BytesIO(data))


def add_dir(tf: tarfile.TarFile, arcname: str, mode: int = 0o755) -> None:
    ti = tarfile.TarInfo(name=arcname)
    ti.type = tarfile.DIRTYPE
    ti.mode = mode
    ti.mtime = int(time.time())
    ti.uname = "root"
    ti.gname = "root"
    tf.addfile(ti)


def read_lf(path: Path) -> bytes:
    return path.read_bytes().replace(b"\r\n", b"\n")


def build_app_tgz(bin_path: Path) -> bytes:
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w:gz") as tf:
        add_bytes(tf, "tokikey-server", bin_path.read_bytes(), 0o755)
        add_dir(tf, "ui")
        add_bytes(tf, "ui/config", read_lf(FPK_SRC / "app" / "ui" / "config"), 0o644)
        add_dir(tf, "ui/images")
        for img in sorted((FPK_SRC / "app" / "ui" / "images").glob("*.png")):
            add_bytes(tf, f"ui/images/{img.name}", img.read_bytes(), 0o644)
        add_dir(tf, "config")
        add_bytes(tf, "config/privilege", read_lf(FPK_SRC / "config" / "privilege"), 0o644)
        add_bytes(tf, "config/resource", read_lf(FPK_SRC / "config" / "resource"), 0o644)
    return buf.getvalue()


def build_fpk(platform: str, bin_path: Path, version: str) -> Path:
    app_tgz = build_app_tgz(bin_path)
    checksum = hashlib.md5(app_tgz).hexdigest()

    manifest_txt = (FPK_SRC / "manifest").read_text(encoding="utf-8").replace("\r\n", "\n")
    manifest_txt = re.sub(r"(?m)^platform\s*=.*$", f"platform                   = {platform}", manifest_txt)
    manifest_txt = re.sub(r"(?m)^version\s*=.*$", f"version                    = {version}", manifest_txt)
    manifest_txt = re.sub(r"(?m)^checksum\s*=.*\n?", "", manifest_txt).rstrip("\n")
    manifest_txt += f"\nchecksum                   = {checksum}\n"

    out_path = OUT_DIR / f"tokikey-fnos-{version}-{platform}.fpk"
    with tarfile.open(out_path, "w:gz") as tf:
        add_bytes(tf, "app.tgz", app_tgz, 0o644)
        add_dir(tf, "cmd")
        for script in sorted((FPK_SRC / "cmd").iterdir()):
            if script.is_file():
                add_bytes(tf, f"cmd/{script.name}", read_lf(script), 0o755)
        add_dir(tf, "config")
        add_bytes(tf, "config/privilege", read_lf(FPK_SRC / "config" / "privilege"), 0o644)
        add_bytes(tf, "config/resource", read_lf(FPK_SRC / "config" / "resource"), 0o644)
        add_bytes(tf, "ICON.PNG", (FPK_SRC / "ICON.PNG").read_bytes(), 0o644)
        add_bytes(tf, "ICON_256.PNG", (FPK_SRC / "ICON_256.PNG").read_bytes(), 0o644)
        add_bytes(tf, "manifest", manifest_txt.encode("utf-8"), 0o644)

    print(f"Built {out_path.name} ({out_path.stat().st_size / 1024 / 1024:.2f} MB, checksum={checksum})")
    return out_path


def main() -> None:
    main_go = (SERVER_DIR / "cmd" / "tokikey-server" / "main.go").read_text(encoding="utf-8")
    m = re.search(r'const version = "([^"]+)"', main_go)
    version = m.group(1) if m else "1.2.0"

    run(["go", "vet", "./..."], cwd=SERVER_DIR)
    run(["go", "test", "-v", "./..."], cwd=SERVER_DIR)

    base_env = os.environ.copy()
    base_env["CGO_ENABLED"] = "0"
    targets = [
        ("linux", "amd64", OUT_DIR / "tokikey-server-linux-amd64"),
        ("linux", "arm64", OUT_DIR / "tokikey-server-linux-arm64"),
        ("windows", "amd64", OUT_DIR / "tokikey-server-windows-amd64.exe"),
    ]
    for goos, goarch, dest in targets:
        env = base_env.copy()
        env["GOOS"] = goos
        env["GOARCH"] = goarch
        run(["go", "build", "-trimpath", "-ldflags=-s -w", "-o", str(dest), "./cmd/tokikey-server"], cwd=SERVER_DIR, env=env)

    build_fpk("x86", OUT_DIR / "tokikey-server-linux-amd64", version)
    build_fpk("arm", OUT_DIR / "tokikey-server-linux-arm64", version)


if __name__ == "__main__":
    main()
