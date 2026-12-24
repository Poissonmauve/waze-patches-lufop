package org.ungoogled.ui;

import android.os.SystemClock;

/**
 * The alerts of our Waze: one beep when a camera gets near, then, over the limit, a beep every 3 seconds, every 2
 * from 500 m, every second from 200 m, until the driver slows down or has passed it.
 */
final class OverLimit {
    private static final long ROAD_MS = 60_000L;
    private static long beepAt, roadAt;
    private static int road;
    /** When the camera of an alert without a route was last seen in front: that alert lives on from there. */
    static volatile long aheadAt;
    /** Beeps asked for since the start: the tests count them, the sounds themselves play later, one after the other. */
    static int beeps;

    private OverLimit() {
    }

    /** From the navigation speedometer: the road's limit, for a camera that has none of its own. */
    static void road(int limit, boolean kmh) {
        road = limit <= 0 ? 0 : kmh ? limit : (int) Math.round(limit * 1.60934);
        roadAt = SystemClock.elapsedRealtime();
    }

    /** The first beep has just sounded: the next one waits its turn. */
    static void started() {
        beeps++;
        beepAt = SystemClock.elapsedRealtime();
    }

    /** On each position while a camera is ahead. {@code loud}: without a route, navigation's mute does not count. */
    static void tick(MobileSpeedCameras.MobileCamera cam, double metres, float speedMs, boolean loud) {
        long now = SystemClock.elapsedRealtime();
        int limit = cam.speedLimitKmh > 0 ? cam.speedLimitKmh : now - roadAt < ROAD_MS ? road : 0;
        if (limit <= 0 || metres <= 0 || Math.round(speedMs * 3.6f) <= limit || now - beepAt < every(metres)) return;
        beepAt = now;
        beeps++;
        int sound = MobileSpeedCameras.MOBILE_SOUND;
        if (sound == Chime.SOUND_VOICE_BLITZER) Chime.camera(); // a word every second would be unbearable
        else Chime.mobileCamera(loud);
    }

    /** Without a route: only a camera still in front. */
    static void tickAhead(MobileSpeedCameras.MobileCamera cam, double metres, float speedMs,
                          double lat, double lng, float heading) {
        if (!Float.isNaN(heading) && MobileSpeedCameras.angleDiff(
                MobileSpeedCameras.bearingDeg(lat, lng, cam.lat, cam.lng), heading) > 90) return;
        aheadAt = SystemClock.elapsedRealtime();
        AlertCard.ahead(cam, metres);
        tick(cam, metres, speedMs, true);
    }

    /** Positions come about every second, so a little less than the round number. */
    static long every(double metres) {
        return metres > 500 ? 2900 : metres > 200 ? 1900 : 900;
    }
}
