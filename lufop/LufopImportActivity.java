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
     * The one hook in Forsigh's code: Radars.rebuild() calls this with its per-country Radarbot rows,
     * and the Lufop points join them as one more "country", merged and de-duplicated like the others.
     */
    public static void addTo(Map<String, List<int[]>> rb) {
        List<int[]> r = rows();
        if (!r.isEmpty()) rb.put("lufop", r);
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
                                Integer.parseInt(p[2]), Integer.parseInt(p[3]), 1, -1});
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
