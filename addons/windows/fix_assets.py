#!/usr/bin/env python3
"""Prepares Winlator Cmod's big files for the PCPlay Windows add-on build.

Usage: fix_assets.py <winlator-checkout> <Winlator-Cmod release APK>

1. Fills in the big files that Winlator Cmod does not keep in its source
   (Wine system image, Proton, some graphics driver files) from the matching
   release APK, whose SHA-256 the workflow checks. Files kept in Git LFS are
   also checked against the SHA-256 the pinned source records. Optional
   downloads that only Winlator's own home screen installs (assets/contents)
   and the Arm64EC build of Proton are left out.
2. The Wine system files are compiled with Winlator Cmod's app folder
   (/data/data/com.winlator.cmod) built in. The add-on has its own package
   name of the same length (io.pcplay.windows), so every occurrence is
   replaced byte for byte, inside the compressed archives too.

No game code or key is involved; this only moves Winlator's own files.
"""
import hashlib
import io
import os
import pathlib
import shutil
import subprocess
import sys
import tarfile
import tempfile
import zipfile

OLD = b"com.winlator.cmod"
NEW = b"io.pcplay.windows"
assert len(OLD) == len(NEW)
LFS_HEADER = b"version https://git-lfs.github.com/spec/v1"
XZ_MAGIC = b"\xfd7zXZ\x00"
ZSTD_MAGIC = b"\x28\xb5\x2f\xfd"


def lfs_pointer(path):
    if path.stat().st_size > 1024:
        return None
    data = path.read_bytes()
    if not data.startswith(LFS_HEADER):
        return None
    fields = dict(line.split(" ", 1) for line in data.decode().splitlines() if " " in line)
    oid = fields.get("oid", "")
    if not oid.startswith("sha256:"):
        sys.exit(f"{path}: LFS pointer without sha256")
    return oid[len("sha256:"):], int(fields.get("size", "-1"))


def skipped(name):
    """APK files the add-on does not need (see the module docstring)."""
    return name.startswith("contents/") or name.startswith("proton-9.0-arm64ec")


def copy_entry(z, entry, path, expected_sha=None):
    digest = hashlib.sha256()
    path.parent.mkdir(parents=True, exist_ok=True)
    part = path.with_name(path.name + ".part")
    with z.open(entry) as src, open(part, "wb") as dst:
        for chunk in iter(lambda: src.read(1 << 20), b""):
            digest.update(chunk)
            dst.write(chunk)
    if expected_sha is not None and digest.hexdigest() != expected_sha:
        part.unlink()
        sys.exit(f"{entry}: checksum differs from the pinned source; refusing to build")
    part.replace(path)


def fill_from_apk(assets, apk):
    filled = 0
    with zipfile.ZipFile(apk) as z:
        names = {n for n in z.namelist() if n.startswith("assets/") and not n.endswith("/")}
        # Git LFS placeholders in the source: fill and check.
        for path in sorted(p for p in assets.rglob("*") if p.is_file()):
            pointer = lfs_pointer(path)
            if pointer is None:
                continue
            entry = "assets/" + path.relative_to(assets).as_posix()
            if entry not in names:
                sys.exit(f"{entry}: not in the release APK; the pinned source and APK do not match")
            copy_entry(z, entry, path, pointer[0])
            filled += 1
            print(f"filled {entry} (checksum ok)")
        # Files the source does not carry at all.
        for entry in sorted(names):
            rel = entry[len("assets/"):]
            path = assets / rel
            if path.exists() or skipped(rel):
                continue
            if ".." in pathlib.PurePosixPath(rel).parts:
                sys.exit(f"{entry}: unsafe name in the APK")
            copy_entry(z, entry, path)
            filled += 1
            print(f"added {entry} ({path.stat().st_size >> 20} MB)")
    if not (assets / "imagefs.txz").is_file():
        sys.exit("imagefs.txz is missing after filling; the release APK does not match")
    print(f"{filled} files taken from the release APK")


def decompress(path, out):
    with open(path, "rb") as f:
        head = f.read(6)
    if head.startswith(XZ_MAGIC):
        tool = ["xz", "-dc"]
    elif head.startswith(ZSTD_MAGIC):
        tool = ["zstd", "-dcq"]
    else:
        return None
    with open(out, "wb") as dst:
        subprocess.run(tool + [str(path)], stdout=dst, check=True)
    return tool[0]


def contains(path, needle):
    overlap = len(needle) - 1
    tail = b""
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(8 << 20), b""):
            if needle in tail + chunk:
                return True
            tail = chunk[-overlap:]
    return False


def rewrite_tar(src, dst):
    with tarfile.open(src, "r:") as tin, tarfile.open(dst, "w:", format=tin.format or tarfile.GNU_FORMAT) as tout:
        for m in tin:
            m.name = m.name.replace(OLD.decode(), NEW.decode())
            if m.linkname:
                m.linkname = m.linkname.replace(OLD.decode(), NEW.decode())
            for key in list(m.pax_headers):
                m.pax_headers[key] = m.pax_headers[key].replace(OLD.decode(), NEW.decode())
            if m.isfile():
                data = tin.extractfile(m).read().replace(OLD, NEW)
                m.size = len(data)
                tout.addfile(m, io.BytesIO(data))
            else:
                tout.addfile(m)


def compress(tool, src, dst):
    cmd = ["xz", "-T0", "-6", "-c", str(src)] if tool == "xz" else ["zstd", "-T0", "-15", "-q", "-c", str(src)]
    with open(dst, "wb") as out:
        subprocess.run(cmd, stdout=out, check=True)


def fix_package(files):
    rewritten = 0
    with tempfile.TemporaryDirectory() as tmp:
        tmp = pathlib.Path(tmp)
        for path in files:
            raw = tmp / "raw.tar"
            tool = decompress(path, raw)
            if tool is None:
                if contains(path, OLD):
                    path.write_bytes(path.read_bytes().replace(OLD, NEW))
                    rewritten += 1
                    print(f"fixed {path.name}")
                continue
            if not contains(raw, OLD):
                raw.unlink()
                continue
            fixed = tmp / "fixed.tar"
            try:
                rewrite_tar(raw, fixed)
            except tarfile.TarError:
                sys.exit(f"{path}: contains the Winlator path but is not a tar archive")
            out = tmp / "out"
            compress(tool, fixed, out)
            shutil.move(str(out), str(path))
            raw.unlink()
            fixed.unlink()
            rewritten += 1
            print(f"fixed {path.name} ({path.stat().st_size >> 20} MB)")
    print(f"{rewritten} files now use io.pcplay.windows")


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    checkout = pathlib.Path(sys.argv[1])
    apk = pathlib.Path(sys.argv[2])
    main_dir = checkout / "app/src/main"
    assets = main_dir / "assets"
    fill_from_apk(assets, apk)
    files = sorted(p for p in assets.rglob("*") if p.is_file())
    files += sorted(p for p in (main_dir / "jniLibs").rglob("*") if p.is_file())
    files += sorted(p for p in (main_dir / "cpp/jniLibs").rglob("*") if p.is_file())
    fix_package(files)
    left = [str(p) for p in files if p.exists() and decompress_free_contains(p)]
    if left:
        sys.exit("still contains the Winlator path: " + ", ".join(left))


def decompress_free_contains(path):
    """Plain files only (archives were checked while rewriting)."""
    with open(path, "rb") as f:
        head = f.read(6)
    if head.startswith(XZ_MAGIC) or head.startswith(ZSTD_MAGIC):
        return False
    return contains(path, OLD)


if __name__ == "__main__":
    main()
