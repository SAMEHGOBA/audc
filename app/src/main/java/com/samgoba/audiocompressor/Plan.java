package com.samgoba.audiocompressor;

/**
 * The bitrate maths, in one place and with no Android imports, so it can be checked on its own.
 *
 * The whole point of this app is the trade Sam asked for: keep the sound as good as it can be
 * while the file gets smaller. So every number here is expressed in bits per second and shown
 * to him before anything is compressed - nothing is picked silently.
 */
public final class Plan {
    private Plan() {}

    /** The four choices on the main screen. */
    public static final int MODE_MAX = 0;
    public static final int MODE_BALANCED = 1;
    public static final int MODE_SMALL = 2;
    public static final int MODE_TARGET = 3;

    /** AAC-LC bitrate for a mode. Numbers are for stereo; mono gets less because it needs less. */
    public static int baseBitrate(int mode, int channels) {
        int stereo;
        switch (mode) {
            case MODE_MAX: stereo = 256000; break;
            case MODE_SMALL: stereo = 96000; break;
            case MODE_BALANCED:
            default: stereo = 160000; break;
        }
        if (channels <= 1) return Math.max(32000, Math.round(stereo * 0.6f));
        return stereo;
    }

    /** Target-size mode: the bitrate that lands the file near wantedBytes. */
    public static int targetBitrate(long durationUs, long wantedBytes, int channels) {
        double sec = Math.max(1.0, durationUs / 1000000.0);
        long br = (long) (wantedBytes * 8.0 / sec);
        int floor = channels <= 1 ? 24000 : 48000;
        int cap = channels <= 1 ? 192000 : 320000;
        if (br < floor) br = floor;
        if (br > cap) br = cap;
        return (int) br;
    }

    /**
     * Never encode above the source bitrate. Going higher would make the file bigger and add no
     * detail that is not already there, so the app caps it and says so.
     */
    public static int clampToSource(int wanted, int sourceBitrate) {
        if (sourceBitrate > 0 && wanted > sourceBitrate) return sourceBitrate;
        return wanted;
    }

    public static long estimateBytes(int bitrate, long durationUs) {
        double sec = Math.max(0.0, durationUs / 1000000.0);
        return (long) (bitrate * sec / 8.0);
    }

    /** How much smaller the result is, as a whole percent. Negative means it grew. */
    public static int savedPercent(long before, long after) {
        if (before <= 0) return 0;
        return (int) Math.round(100.0 * (before - after) / before);
    }
}
