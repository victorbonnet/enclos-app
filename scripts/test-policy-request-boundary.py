#!/usr/bin/env python3
"""Exercise the independent verifier against deterministic, disposable pack copies."""

import argparse
import hashlib
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile


SCRIPT = Path(__file__).with_name("verify-policy-request-boundary.py")
STEM = "policy-request-restart-short-long"
IMAGES = [f"{STEM}/{STEM}-{theme}-large-end.png" for theme in ("light", "dark")]


def verify(pack, names, expected, message):
    result = subprocess.run(
        [sys.executable, str(SCRIPT), str(pack / "SHA256SUMS"), *(str(pack / name) for name in names)],
        capture_output=True, text=True,
    )
    output = result.stdout + result.stderr
    if result.returncode != expected or message not in output:
        raise AssertionError(f"expected exit {expected} and {message!r}, got {result.returncode}\n{output}")
    print(output, end="")


def repin(pack, name):
    manifest = pack / "SHA256SUMS"
    lines = manifest.read_text(encoding="utf-8").splitlines()
    matches = [i for i, line in enumerate(lines) if Path(line[66:]).as_posix() == name]
    if len(matches) != 1:
        raise ValueError(f"expected one manifest entry for {name}")
    digest = hashlib.sha256((pack / name).read_bytes()).hexdigest()
    lines[matches[0]] = f"{digest}  {name}"
    manifest.write_text("\n".join(lines) + "\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pack", type=Path, help="directory containing SHA256SUMS and the screenshot folders")
    source = parser.parse_args().pack.resolve()
    verify(source, IMAGES, 0, "PASS dark boundary")
    with tempfile.TemporaryDirectory(prefix="policy-boundary-") as directory:
        for index, name in enumerate(IMAGES):
            pack = Path(directory) / str(index)
            shutil.copytree(source, pack)
            original = pack / name
            mutant = original.with_name("mutant.png")
            subprocess.run(
                ["ffmpeg", "-v", "error", "-i", str(original), "-vf",
                 "format=rgba,drawbox=x=32:y=1236:w=1:h=1:color=magenta:t=fill",
                 "-frames:v", "1", "-threads", "1", "-update", "1", str(mutant)],
                check=True,
            )
            mutant.replace(original)
            verify(pack, IMAGES, 1, "checksum mismatch")
            repin(pack, name)
            verify(pack, IMAGES, 2, "immediate outside-bottom row at (32, 1236)")

        # A byte-identical image with a valid hash under a different name
        # must not substitute for the prescribed capture.
        pack = Path(directory) / "substituted"
        shutil.copytree(source, pack)
        alias = "other-light.png"
        shutil.copyfile(pack / IMAGES[0], pack / alias)
        with (pack / "SHA256SUMS").open("a", encoding="utf-8") as manifest:
            manifest.write(f"{hashlib.sha256((pack / alias).read_bytes()).hexdigest()}  {alias}\n")
        verify(pack, [alias, IMAGES[1]], 1, "expected named boundary PNG")
    verify(source, IMAGES, 0, "PASS dark boundary")


if __name__ == "__main__":
    main()
