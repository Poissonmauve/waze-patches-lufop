"""Adds Lufop and Blitzer.de live to a checkout of Forsigh/waze-patches (argument: its folder).

Lufop: the import screen, its Morphe row (same Waze versions as Forsigh's speed-camera row) and its points
next to Radarbot's, whose data is never changed. Blitzer.de: its live points and its settings row, with the
countries of exceptions.txt and the address of blitzer.txt. Also a fix for the map icons on Waze 5.29.5.
Exits non-zero if Lufop no longer fits; Blitzer.de is then left out instead, and Lufop goes on without it.
"""
import pathlib, re, shutil, sys

import blitzer

here = pathlib.Path(__file__).parent
up = pathlib.Path(sys.argv[1])
radars = up / "extensions/waze/audio-apps/src/main/java/io/github/forsigh/waze/extension/audioapps/radars"
kotlin = up / "patches/src/main/kotlin/io/github/forsigh/waze"

shutil.copy(here / "LufopImportActivity.java", radars / "LufopImportActivity.java")

compat = re.search(r"compatibleWith\([^)]*\)", (kotlin / "RadarbotPatch.kt").read_text())
if not compat:
    sys.exit("RadarbotPatch.kt: compatibleWith(...) not found")
const = re.search(r"COMPATIBILITY_\w+", compat.group(0))
kt = (here / "LufopPatch.kt").read_text()
kt = re.sub(r"compatibleWith\([^)]*\)", compat.group(0), kt)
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
# Blitzer.de live: its points join last, each GPS fix may start a refresh, and it has a row in Forsigh
# Patches -> Alerts (Forsigh's stable and dev build that menu differently). All of it, or nothing.
codes = " ".join(l for l in (here / "exceptions.txt").read_text(encoding="utf-8").splitlines() if not l.startswith("#")).split()
zones = (here / "NoWarnZones.java").read_text()
unknown = [c for c in codes if not re.fullmatch("[A-Z]{2}", c) or f'            "{c}",\n' not in zones]
if unknown:
    sys.exit("exceptions.txt: unknown country codes: " + " ".join(unknown))
menu = radars.parent / "settings/ForsighSettingsActivity.java"
name = "io.github.forsigh.waze.extension.audioapps.radars.BlitzerSettings"
live, a = re.subn(r"^(\s*)LufopImportActivity\.addTo\(rb\);\n", r"\1BlitzerLive.addTo(rb);\n\g<0>", java, flags=re.M)
live, b = re.subn(r"^( *)countryCheckAt = now;\n", r"\g<0>\1BlitzerLive.onFix(fix);\n", live, flags=re.M)
# Not needed for the rest: a first position before the satellites are found.
live, e = re.subn(r"^( *)lm\.requestLocationUpdates\(p, 1000, 0, l, Looper\.getMainLooper\(\)\);\n", r"\g<0>\1BlitzerLive.begin(lm);\n", live, flags=re.M)
print("blitzer first position: " + ("applied" if e == 1 else "line not found, skipped"))
live, c = re.subn(r"private static void rebuild\(\)", "static void rebuild()", live)
page, d = re.subn(r'^( *)(list\.addView\(|addRow\("alerts", )unitsRow\(\)\);\n',
                  rf'\g<0>\1\2linkRow("Blitzer.de", {name}.summary(),\n\1        {name}.opener(this)));\n',
                  menu.read_text(encoding="utf-8") if menu.exists() else "", flags=re.M)
if a == b == c == d == 1:
    java = live
    menu.write_text(page, encoding="utf-8")
    request = blitzer.read()
    for file in ("BlitzerLive.java", "BlitzerSettings.java", "NoWarnZones.java"):
        code = (here / file).read_text(encoding="utf-8").replace("@COUNTRIES@", " ".join(codes))
        for key in ("api", "agent", "referer"):
            if not re.fullmatch(blitzer.VALID[key], request[key]):
                sys.exit("blitzer.txt: unexpected " + key)
            code = code.replace("@" + key.upper() + "@", request[key])
        (radars / file).write_text(code, encoding="utf-8")
    print("blitzer: applied, paused in " + " ".join(codes))
else:
    print(f"blitzer: left out, Forsigh's code has changed ({a}{b}{c}{d})")
# The alert card names its source too.
if java.count("String sourceText = Texts.sourceRadarbot();") == 1:
    java = java.replace("String sourceText = Texts.sourceRadarbot();",
                        "String sourceText = LufopImportActivity.source(cam, Texts.sourceRadarbot());")
    print("alert card source: applied")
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
# Signs: keep a real distance between two of them (Forsigh keeps one per grid cell, so two at a cell's edge
# overlap while others with room are hidden), look further than the 800 nearest, put a live camera
# before the others, and name the right source.
# All of it, or nothing once Forsigh changes these lines.
signs = code
for old, new in (
        ("java.util.HashSet<Long> taken = new java.util.HashSet<>();", "List<int[]> taken = new ArrayList<>();"),
        ("double cell = box[4] / SPACING_DIV;", "double cell = box[4] / 20;"),
        ("for (int[] cam : Radars.inBox(", "for (int[] cam : LufopImportActivity.liveFirst(Radars.inBox("),
        ("/ 2, CAP * 4))", "/ 2, CAP * 40)))"),
        ("if (!taken.add(spotOf(cam[0] / 1e6, cam[1] / 1e6, cell))) continue;",
         "if (LufopImportActivity.crowded(cam, taken, cell)) continue;\n                taken.add(cam);"),
        ("Texts.mapIconSource()", "LufopImportActivity.source(cam, Texts.mapIconSource())")):
    if code.count(old) != 1:
        print("map signs fix: left out, Forsigh's code has changed: " + old)
        break
    signs = signs.replace(old, new)
else:
    code = signs
    print("map signs fix: applied")
icons.write_text(code, encoding="utf-8")
print("lufop: applied (" + compat.group(0) + ")")
