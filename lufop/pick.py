"""Prints which Forsigh branch to build: the one with the newest version, "main" (stable) or "dev".

Arguments: the gradle.properties of main, then of dev. 0.30.80 is newer than 0.30.80-dev.4, which is
newer than 0.30.79. Falls back to main when dev's version cannot be read.
"""
import re, sys


def version(path):
    try:
        m = re.search(r"^version *= *(\d+(?:\.\d+)*)(?:-[A-Za-z]+\.?(\d+)?)?\s*$", open(path).read(), re.M)
    except OSError:
        m = None
    if not m:
        return ()
    pre = "-" in m.group(0)
    return tuple(int(n) for n in m.group(1).split(".")), 0 if pre else 1, int(m.group(2) or 0)


print("dev" if version(sys.argv[2]) > version(sys.argv[1]) else "main")
