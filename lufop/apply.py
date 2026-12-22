"""Adds the Lufop import to a checkout of Forsigh/waze-patches (argument: its folder).

Two new files, plus two lines in Radars.java so the Lufop points show next to Radarbot's, whose data is
never changed, and a fix for the map icons on Waze 5.29.5 (MapIcons.java). The Lufop row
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
# Start-up only builds the map when Radarbot data is cached; Lufop's points are enough too.
java, n = re.subn(r"^(\s*)if \(any\) rebuild\(\);$", r"\1if (any || LufopImportActivity.hasPoints()) rebuild();", java, flags=re.M)
print("lufop at start-up: " + ("applied" if n == 1 else "line not found, skipped"))
src.write_text(java, encoding="utf-8")
# Map icons on 5.29.5: Forsigh tries the 5.30 class name first, which also exists (as another class) on
# 5.29.5, so the older name is never reached. Try each name against the constructor itself instead.
# Skipped, not fatal, once Forsigh changes these lines.
icons = radars / "MapIcons.java"
code = icons.read_text(encoding="utf-8")
for var, ctor, cls, new, old in (
        ("screenCb", "kAs", "cAs", "com.waze.main_screen.l.b.b", "com.waze.main_screen.r.a.b"),
        ("markerOptions", "kBv", "cBv", "com.waze.map.main.cc", "com.waze.design_components.d")):
    block = re.search(
        r"^([ \t]*)Class<\?> " + var + r" = null;.*?" + ctor + r" = " + cls + r"\.getConstructor\((.*?)\);\n",
        code, re.M | re.S)
    if not block:
        print("map icons fix: " + var + " block not found, skipped")
        continue
    pad, args = block.group(1), block.group(2).replace(var, "Class.forName(name)")
    fixed = (f'{pad}{ctor} = null;\n'
             f'{pad}for (String name : new String[] {{"{new}", "{old}"}}) {{\n'
             f'{pad}    try {{\n'
             f'{pad}        {ctor} = {cls}.getConstructor({args});\n'
             f'{pad}        break;\n'
             f'{pad}    }} catch (ClassNotFoundException | NoSuchMethodException ignored) {{\n'
             f'{pad}    }}\n'
             f'{pad}}}\n'
             f'{pad}if ({ctor} == null) throw new NoSuchMethodException("{ctor}");\n')
    code = code[:block.start()] + fixed + code[block.end():]
    print("map icons fix: " + var + " applied")
icons.write_text(code, encoding="utf-8")
print("lufop: applied (" + compat.group(0) + ")")
