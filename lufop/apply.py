"""Adds Lufop and Blitzer.de live to a checkout of Forsigh/waze-patches (argument: its folder).

Copies our Java files next to Forsigh's speed cameras, adds the Morphe row of the Lufop import, and changes the
lines of Forsigh's code listed in EDITS. Each of them must be found exactly once: otherwise nothing is written,
the missing ones are named, and the exit code is 1, so an incomplete Waze is never published.
"""
import pathlib, re, sys

import blitzer

here = pathlib.Path(__file__).parent
up = pathlib.Path(sys.argv[1])
app = up / "extensions/waze/audio-apps/src/main/java/io/github/forsigh/waze/extension/audioapps"
kotlin = up / "patches/src/main/kotlin/io/github/forsigh/waze"
SETTINGS = "io.github.forsigh.waze.extension.audioapps.radars.BlitzerSettings"

# file, what it is for, Forsigh's line (regular expression), ours
EDITS = [
    ("radars/Radars.java", "cameras: Lufop's and Blitzer.de's join Radarbot's",
     r"^( *)rb = new HashMap<>\(rbRows\);\n", r"\g<0>\1BlitzerLive.addTo(rb);\n\1LufopImportActivity.addTo(rb);\n"),
    ("radars/Radars.java", "cameras: Lufop's are enough at start-up",
     r"^( *)if \(any\) rebuild\(\);$", r"\1if (any || LufopImportActivity.hasPoints()) rebuild();"),
    ("radars/Radars.java", "cameras: redrawn when ours change",
     r"private static void rebuild\(\)", "static void rebuild()"),
    ("radars/Radars.java", "Blitzer.de: refreshed on the road",
     r"^( *)countryCheckAt = now;\n", r"\g<0>\1BlitzerLive.onFix(fix);\n"),
    ("radars/Radars.java", "Blitzer.de: first position before the satellites are found",
     r"^( *)lm\.requestLocationUpdates\(p, 1000, 0, l, Looper\.getMainLooper\(\)\);\n",
     r"\g<0>\1BlitzerLive.begin(lm);\n"),
    ("settings/ForsighSettingsActivity.java", "Blitzer.de: its row in Forsigh Patches -> Alerts",
     r'^( *)(list\.addView\(|addRow\("alerts", )unitsRow\(\)\);\n',
     rf'\g<0>\1\2linkRow("Blitzer.de", {SETTINGS}.summary(),\n\1        {SETTINGS}.opener(this)));\n'),

    ("radars/Radars.java", "alert: the road's limit when the camera has none",
     r"private static void show\(int\[\] cam, (int distance, float speedMs, int warn, boolean fresh\) \{\n)",
     r"private static void show(int[] found, \1        int[] cam = RadarExtras.withLimit(found);\n"),
    ("radars/Radars.java", "alert: the camera shown stays the same one",
     r"shownCam = cam;", "shownCam = found;"),
    ("radars/Radars.java", "alert: the title of a camera without a limit",
     r"Texts\.cameraTitle\(typeOf\(cam\), cam\[2\]\)", "Texts.cameraTitle(typeOf(cam), RadarExtras.ownLimit(cam))"),
    ("radars/Radars.java", "alert: beeps over the limit, for every camera, from the first alert until it is passed",
     r'cam\[2\] > 0 && !"SC"\.equals\(typeOf\(cam\)\) && Math\.round\(speedMs \* 3\.6f\) > cam\[2\]\n'
     r" *&& distance <= OVERSPEED_M\) \{",
     "cam[2] > 0 && Math.round(speedMs * 3.6f) > cam[2] && distance > 0) {"),
    ("radars/Radars.java", "alert: beeps faster and faster",
     r"now - overspeedBeepAt >= OVERSPEED_BEEP_MS", "now - overspeedBeepAt >= RadarExtras.beepEvery(distance)"),
    ("radars/Radars.java", "alert: the source in the log",
     r'"alert: " \+ title\(cam\) \+ " type="', '"alert: " + title(cam) + " (" + RadarExtras.name(cam) + ") type="'),
    ("radars/Radars.java", "card: the source, under the title (large card)",
     r"String sourceText = Texts\.sourceRadarbot\(\);",
     "String sourceText = RadarExtras.source(cam, Texts.sourceRadarbot());"),
    ("radars/Radars.java", "card: the source, next to the distance (small card)",
     r"Texts\.distance\(distance\)(, w / 2, by \+ bh / 2 \+ 5 \* dp, bw - 12 \* dp, 14 \* dp\);)",
     r'Texts.distance(distance) + "  ·  " + RadarExtras.name(cam)\1'),

    # Forsigh keeps one sign per grid cell: two at a cell's edge overlap while others with room are hidden.
    ("radars/MapIcons.java", "map: a real distance between two signs",
     r"java\.util\.HashSet<Long> taken = new java\.util\.HashSet<>\(\);", "List<int[]> taken = new ArrayList<>();"),
    ("radars/MapIcons.java", "map: which distance", r"double cell = box\[4\] / SPACING_DIV;", "double cell = box[4] / 20;"),
    ("radars/MapIcons.java", "map: no sign too close to another",
     r"^( *)if \(!taken\.add\(spotOf\(cam\[0\] / 1e6, cam\[1\] / 1e6, cell\)\)\) continue;\n",
     r"\1if (RadarExtras.crowded(cam, taken, cell)) continue;\n\1taken.add(cam);\n"),
    ("radars/MapIcons.java", "map: live cameras first, and more than the 800 nearest looked at",
     r"for \(int\[\] cam : (Radars\.inBox\([^;{]*?), CAP \* 4\)\) \{",
     r"for (int[] cam : RadarExtras.liveFirst(\1, CAP * 40))) {"),
    ("radars/MapIcons.java", "map: live cameras are never hidden",
     r"!WazeCameras\.missingInWaze\(cam\)", "!RadarExtras.onMap(cam)"),
    ("radars/MapIcons.java", "map: the source of a tapped sign",
     r"Texts\.mapIconSource\(\)", "RadarExtras.source(cam, Texts.mapIconSource())"),
]


