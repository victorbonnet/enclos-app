#!/usr/bin/env python3
"""Verify the cipher package and features in the default Android core build.

What this shows: the one chacha20poly1305 the Android builds use has its
`zeroize` feature, so the cipher wipes its own key material when dropped.

What it does not show: that the device's keys are wiped. The static Noise
private key leaves Rust as plain bytes (`generate_noise_keypair` in
core-ffi copies it out of its zeroizing wrapper for the binding), and the
copies the binding and Kotlin then hold are not wiped by anything here.
"""

import json
from pathlib import Path
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]
TARGETS = ("aarch64-linux-android", "x86_64-linux-android")


def check(target, offline):
    def cargo(command, *args):
        return subprocess.check_output(
            ["cargo", command, "--locked", *offline, *args], cwd=ROOT, text=True
        )

    graph = json.loads(cargo("metadata", "--format-version", "1",
                             "--filter-platform", target))
    packages = {package["id"]: package for package in graph["packages"]}
    nodes = {node["id"]: node for node in graph["resolve"]["nodes"]}
    core, = [pkg for pkg in graph["workspace_members"]
             if packages[pkg]["name"] == "core-ffi"]

    def dependency(parent, name):
        matches = {edge["pkg"] for edge in nodes[parent]["deps"]
                   if packages[edge["pkg"]]["name"] == name
                   and any(kind["kind"] is None for kind in edge["dep_kinds"])}
        if len(matches) != 1:
            raise ValueError(f"{parent} needs one normal {name} dependency, found {sorted(matches)}")
        return matches.pop()

    protocol = dependency(core, "enclos-protocol")
    snow = dependency(protocol, "snow")
    cipher = dependency(snow, "chacha20poly1305")

    # Metadata supplies full package IDs. The normal-edge tree also checks
    # features without relying on metadata's build/dev feature union.
    tree = cargo("tree", "-p", "core-ffi", "--target", target, "--edges", "normal",
                 "--invert", cipher, "--prefix", "depth", "--format", "{p}|{f}")
    roots = [line.partition("|")[2].split(",")
             for line in tree.splitlines() if line.startswith("0")]
    if not roots or any("zeroize" not in features for features in roots):
        raise ValueError(f"{snow} uses {cipher} without zeroize")

    for parent in (core, protocol):
        direct = dependency(parent, "chacha20poly1305")
        if direct != cipher:
            raise ValueError(f"{parent} uses {direct}, but {snow} uses {cipher}")

    print(f"{target}: core-ffi, enclos-protocol and {snow} share {cipher} with zeroize")


def main():
    offline = sys.argv[1:]
    if offline not in ([], ["--offline"]):
        sys.exit(f"usage: {sys.argv[0]} [--offline]")
    failed = False
    for target in TARGETS:
        try:
            check(target, offline)
        except (ValueError, KeyError, subprocess.CalledProcessError) as error:
            print(f"{target}: {error}", file=sys.stderr)
            failed = True
    return int(failed)


if __name__ == "__main__":
    sys.exit(main())
