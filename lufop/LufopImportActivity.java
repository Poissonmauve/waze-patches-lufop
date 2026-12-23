package io.github.forsigh.waze.extension.audioapps.radars;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Imports a Lufop "Zones de danger EU ASC" zip: open the zip with Waze (or share it to Waze) and its
 * points are added to the speed-camera map and alerts, next to Radarbot's.
 *
 * Every .asc file in the zip is one category of one country, named like FRFixeFR50.asc
 * (country, category, limit); each line is {@code lon, lat, "label"}.
 *
 * The points are kept as lufop.txt, one "lat6;lon6;limit;type" line each, in a folder of their own
 * (app_forsigh_lufop): Waze empties its files folder when its version changes, so a Waze or patch
 * update keeps the import. The next import replaces it.
 */
public final class LufopImportActivity extends Activity {
    private static final String TAG = "ForsighLufop";
    static final String CACHE = "lufop.txt";

    /** The imported points, read once from lufop.txt; null until read. */
    private static List<int[]> rows;

    /**
     * The one hook in Forsigh's code: Radars.rebuild() calls this with a copy of its per-country
     * Radarbot rows, and the Lufop points join them as one more "country". A Lufop point next to a
     * Radarbot one is left out here, so rebuild()'s merge never changes a Radarbot camera's type,
     * limit or position: Lufop only adds the cameras Radarbot does not have.
     */
    public static void addTo(Map<String, List<int[]>> rb) {
        List<int[]> extra = notIn(rows(), rb.values());
        if (!extra.isEmpty()) rb.put("lufop", extra);
        Log.i(TAG, "lufop: " + extra.size() + " points added, Radarbot rows untouched");
    }

    /** Whether there is anything to show before (or without) Radarbot's own data. */
    public static boolean hasPoints() {
        return !rows().isEmpty();
    }

    /** Rebuild() merges two points up to 40 m apart; a little more, so none of ours is ever merged. */
    private static final double NEAR_M = 45;
    /** Grid cell in microdegrees of latitude (about 111 m). */
    private static final int CELL = 1000;

    /** The points of {@code mine} farther than {@link #NEAR_M} from every one of {@code theirs}. Pure. */
    static List<int[]> notIn(List<int[]> mine, Collection<List<int[]>> theirs) {
        if (mine.isEmpty()) return mine;
        HashMap<Long, List<int[]>> grid = new HashMap<>();
        for (List<int[]> rows : theirs) {
            for (int[] r : rows) {
                long k = cell(Math.floorDiv(r[0], CELL), Math.floorDiv(r[1], CELL));
                List<int[]> l = grid.get(k);
                if (l == null) grid.put(k, l = new ArrayList<>(2));
                l.add(r);
            }
        }
        List<int[]> out = new ArrayList<>();
        for (int[] m : mine) {
            if (!near(m, grid)) out.add(m);
        }
        return out;
    }

