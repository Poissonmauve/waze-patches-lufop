package io.github.forsigh.waze.extension.audioapps.drive;

/** Counts the beeps instead of playing them. */
public final class Sound {
    public static final String CAMERA = "camera";
    public static int beeps;

    public static void tone(String category, int type, int ms) {
        beeps++;
    }
}
