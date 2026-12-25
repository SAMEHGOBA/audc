package com.samgoba.audiocompressor;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * The decode -> encode -> mux loop, and nothing else.
 *
 * It deliberately knows nothing about Android's Context or Uri: it takes a way to open a
 * MediaExtractor and writes a file. That keeps the tricky part (buffer flow, end of stream,
 * the muxer handshake) in one place that can be exercised on its own.
 */
final class Pipeline {
    private Pipeline() {}

    static final String OUT_MIME = "audio/mp4a-latm";

    interface Watch {
        boolean cancelled();
        void progress(int pct);
    }

    /** Opens a fresh extractor positioned at the start of the source. */
    interface Source {
        MediaExtractor open() throws IOException;
    }

    /** The decoder says it will produce a different rate than the container claimed (HE-AAC does this). */
    static class RateMismatch extends Exception {
        final int rate, channels;
        RateMismatch(int r, int c) { super("rate " + r + " ch " + c); rate = r; channels = c; }
    }

    static class Cancelled extends Exception {}

    /**
     * Decodes the source, re-encodes it to AAC at {@code bitrate} and writes it to {@code out}.
     * Returns the size of the written file.
     */
    static long encode(Source src, File out, int bitrate, Watch w) throws Exception {
        MediaExtractor ex = src.open();
        try {
            return encodeOnce(ex, out, bitrate, 0, 0, w);
        } catch (RateMismatch m) {
            // Do it once more configured for what the decoder really produces, rather than
            // shipping audio that plays at the wrong speed.
            try { if (out.exists()) out.delete(); } catch (Throwable ignored) {}
            close(ex);
            MediaExtractor ex2 = src.open();
            try {
                return encodeOnce(ex2, out, bitrate, m.rate, m.channels, w);
            } finally {
                close(ex2);
            }
        } finally {
            close(ex);
        }
    }

    private static void close(MediaExtractor ex) {
        try { ex.release(); } catch (Throwable ignored) {}
    }

    private static long encodeOnce(MediaExtractor ex, File out, int bitrate,
                                   int forceRate, int forceChannels, Watch w) throws Exception {
        MediaCodec dec = null, enc = null;
        MediaMuxer mux = null;
        Sink sink = null;
        try {
            int track = -1;
            MediaFormat inFmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) { track = i; inFmt = f; break; }
            }
            if (track < 0 || inFmt == null) throw new IOException("no-audio-track");
            ex.selectTrack(track);

            String inMime = inFmt.getString(MediaFormat.KEY_MIME);
            int rate = forceRate > 0 ? forceRate
                    : (inFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100);
            int ch = forceChannels > 0 ? forceChannels
                    : (inFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2);
            long durUs = inFmt.containsKey(MediaFormat.KEY_DURATION) ? inFmt.getLong(MediaFormat.KEY_DURATION) : 0;

            dec = MediaCodec.createDecoderByType(inMime);
            dec.configure(inFmt, null, null, 0);
            dec.start();

            if (forceRate == 0) {
                // Ask the decoder what it will actually output before configuring the encoder.
                try {
                    MediaFormat df = dec.getOutputFormat();
                    if (df != null) {
                        if (df.containsKey(MediaFormat.KEY_SAMPLE_RATE)) rate = df.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                        if (df.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = df.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    }
                } catch (Throwable ignored) {}
            }
            if (rate <= 0) rate = 44100;
            if (ch <= 0) ch = 2;
            if (ch > 2) throw new IOException("too-many-channels:" + ch);

            MediaFormat ef = MediaFormat.createAudioFormat(OUT_MIME, rate, ch);
            ef.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            ef.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
            ef.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024);
            enc = MediaCodec.createEncoderByType(OUT_MIME);
            enc.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            enc.start();

            mux = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            sink = new Sink(mux);

            final int encRate = rate, encCh = ch;
            final long totalUs = durUs;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inDone = false, decDone = false;
            int guard = 0;

