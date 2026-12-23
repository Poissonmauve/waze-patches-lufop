package io.github.forsigh.waze.extension.audioapps.radars;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.location.Location;
import android.os.SystemClock;

import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import io.github.forsigh.waze.extension.audioapps.drive.Sound;
import io.github.forsigh.waze.extension.audioapps.drive.Speedo;

/**
 * Drives Forsigh's real code, with our changes in it, past every kind of camera, and listens to the beeps;
 * then asks a pretend Blitzer.de server from every country. Run by run.sh before each release.
 */
public class Checks {
    static int failures;
    static final Map<String, Object> PREFS = new HashMap<>();

    static void check(String what, boolean ok) {
        if (!ok) failures++;
        System.out.println((ok ? "ok      " : "FAILED  ") + what);
    }

    static Field field(Class<?> c, String name) throws Exception {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    static void set(Class<?> c, String name, Object value) throws Exception {
        field(c, name).set(null, value);
    }

    static Object get(Class<?> c, String name) throws Exception {
        return field(c, name).get(null);
    }

    static int type(String letters) {
        return Arrays.asList(Radars.TYPES).indexOf(letters);
    }

    static final double LAT = 45.4, LON = 9.2, M = 1 / 111_320d;

    /** A camera this many metres north of the start. */
    static int[] cam(int north, int limit, String type, int source) {
        return new int[]{(int) Math.round((LAT + north * M) * 1e6), (int) Math.round(LON * 1e6), limit, type(type), source, -1};
    }

    @SuppressWarnings("unchecked")
    static void cameras(int[]... rows) throws Exception {
        List<int[]> radarbot = new ArrayList<>(), lufop = new ArrayList<>(), blitzer = new ArrayList<>();
        for (int[] r : rows) (r[4] == RadarExtras.BLITZER ? blitzer : r[4] == RadarExtras.LUFOP ? lufop : radarbot).add(r);
        ((Map<String, List<int[]>>) get(Radars.class, "rbRows")).put("it", radarbot);
        set(LufopImportActivity.class, "rows", lufop);
        set(BlitzerLive.class, "points", blitzer);
        Radars.rebuild();
    }

    static int[][] merged() throws Exception {
        return (int[][]) get(Radars.class, "cams");
    }

    interface Speed {
        int at(int metre);
    }

    /** Drives 3 km north, a fix a second; the metre of each beep. */
    static List<Integer> drive(boolean onRoute, int road, Speed speed) throws Exception {
        for (String n : new String[]{"announced", "last", "rawBest"}) set(Radars.class, n, null);
        Method hide = Radars.class.getDeclaredMethod("hide");
        hide.setAccessible(true);
        hide.invoke(null);
        Arrays.fill((Object[]) get(Radars.class, "TRAIL"), null);
        set(Radars.class, "background", true); // no screen here: beeps only, as with the phone in a pocket
        set(Radars.class, "countryCheckAt", Long.MAX_VALUE / 2);
        set(Speedo.class, "capLimitKmh", road);
        double[] la = new double[61], lo = new double[61];
        for (int i = 0; i < la.length; i++) {
            la[i] = LAT + i * 50 * M;
            lo[i] = LON;
        }
        set(RouteTracker.class, "route", onRoute ? new RouteTracker.Route(la, lo) : null);
        Method onFix = Radars.class.getDeclaredMethod("onFix", Location.class);
        onFix.setAccessible(true);
        List<Integer> beeps = new ArrayList<>();
        long t = System.currentTimeMillis();
        SystemClock.now += 3_600_000;
        for (double m = 0; m < 3000; m += speed.at((int) m) / 3.6) {
            Location l = new Location("gps");
            l.setLatitude(LAT + m * M);
            l.setLongitude(LON);
            l.setAccuracy(5);
            l.setBearing(0);
            l.setSpeed(speed.at((int) m) / 3.6f);
            l.setTime(t += 1000);
            l.setElapsedRealtimeNanos((SystemClock.now += 1000) * 1_000_000);
            int before = Sound.beeps;
            onFix.invoke(null, l);
            if (Sound.beeps > before) beeps.add((int) m);
        }
        return beeps;
    }

    static List<Integer> drive(boolean onRoute, int road, final int kmh) throws Exception {
        return drive(onRoute, road, m -> kmh);
    }

    /** One beep in time, then one every 3, 2 and 1 seconds until the camera at 2000 m, none after it. */
    static boolean insists(List<Integer> beeps, int kmh) {
        if (beeps.size() < 20 || beeps.get(0) < 950 || beeps.get(0) > 1100) return false;
        for (int i = 1; i < beeps.size(); i++) {
            long seconds = Math.round((beeps.get(i) - beeps.get(i - 1)) / (kmh / 3.6));
            int left = 2000 - beeps.get(i), justBefore = left + kmh / 3;
            if (seconds > every(justBefore) || seconds < every(left)) return false;
        }
        return beeps.get(beeps.size() - 1) <= 2000;
    }

    static int every(int left) {
        return left > 500 ? 3 : left > 200 ? 2 : 1;
    }

    static void alerts() throws Exception {
        String[] names = {"Radarbot", "Radarbot (precise)", "Lufop", "Blitzer.de"};
        for (boolean route : new boolean[]{true, false}) {
            for (int source = 0; source < names.length; source++) {
                List<String> bad = new ArrayList<>();
                for (String type : Radars.TYPES) {
                    if (type.equals("TT")) continue; // truck tolls: Forsigh leaves them out
                    for (int own : new int[]{50, 0}) {
                        cameras(cam(2000, own, type, source));
                        if (!insists(drive(route, own > 0 ? 0 : 50, 72), 72)) bad.add(type + own + " too fast");
                        if (drive(route, own > 0 ? 0 : 50, 48).size() != 1) bad.add(type + own + " within the limit");
                    }
                    if (drive(route, 0, 72).size() != 1) bad.add(type + " no limit known");
                }
                check("beeps, " + names[source] + ", every type, " + (route ? "on a route" : "free driving")
                        + (bad.isEmpty() ? "" : " " + bad), bad.isEmpty());
            }
        }
        cameras(cam(2000, 0, "ME", RadarExtras.LUFOP));
        List<Integer> beeps = drive(true, 50, m -> m < 1500 ? 72 : 45);
        check("slowing down stops the beeps", beeps.size() > 3 && beeps.get(beeps.size() - 1) <= 1500);
        beeps = drive(true, 50, m -> m < 1500 ? 45 : 72);
        check("speeding up near the camera starts them", beeps.size() > 5 && beeps.get(1) >= 1500 && beeps.get(1) < 1560);
        cameras(cam(1500, 0, "ME", RadarExtras.LUFOP), cam(1900, 50, "F", 1), cam(2300, 50, "FT", RadarExtras.BLITZER));
        check("three cameras, three alerts", drive(true, 50, 45).size() == 3 && drive(false, 50, 45).size() == 3);
        cameras(cam(2000, 0, "S", RadarExtras.LUFOP));
        drive(true, 50, m -> m < 1900 ? 72 : 3000);
        int[] red = RadarExtras.withLimit(cam(2000, 0, "S", RadarExtras.LUFOP));
        check("a red-light camera keeps its name with the road's limit",
                red[2] == 50 && Radars.title(red).equals(Texts.cameraTitle("S", 0)));
        PREFS.put("drv_cam_beep", false);
        check("beeps switched off in Forsigh's settings", drive(true, 50, 72).isEmpty());
        PREFS.remove("drv_cam_beep");
    }

    static void merge() throws Exception {
        int[] fixed = cam(100, 60, "F", 1);
        cameras(fixed, cam(120, 90, "F", RadarExtras.LUFOP), cam(130, 80, "FT", RadarExtras.BLITZER),
                cam(1000, 0, "ME", RadarExtras.LUFOP), cam(1020, 50, "FT", RadarExtras.BLITZER), cam(3000, 0, "ME", RadarExtras.LUFOP));
        String all = Arrays.deepToString(merged());
        check("one camera per place, Radarbot's untouched, live before a Lufop zone", merged().length == 3
                && all.contains(Arrays.toString(fixed)) && all.contains(Arrays.toString(cam(1020, 50, "FT", RadarExtras.BLITZER)))
                && all.contains(Arrays.toString(cam(3000, 0, "ME", RadarExtras.LUFOP))));

        Method learn = WazeCameras.class.getDeclaredMethod("learn", int[].class, boolean.class);
        learn.setAccessible(true);
        for (int i = 0; i < 8; i++) learn.invoke(null, new int[]{41900000 + i * 9000, 12500000, 50, 0, 1, -1}, true);
        int[] rome = {41950000, 12600000, 50, 0, 1, -1}, live = {41950000, 12600000, 50, 2, RadarExtras.BLITZER, -1};
        check("map: a live camera shows where Waze has the fixed ones", !RadarExtras.onMap(rome) && RadarExtras.onMap(live));
        check("map: live ones first, none on top of another", RadarExtras.liveFirst(Arrays.asList(rome, live)).get(0) == live
                && RadarExtras.crowded(rome, Collections.singletonList(live), 100)
                && !RadarExtras.crowded(cam(0, 0, "F", 1), Collections.singletonList(live), 100));
        check("the four sources are named", RadarExtras.name(rome).equals("Radarbot") && RadarExtras.name(live).equals("Blitzer.de")
                && RadarExtras.name(cam(0, 0, "F", RadarExtras.LUFOP)).equals("Lufop"));
    }

    // --- Lufop ---

    static byte[] zip(String... namesAndLines) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            for (int i = 0; i < namesAndLines.length; i += 2) {
                z.putNextEntry(new ZipEntry("Zones/" + namesAndLines[i]));
                z.write(namesAndLines[i + 1].getBytes("ISO-8859-1"));
            }
        }
        return out.toByteArray();
    }

    static int load(byte[] file) throws Exception {
        return LufopImportActivity.importZip(Contexts.app(), new ByteArrayInputStream(file), new TreeMap<>());
    }

    static void lufop() throws Exception {
        check("Lufop row: says what to do when empty", SourceRows.lufop().startsWith("Nothing imported"));
        int n = load(zip("FRFixeFR50.asc", "2.1, 48.1, \"a\"\n2.2, 48.2, \"b, c\"\r\nrubbish\n0,0,\"zero\"\n999,999,\"far\"\n",
                "CHMobile.asc", "6.6, 46.5, \"\u00e9\"\n", "FRFeuRouge.asc", "2.3, 48.3, \"r\"\n", "FRFixePoidsLourd80.asc", "2.4, 48.4, \"truck\"\n",
                "readme.txt", "1,1,1\n"));
        set(LufopImportActivity.class, "rows", null);
        ((Map<?, ?>) get(Radars.class, "rbRows")).clear();
        set(BlitzerLive.class, "points", Collections.emptyList());
        Radars.rebuild();
        String all = Arrays.deepToString(merged());
        check("Lufop zip: limits, kinds, no trucks, no rubbish", n == 4 && merged().length == 4
                && all.contains("[48100000, 2100000, 50, " + type("F") + ", 2, -1]")
                && all.contains("[46500000, 6600000, 0, " + type("ME") + ", 2, -1]") && all.contains(", 0, " + type("S") + ", 2"));
        check("Lufop row: counts and dates", SourceRows.lufop().startsWith("4 zones, imported "));
        byte[] good = zip("FRFixeFR50.asc", "2.1, 48.1, \"a\"\n");
        int none = load("not a zip".getBytes()), empty = load(zip("readme.txt", "hello"));
        boolean refused = false;
        try {
            load(Arrays.copyOf(zip("FRFixeFR50.asc", new String(new char[9000]).replace("\0", "2.1, 48.1, \"a\"\n")), 200));
        } catch (java.io.IOException cut) {
            refused = true;
        }
        set(LufopImportActivity.class, "rows", null);
        Radars.rebuild();
        check("Lufop: a wrong or cut file changes nothing", none == 0 && empty == 0 && refused && merged().length == 4);
        check("Lufop: a new file replaces the old one", load(good) == 1);
        LufopImportActivity.file(Contexts.app()).setLastModified(System.currentTimeMillis() - 200L * 24 * 3600_000);
        check("Lufop row: an old file is pointed out", SourceRows.lufop().startsWith("\u26a0"));
        LufopImportActivity.file(Contexts.app()).delete();

        PREFS.put("rb_ts_fr", System.currentTimeMillis());
        cameras(cam(0, 50, "F", 1), cam(500, 50, "F", 0));
        boolean fresh = SourceRows.radarbot().startsWith("2 cameras") && SourceRows.radarbot().endsWith("(FR)");
        PREFS.put("rb_ts_fr", System.currentTimeMillis() - 20L * 24 * 3600_000);
        check("Radarbot row: counts, and warns after two weeks without news", fresh && SourceRows.radarbot().startsWith("\u26a0"));
    }

    // --- Blitzer.de ---

    static final Object[][] CITIES = {
            {"CH", 46.52, 6.63}, {"LI", 47.10, 9.60}, {"DE", 52.52, 13.40}, {"FR", 47.32, 5.04}, {"IE", 53.35, -6.26},
            {"CY", 34.70, 33.02}, {"SK", 48.74, 19.15}, {"MK", 41.75, 21.40}, {"IT", 45.40, 9.20}, {"AT", 47.80, 14.50},
            {"ES", 40.40, -3.70}, {"BE", 50.60, 4.60}, {"GB", 52.50, -1.90}, {"PT", 39.60, -8.00}, {"PL", 52.20, 21.00},
            {"NL", 52.20, 5.50}, {"SE", 59.30, 15.00}, {"", 34.02, -6.84},
    };
    static int asked, answer = 200;
    static String odd;
    static String agent, referer;

    static void fix(double lat, double lon) throws Exception {
        fix(lat, lon, 20);
    }

    static void fix(double lat, double lon, float speed) throws Exception {
        Location l = new Location("gps");
        l.setLatitude(lat);
        l.setLongitude(lon);
        l.setAccuracy(5);
        l.setSpeed(speed);
        BlitzerLive.onFix(l);
        AtomicBoolean busy = (AtomicBoolean) get(BlitzerLive.class, "BUSY");
        for (int i = 0; i < 300 && busy.get(); i++) Thread.sleep(10);
        for (Thread t : Thread.getAllStackTraces().keySet()) if (t.getName().startsWith("forsigh-blitzer")) t.join(3000);
    }

    /** Drives to a town far away; true when the live cameras there show up. */
    static boolean live(Object[] city) throws Exception {
        SystemClock.now += 20 * 60_000;
        int before = asked;
        fix((double) city[1], (double) city[2]);
        int n = 0;
        for (int[] c : merged()) if (c[4] == RadarExtras.BLITZER && Math.abs(c[0] / 1e6 - (double) city[1]) < 0.2) n++;
        if (n > 0 != asked > before) check(city[0] + ": asked " + (asked - before) + " times for " + n + " cameras", false);
        return n == 2;
    }

    static void blitzer() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 18080), 0);
        server.createContext("/", x -> {
            asked++;
            agent = x.getRequestHeaders().getFirst("User-Agent");
            referer = x.getRequestHeaders().getFirst("Referer");
            String[] q = x.getRequestURI().getQuery().split("&"), b = q[2].substring(4).split(",");
            double lat = (Double.parseDouble(b[0]) + Double.parseDouble(b[2])) / 2, lon = (Double.parseDouble(b[1]) + Double.parseDouble(b[3])) / 2;
            String at = "\"lat\":\"" + lat + "\",\"lng\":" + lon;
            byte[] r = (q[1].equals("z=15") ? "{\"pois\":[{\"lat\":" + (lat + 0.01) + ",\"lng\":" + lon + ",\"type\":\"0\",\"vmax\":\"?\"}]}"
                    : "{\"pois\":[{" + at + ",\"type\":\"1\",\"vmax\":\"50\"},{" + at + ",\"type\":1000,\"vmax\":\"0\"},{" + at + ",\"type\":\"vwd\"},{}]}").getBytes();
            if (odd != null) r = odd.getBytes();
            x.sendResponseHeaders(answer, r.length);
            x.getResponseBody().write(r);
            x.close();
        });
        server.start();
        try {
            cameras();
            List<String> listed = BlitzerSettings.split(NoWarnZones.COUNTRIES);
            Object[] free = null;
            for (Object[] city : CITIES) {
                boolean paused = listed.contains(city[0]);
                if (!paused && free == null) free = city;
                check("Blitzer.de " + (paused ? "paused in " : "live in ") + (city[0].equals("") ? "Morocco" : city[0]), live(city) != paused);
            }
            if (free == null) return;
            check("same headers as the project it follows", agent.startsWith("Mozilla/5.0 (Linux; Android") && referer.startsWith("https://www.blitzer.de/"));
            live(free);
            check("status: cameras around", BlitzerLive.status().startsWith("2 "));
            int standing = asked;
            SystemClock.now += 10 * 60_000;
            fix((double) free[1], (double) free[2], 0);
            check("standing still: the server is left alone", asked == standing);
            SystemClock.now += 6 * 60_000;
            fix((double) free[1], (double) free[2], 0);
            check("standing still for long: refreshed all the same", asked > standing);
            for (String s : new String[]{"{\"cameras\":[]}", "<html>", "{\"pois\":[{\"lat\":1,\"lng\":1,\"type\":\"new\"}]}", ""}) {
                odd = s;
                SystemClock.now += 5 * 60_000;
                fix((double) free[1], (double) free[2]);
                check("an answer it cannot read (" + s + ") is said, not shown as 0 cameras",
                        merged().length == 2 && BlitzerLive.status().startsWith("No answer"));
            }
            odd = "{\"grid\":[],\"message\":\"\",\"pois\":null}";
            SystemClock.now += 5 * 60_000;
            fix((double) free[1], (double) free[2]);
            check("nothing around is not a breakdown", merged().length == 0 && BlitzerLive.status().startsWith("0 "));
            odd = null;
            SystemClock.now += 5 * 60_000;
            fix((double) free[1], (double) free[2]);
            answer = 500;
            SystemClock.now += 5 * 60_000;
            fix((double) free[1], (double) free[2]);
            check("server down: the cameras stay, and it says so", merged().length == 2 && !BlitzerLive.status().startsWith("2 "));
            SystemClock.now += 40 * 60_000;
            fix((double) free[1], (double) free[2]);
            check("server down for long: old cameras go", merged().length == 0);
            answer = 403;
            SystemClock.now += 5 * 60_000;
            fix((double) free[1], (double) free[2]);
            int before = asked;
            SystemClock.now += 30 * 60_000;
            fix((double) free[1], (double) free[2]);
            check("server says no: left alone for an hour", asked == before);
            answer = 200;
            SystemClock.now += 40 * 60_000;
            fix((double) free[1], (double) free[2]);
            check("server back: cameras back", merged().length == 2 && BlitzerLive.status().startsWith("2 "));
            if (!free[0].equals("")) {
                BlitzerLive.choose(new TreeSet<>(Collections.singletonList((String) free[0])));
                check("country added in Waze: paused", !live(free) && merged().length == 0);
                BlitzerLive.choose(new TreeSet<String>());
                check("country taken out in Waze: live again", live(free));
            }
            BlitzerLive.choose(new TreeSet<>(Collections.singletonList("ALL")));
            check("ALL: off everywhere", !live(free) && merged().length == 0);
        } finally {
            server.stop(0);
        }
    }

    public static void main(String[] args) throws Exception {
        final SharedPreferences prefs = (SharedPreferences) Proxy.newProxyInstance(Checks.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (p, m, a) -> m.getName().equals("getAll") ? PREFS : PREFS.getOrDefault(a[0], a.length > 1 ? a[1] : null));
        final File files = Files.createTempDirectory("checks").toFile();
        PREFS.put("radars_on", true);
        android.app.AppGlobals.app = new ContextWrapper(null) {
            @Override
            public SharedPreferences getSharedPreferences(String name, int mode) {
                return prefs;
            }

            @Override
            public File getDir(String name, int mode) {
                return files;
            }

            @Override
            public Context getApplicationContext() {
                return this;
            }
        };
        Locale.setDefault(Locale.ENGLISH);
        lufop();
        merge();
        alerts();
        blitzer();
        System.out.println(failures == 0 ? "ALL GOOD" : failures + " FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }
}
