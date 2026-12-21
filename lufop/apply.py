"""Adds the Lufop import to a checkout of Forsigh/waze-patches (argument: its folder).

Two new files, plus one line in Radars.rebuild() so the Lufop points join Radarbot's. The Lufop row
takes the same Waze compatibility as Forsigh's speed-camera row. Exits non-zero if an anchor is gone.
"""
import pathlib, re, shutil, sys

here = pathlib.Path(__file__).parent
up = pathlib.Path(sys.argv[1])
radars = up / "extensions/waze/audio-apps/src/main/java/io/github/forsigh/waze/extension/audioapps/radars"
kotlin = up / "patches/src/main/kotlin/io/github/forsigh/waze"

shutil.copy(here / "LufopImportActivity.java", radars / "LufopImportActivity.java")

compat = re.search(r"compatibleWith\([^)]*\)", (kotlin / "RadarbotPatch.kt").read_text())
if not compat:
    sys.exit("RadarbotPatch.kt: compatibleWith(...) not found")
kt = (here / "LufopPatch.kt").read_text()
kt = re.sub(r"compatibleWith\([^)]*\)", compat.group(0), kt)
const = re.search(r"COMPATIBILITY_\w+", compat.group(0))
if const:
    kt = re.sub(r"import io\.github\.forsigh\.waze\.WazeConstants\.COMPATIBILITY_\w+",
                "import io.github.forsigh.waze.WazeConstants." + const.group(0), kt)
(kotlin / "LufopPatch.kt").write_text(kt)

src = radars / "Radars.java"
java = src.read_text(encoding="utf-8")
anchor = re.search(r"^(\s*)rb = new HashMap<>\(rbRows\);\n", java, re.M)
if not anchor:
    sys.exit("Radars.java: 'rb = new HashMap<>(rbRows);' not found")
java = java[:anchor.end()] + anchor.group(1) + "LufopImportActivity.addTo(rb);\n" + java[anchor.end():]
src.write_text(java, encoding="utf-8")
print("lufop: applied (" + compat.group(0) + ")")