def fail(lines):
    sys.exit("NOT APPLIED\n" + "\n".join("- " + line for line in lines))


# The countries of exceptions.txt: codes separated by anything, # starts a comment.
text = re.sub(r"#.*", "", (here / "exceptions.txt").read_text(encoding="utf-8"))
codes = list(dict.fromkeys(re.findall(r"[A-Z]+", text.upper())))
zones = (here / "NoWarnZones.java").read_text(encoding="utf-8")
unknown = [c for c in codes if f'            "{c}",\n' not in zones]
if unknown:
    fail(["exceptions.txt: unknown country code " + c for c in unknown])
request = blitzer.read()
fill = {"COUNTRIES": " ".join(codes)}
for key in ("api", "agent", "referer"):
    if not re.fullmatch(blitzer.VALID[key], request.get(key, "")):
        fail(["blitzer.txt: unexpected " + key])
    fill[key.upper()] = request[key]

out, missing = {}, []
for name, what, old, new in EDITS:
    path = app / name
    code = out.get(path) or (path.read_text(encoding="utf-8") if path.exists() else "")
    out[path], n = re.subn(old, new, code, flags=re.M)
    if n != 1:
        missing.append(f"{name}: {what} (found {n} times)")

# The Morphe row works on the same Waze versions as Forsigh's speed cameras.
compat = re.search(r"compatibleWith\((\w+)\)", (kotlin / "RadarbotPatch.kt").read_text(encoding="utf-8"))
if not compat:
    missing.append("RadarbotPatch.kt: compatibleWith(...)")
if missing:
    fail(missing)
out[kotlin / "LufopPatch.kt"] = (here / "LufopPatch.kt").read_text(encoding="utf-8").replace(
    "COMPATIBILITY_WAZE_529", compat.group(1))

# Not needed for the rest: map icons on Waze 5.29.5. Forsigh tries the 5.30 class name first, which also exists
# (as another class) on 5.29.5, so the older name is never reached. Try each name against the constructor itself.
icons = app / "radars/MapIcons.java"
for var, ctor, cls, new, old in (
        ("screenCb", "kAs", "cAs", "com.waze.main_screen.l.b.b", "com.waze.main_screen.r.a.b"),
        ("markerOptions", "kBv", "cBv", "com.waze.map.main.cc", "com.waze.design_components.d")):
    block = re.search(r"^([ \t]*)Class<\?> " + var + r" = null;.*?" + ctor + r" = " + cls
                      + r"\.getConstructor\((.*?)\);\n", out[icons], re.M | re.S)
    if not block:
        print("map icons on 5.29.5: " + var + " not found, skipped")
        continue
    pad, args = block.group(1), block.group(2).replace(var, "Class.forName(name)")
    out[icons] = out[icons][:block.start()] + (
        f'{pad}{ctor} = null;\n'
        f'{pad}for (String name : new String[] {{"{new}", "{old}"}}) {{\n'
        f'{pad}    try {{\n'
        f'{pad}        {ctor} = {cls}.getConstructor({args});\n'
        f'{pad}        break;\n'
        f'{pad}    }} catch (ClassNotFoundException | NoSuchMethodException ignored) {{\n'
        f'{pad}    }}\n'
        f'{pad}}}\n'
        f'{pad}if ({ctor} == null) throw new NoSuchMethodException("{ctor}");\n') + out[icons][block.end():]

for file in here.glob("*.java"):
    out[app / "radars" / file.name] = re.sub("@([A-Z]+)@", lambda m: fill[m.group(1)], file.read_text(encoding="utf-8"))
for path, code in out.items():
    path.write_text(code, encoding="utf-8")
print(f"applied: {len(EDITS)} changes, Blitzer.de paused in: " + (fill["COUNTRIES"] or "no country"))