    private static boolean near(int[] m, HashMap<Long, List<int[]>> grid) {
        double cos = Math.max(0.05, Math.cos(Math.toRadians(m[0] / 1e6)));
        int reach = (int) Math.ceil(NEAR_M / (CELL * 0.11132 * cos)); // cells to look at, east and west
        int y = Math.floorDiv(m[0], CELL), x = Math.floorDiv(m[1], CELL);
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -reach; dx <= reach; dx++) {
                List<int[]> l = grid.get(cell(y + dy, x + dx));
                if (l == null) continue;
                for (int[] r : l) {
                    double north = (r[0] - m[0]) * 0.11132, east = (r[1] - m[1]) * 0.11132 * cos;
                    if (north * north + east * east <= NEAR_M * NEAR_M) return true;
                }
            }
        }
        return false;
    }

    /** Field 4 of our rows: where they come from. Radarbot's are 0 or 1 (how precise the position is). */
    static final int LUFOP = 2, BLITZER = 3;

    /** The source line of a tapped sign; {@code radarbot} is Forsigh's own, "Radarbot · ...". */
    static String source(int[] cam, String radarbot) {
        String name = cam[4] == LUFOP ? "Lufop" : cam[4] == BLITZER ? "Blitzer.de" : "Radarbot";
        return radarbot.replace("Radarbot", name);
    }

    /** The live cameras before the others, so a Lufop zone never takes the place of one on the map. Pure. */
    static List<int[]> liveFirst(List<int[]> cams) {
        List<int[]> out = new ArrayList<>();
        for (int[] c : cams) if (c[4] == BLITZER) out.add(c);
        for (int[] c : cams) if (c[4] != BLITZER) out.add(c);
        return out;
    }

    /** True when a sign already on the map is closer to {@code cam} than {@code metres}. Pure. */
    static boolean crowded(int[] cam, List<int[]> shown, double metres) {
        double cos = Math.cos(Math.toRadians(cam[0] / 1e6));
        for (int[] s : shown) {
            double north = (s[0] - cam[0]) * 0.11132, east = (s[1] - cam[1]) * 0.11132 * cos;
            if (north * north + east * east < metres * metres) return true;
        }
        return false;
    }

    private static long cell(int y, int x) {
        return ((long) y << 32) ^ (x & 0xffffffffL);
    }

    private static synchronized List<int[]> rows() {
        if (rows != null) return rows;
        List<int[]> out = new ArrayList<>();
        try {
            Context app = (Context) Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication").invoke(null);
            File f = file(app);
            if (f.length() > 0) {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(
                        new java.io.FileInputStream(f), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        String[] p = line.split(";");
                        if (p.length < 4) continue;
                        out.add(new int[] {Integer.parseInt(p[0]), Integer.parseInt(p[1]),
                                Integer.parseInt(p[2]), Integer.parseInt(p[3]), LUFOP, -1});
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "lufop.txt unreadable", t);
        }
        rows = out;
        return out;
    }

    /** After an import: drop the cached points and have Radars redraw (rebuild() reads them again). */
    private static void reload() {
        synchronized (LufopImportActivity.class) {
            rows = null;
        }
        try {
            java.lang.reflect.Method m = Radars.class.getDeclaredMethod("rebuild");
            m.setAccessible(true);
            m.invoke(null);
        } catch (Throwable t) {
            Log.w(TAG, "redraw failed, shown at next start", t);
        }
    }

    /** Where the imported points live; outside the files folder Waze clears on updates. */
    static File file(Context context) {
        return new File(context.getDir("forsigh_lufop", Context.MODE_PRIVATE), CACHE);
    }
    private static final int MAX_POINTS = 500_000;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final Uri uri = uriOf(getIntent());
        final Context app = getApplicationContext();
        if (uri == null) {
            toast(app, "Lufop : aucun fichier reçu");
            finish();
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                String message;
                try {
                    TreeMap<String, Integer> perCountry = new TreeMap<>();
                    int n = importZip(app, uri, perCountry);
                    message = n == 0
                            ? "Lufop : aucun radar trouvé dans ce fichier (zip ASC attendu)"
                            : "Lufop : " + n + " radars ajoutés " + perCountry.keySet();
                    if (n > 0) reload();
                } catch (Throwable t) {
                    Log.w(TAG, "import failed", t);
                    message = "Lufop : import impossible (" + t.getClass().getSimpleName() + ")";
                }
                toast(app, message);
            }
        }, "LufopImport").start();
        finish();
    }

    private static Uri uriOf(Intent intent) {
        if (intent == null) return null;
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            Object extra = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            return extra instanceof Uri ? (Uri) extra : null;
        }
        return intent.getData();
    }

    private static void toast(final Context context, final String text) {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(context, text, Toast.LENGTH_LONG).show();
            }
        });
    }

    /** Reads the zip, writes lufop.txt, returns the number of points kept. */
    static int importZip(Context context, Uri uri, TreeMap<String, Integer> perCountry) throws Exception {
        File out = file(context);
        File tmp = new File(out.getPath() + ".tmp");
        int kept = 0;
        try (InputStream raw = context.getContentResolver().openInputStream(uri);
             ZipInputStream zip = new ZipInputStream(raw);
             Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null && kept < MAX_POINTS) {
                if (e.isDirectory()) continue;
                String name = e.getName();
                name = name.substring(name.lastIndexOf('/') + 1);
                if (!name.toLowerCase(Locale.ROOT).endsWith(".asc") || name.length() < 7) continue;
                String cc = name.substring(0, 2).toUpperCase(Locale.ROOT);
                String base = name.substring(2, name.length() - 4);
                int type = typeOf(base);
                if (type == SKIP) continue;
                int limit = limitOf(base);
                // not closed: closing the reader would close the zip stream
                BufferedReader r = new BufferedReader(new InputStreamReader(zip, StandardCharsets.ISO_8859_1));
                String line;
                while ((line = r.readLine()) != null && kept < MAX_POINTS) {
                    String[] f = line.split(",", 3);
                    if (f.length < 2) continue;
                    try {
                        double lon = Double.parseDouble(f[0].trim());
                        double lat = Double.parseDouble(f[1].trim());
                        if (lat < -90 || lat > 90 || lon < -180 || lon > 180 || (lat == 0 && lon == 0)) continue;
                        w.write(Math.round(lat * 1e6) + ";" + Math.round(lon * 1e6) + ";" + limit + ";" + type + "\n");
                        kept++;
                        Integer c = perCountry.get(cc);
                        perCountry.put(cc, c == null ? 1 : c + 1);
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        if (kept == 0) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return 0;
        }
        //noinspection ResultOfMethodCallIgnored
        out.delete();
        if (!tmp.renameTo(out)) throw new java.io.IOException("rename failed");
        Log.i(TAG, "imported " + kept + " " + perCountry);
        return kept;
    }

    private static final int SKIP = -2;

    /** Lufop category (file name without the country) to a Radarbot type index; SKIP for trucks only. */
    private static int typeOf(String base) {
        String b = base.toLowerCase(Locale.ROOT);
        String t;
        if (b.contains("poidlourd") || b.contains("poidslourd")) return SKIP;
        else if (b.contains("feurouge")) t = "S";
        else if (b.contains("troncon")) t = "SC";
        else if (b.contains("tunnel")) t = "U";
        else if (b.contains("passageniveau")) t = "PN";
        else if (b.contains("mobile")) t = "ME";
        else if (b.contains("chantier") || b.contains("temporaire")) t = "FT";
        else t = "F";
        for (int i = 0; i < Radars.TYPES.length; i++) {
            if (Radars.TYPES[i].equals(t)) return i;
        }
        return -1;
    }

    /** Trailing digits of the category name: FixeFR50 -> 50; 0 when absent or not a speed. */
    private static int limitOf(String base) {
        int end = base.length(), start = end;
        while (start > 0 && Character.isDigit(base.charAt(start - 1))) start--;
        if (start == end || end - start > 3) return 0;
        int v = Integer.parseInt(base.substring(start, end));
        return v >= 5 && v <= 200 ? v : 0;
    }
}
