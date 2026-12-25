package com.samgoba.audiocompressor;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;

import java.io.File;
import java.io.IOException;

/**
 * The Android-facing side of compressing one file: read the source's format, then hand the
 * decode/encode loop to {@link Pipeline}. Nothing leaves the phone.
 */
final class Compressor {
    private Compressor() {}

    static final String OUT_EXT = ".m4a";
    static final String OUT_FILE_MIME = "audio/mp4";

    static class Info {
        String srcMime;
        int srcRate;
        int srcChannels;
        int srcBitrate;
        long durationUs;
        boolean lossless;
    }

    /** Reads the audio track's format without decoding anything. */
    static Info probe(Context c, Uri uri) throws IOException {
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(c, uri, null);
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m == null || !m.startsWith("audio/")) continue;
                Info inf = new Info();
                inf.srcMime = m;
                if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) inf.srcRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) inf.srcChannels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                if (f.containsKey(MediaFormat.KEY_BIT_RATE)) inf.srcBitrate = f.getInteger(MediaFormat.KEY_BIT_RATE);
                if (f.containsKey(MediaFormat.KEY_DURATION)) inf.durationUs = f.getLong(MediaFormat.KEY_DURATION);
                inf.lossless = Sx.lossless(m);
                return inf;
            }
            throw new IOException("no-audio-track");
        } finally {
            try { ex.release(); } catch (Throwable ignored) {}
        }
    }

    /** Fills in whatever the container did not state, so the plan line can be honest. */
    static void fill(Context c, Uri uri, Info inf) {
        if (inf.durationUs > 0 && inf.srcBitrate > 0 && inf.srcRate > 0) return;
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(c, uri);
            if (inf.durationUs <= 0) {
                String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (d != null) inf.durationUs = Long.parseLong(d) * 1000L;
            }
            if (inf.srcBitrate <= 0) {
                String b = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE);
                if (b != null) inf.srcBitrate = Integer.parseInt(b);
            }
            if (inf.srcRate <= 0) {
                String s = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE);
                if (s != null) inf.srcRate = Integer.parseInt(s);
            }
        } catch (Throwable ignored) {
        } finally {
            try { r.release(); } catch (Throwable ignored) {}
        }
        if (inf.srcBitrate <= 0 && inf.durationUs > 0) {
            long size = Sx.sizeOf(c, uri);
            if (size > 0) inf.srcBitrate = (int) (size * 8.0 / (inf.durationUs / 1000000.0));
        }
    }

    /** Compresses one file to AAC at {@code bitrate} and returns the size of the result. */
    static long encode(final Context c, final Uri uri, File out, int bitrate, Pipeline.Watch w) throws Exception {
        return Pipeline.encode(new Pipeline.Source() {
            @Override public MediaExtractor open() throws IOException {
                MediaExtractor ex = new MediaExtractor();
                ex.setDataSource(c, uri, null);
                return ex;
            }
        }, out, bitrate, w);
    }
}