            while (!sink.done) {
                if (w != null && w.cancelled()) throw new Cancelled();
                if (++guard > 4000000) throw new IOException("stalled");

                // 1) push the next sample into the decoder
                if (!inDone) {
                    int i = dec.dequeueInputBuffer(10000);
                    if (i >= 0) {
                        ByteBuffer b = dec.getInputBuffer(i);
                        int n = b == null ? -1 : ex.readSampleData(b, 0);
                        if (n < 0) {
                            dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            long pts = ex.getSampleTime();
                            dec.queueInputBuffer(i, 0, n, pts, 0);
                            ex.advance();
                            if (w != null && totalUs > 0) {
                                w.progress((int) Math.max(0, Math.min(99, pts * 100 / totalUs)));
                            }
                        }
                    }
                }

                // 2) take decoded PCM and hand it to the encoder
                if (!decDone) {
                    int o = dec.dequeueOutputBuffer(info, 10000);
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (forceRate == 0) {
                            MediaFormat df = dec.getOutputFormat();
                            int r2 = df.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? df.getInteger(MediaFormat.KEY_SAMPLE_RATE) : encRate;
                            int c2 = df.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? df.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : encCh;
                            if (r2 != encRate || c2 != encCh) throw new RateMismatch(r2, c2);
                        }
                    } else if (o >= 0) {
                        ByteBuffer db = dec.getOutputBuffer(o);
                        boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                        byte[] pcm = null;
                        if (db != null && info.size > 0) {
                            db.position(info.offset);
                            db.limit(info.offset + info.size);
                            pcm = new byte[info.size];
                            db.get(pcm);
                        }
                        long pts = info.presentationTimeUs;
                        dec.releaseOutputBuffer(o, false);
                        if (pcm != null || eos) {
                            // A decoder buffer can be bigger than the encoder's input buffer, so the
                            // PCM is handed over in pieces that fit, keeping the timestamps honest.
                            final int total = pcm == null ? 0 : pcm.length;
                            final int bytesPerUs = Math.max(1, encRate * encCh * 2);
                            int offset = 0;
                            boolean queued = false;
                            while (!queued) {
                                if (w != null && w.cancelled()) throw new Cancelled();
                                int ei = enc.dequeueInputBuffer(10000);
                                if (ei >= 0) {
                                    ByteBuffer eb = enc.getInputBuffer(ei);
                                    if (eb == null) throw new IOException("no-encoder-buffer");
                                    int cap = Math.max(1, eb.capacity());
                                    int n = Math.min(cap, total - offset);
                                    eb.clear();
                                    if (n > 0) eb.put(pcm, offset, n);
                                    long chunkPts = pts + (long) (offset * 1000000.0 / bytesPerUs);
                                    boolean last = offset + n >= total;
                                    enc.queueInputBuffer(ei, 0, n, chunkPts,
                                            (eos && last) ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                                    offset += n;
                                    if (last) queued = true;
                                } else {
                                    sink.drain(enc, 0);
                                }
                            }
                        }
                        if (eos) decDone = true;
                    }
                }

                // 3) collect encoded AAC
                sink.drain(enc, decDone ? 10000 : 0);
            }

            if (!sink.started) throw new IOException("no-output");
            return out.length();
        } finally {
            if (sink != null && sink.started) { try { mux.stop(); } catch (Throwable ignored) {} }
            if (mux != null) { try { mux.release(); } catch (Throwable ignored) {} }
            if (enc != null) { try { enc.stop(); } catch (Throwable ignored) {} try { enc.release(); } catch (Throwable ignored) {} }
            if (dec != null) { try { dec.stop(); } catch (Throwable ignored) {} try { dec.release(); } catch (Throwable ignored) {} }
        }
    }

    /** Muxer plus the little bit of state that goes with it. */
    private static final class Sink {
        final MediaMuxer mux;
        int track = -1;
        boolean started, done;

        Sink(MediaMuxer m) { mux = m; }

        void drain(MediaCodec enc, int timeoutUs) {
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            while (true) {
                int o = enc.dequeueOutputBuffer(bi, timeoutUs);
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!started) {
                        track = mux.addTrack(enc.getOutputFormat());
                        mux.start();
                        started = true;
                    }
                    continue;
                }
                if (o < 0) return;
                if ((bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) bi.size = 0;
                if (bi.size > 0 && started) {
                    ByteBuffer b = enc.getOutputBuffer(o);
                    if (b != null) {
                        b.position(bi.offset);
                        b.limit(bi.offset + bi.size);
                        mux.writeSampleData(track, b, bi);
                    }
                }
                if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) done = true;
                enc.releaseOutputBuffer(o, false);
                if (done) return;
                timeoutUs = 0;
            }
        }
    }
}
