#!/usr/bin/env python3
"""Verify a SHA256SUMS pack and both long-restart end crops without rendering."""

import argparse
import hashlib
from pathlib import Path
import re
import struct
import subprocess
import sys


# The long-restart end fixture is a 360 × 460 dp window at 3×.
# Back occupies the bottom 48 dp (Parts.kt). Details end where Back starts.
# Colors are pinned from LightPalette and DarkPalette in Theme.kt.
# The bottom Details padding is empty except for the scroll thumb in its 6 dp gutter.
WIDTH, HEIGHT = 1080, 1380
FOOTER_TOP = HEIGHT - 144
DETAILS_WIDTH = WIDTH - 18
BOUNDARY_STEM = "policy-request-restart-short-long"
PALETTES = {
    "light": ("fafaf8", "f2f3ef"),
    "dark": ("0b1a14", "10291f"),
}


def verify_manifest(manifest):
    root = manifest.parent.resolve()
    verified = {}
    paths = set()
    for line in manifest.read_text(encoding="utf-8").splitlines():
        match = re.fullmatch(r"([0-9a-f]{64}) [ *](.+)", line)
        if not match:
            raise ValueError(f"invalid SHA256SUMS entry: {line!r}")
        digest, name = match.groups()
        path = (root / name).resolve()
        if Path(name).is_absolute() or not path.is_relative_to(root) or path in paths:
            raise ValueError(f"invalid or duplicate artifact path: {name}")
        with path.open("rb") as artifact:
            if hashlib.file_digest(artifact, "sha256").hexdigest() != digest:
                raise ValueError(f"checksum mismatch: {name}")
        verified[Path(name)] = path
        paths.add(path)
    return verified


def verify_edge(path, theme):
    with path.open("rb") as source:
        header = source.read(24)
    if len(header) != 24 or header[:16] != b"\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR" or (
        struct.unpack(">II", header[16:]) != (WIDTH, HEIGHT)
    ):
        raise ValueError(f"expected a {WIDTH} × {HEIGHT} PNG: {path}")
    result = subprocess.run(
        ["ffmpeg", "-v", "error", "-i", str(path), "-frames:v", "1", "-threads", "1",
         "-f", "rawvideo", "-pix_fmt", "rgba", "-"],
        capture_output=True,
    )
    if result.returncode or len(result.stdout) != WIDTH * HEIGHT * 4:
        raise ValueError(f"could not decode boundary PNG: {path}")
    rgba = result.stdout
    bg, surface = (tuple(bytes.fromhex(color)) + (255,) for color in PALETTES[theme])
    for y, width, expected, region in (
        (FOOTER_TOP - 1, DETAILS_WIDTH, bg, "last inside Details row"),
        (FOOTER_TOP, WIDTH, surface, "immediate outside-bottom row"),
    ):
        for x in range(width):
            pixel = (y * WIDTH + x) * 4
            actual = tuple(rgba[pixel:pixel + 4])
            if actual != expected:
                raise ValueError(f"{theme} {region} at ({x}, {y}): expected {expected}, found {actual}")
    print(f"PASS {theme} boundary at rows {FOOTER_TOP - 1} and {FOOTER_TOP}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path, help="SHA256SUMS with paths relative to its directory")
    parser.add_argument("light", type=Path, help="light long-restart end PNG")
    parser.add_argument("dark", type=Path, help="dark long-restart end PNG")
    args = parser.parse_args()
    supplied = {"light": args.light, "dark": args.dark}
    images = {}
    try:
        verified = verify_manifest(args.manifest)
        root = args.manifest.parent.resolve()
        for theme, path in supplied.items():
            name = Path(BOUNDARY_STEM, f"{BOUNDARY_STEM}-{theme}-large-end.png")
            expected = root / name
            supplied_path = path.parent.resolve() / path.name
            if supplied_path != expected or verified.get(name) != expected:
                raise ValueError(f"expected named boundary PNG in manifest and arguments: {name}")
            images[theme] = expected
    except (OSError, ValueError) as error:
        print(f"FAIL manifest: {error}", file=sys.stderr)
        return 1
    print(f"PASS manifest ({len(verified)} artifacts)", flush=True)
    try:
        for theme, path in images.items():
            verify_edge(path, theme)
    except (OSError, ValueError) as error:
        print(f"FAIL boundary: {error}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
