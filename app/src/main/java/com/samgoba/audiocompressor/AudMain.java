package com.samgoba.audiocompressor;

import android.app.Activity;
import android.content.Intent;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class AudMain extends Activity {
    private static final int REQ = 5;

    private final List<Uri> items = new ArrayList<>();
    private final List<Done> done = new ArrayList<>();

    private int mode = Plan.MODE_MAX;
    private int target = 0;              // 0 half, 1 quarter
    private String customMb = "";
    private boolean running = false;
    private int cur = 0;
    private volatile boolean cancel = false;
    private volatile int pct = 0;
    private long totalIn, totalOut;
    private int okCount, keptCount, failCount;
    private String status = "";
    private String stamp;

    private final Handler h = new Handler(Looper.getMainLooper());
    private TextView txtStatus;
    private ProgressBar bar;
    private EditText edMb;

    private MediaPlayer mp;
    private String playing = "";

    private String updState = "", updVer = "";
    private long updSize = 0;
    private final Updater.Listener updL = (state, version, size) -> {
        updState = state;
        updVer = version;
        updSize = size;
        if (!running) build();
    };

    /** One finished file, kept so the result can be shown and listened to. */
    static class Done {
        String name;
        long in, out;
        Uri src, saved;
        int br;
        boolean kept;
        String err;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Updater.listener = updL;
        build();
        handleShare(getIntent());
        Updater.restorePending(this);
        Updater.check(this, false);
    }

    @Override protected void onResume() {
        super.onResume();
        Updater.onResume(this);
        if (!running && !Sx.stamp(this).equals(stamp)) build();
    }

    @Override protected void onDestroy() {
        stopPlay();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ UI

    private void build() {
        stamp = Sx.stamp(this);
        Sx.Page p = new Sx.Page(this, Sx.t(this, "ضاغط الصوت", "Audio Compressor"), true, !isTaskRoot());
        LinearLayout body = p.body;

        Sx.add(body, Sx.header(this, Sx.t(this, "١) اختار الأغاني", "1) Choose songs")));
        Sx.add(body, Sx.button(this, Sx.t(this, "اختار ملف أو أكتر", "Pick one or more files"), false, v -> pick()));
        TextView c = Sx.note(this, items.isEmpty()
                ? Sx.t(this, "لسه مفيش ملف مختار", "No file selected yet")
                : Sx.t(this, "المختار: ", "Selected: ") + items.size()
                + (items.size() == 1 ? "\n" + Sx.displayName(this, items.get(0)) : ""));
        c.setPadding(0, Sx.dp(this, 8), 0, 0);
        Sx.add(body, c);

        Sx.add(body, Sx.header(this, Sx.t(this, "٢) الجودة والحجم", "2) Quality and size")));
        Sx.add(body, Sx.choices(this, new String[]{
                Sx.t(this, "أعلى جودة: 256 kbps — الفرق عن الأصل مش مسموع، والتوفير أقل",
                        "Highest: 256 kbps - the difference is inaudible, smallest saving"),
                Sx.t(this, "متوازن: 160 kbps — جودة عالية وحجم أقل بكتير",
                        "Balanced: 160 kbps - high quality, much smaller"),
                Sx.t(this, "أصغر حجم: 96 kbps — للاستماع العادي والسماعات الصغيرة",
                        "Smallest: 96 kbps - everyday listening, small speakers"),
                Sx.t(this, "حجم مستهدف: انت اللي تحدد الحجم",
                        "Target size: you decide the size")},
                mode, i -> { mode = i; build(); }));
        Sx.add(body, Sx.note(this, Sx.t(this,
                "الأرقام دي للاستريو. لو الملف أحادي، البت ريت بيتقل لوحده لأن الأذن مش محتاجة نفس المساحة.",
                "Those numbers are for stereo. A mono file gets a lower bitrate on its own, because it needs less.")));

        if (mode == Plan.MODE_TARGET) {
            Sx.add(body, Sx.header(this, Sx.t(this, "الحجم المستهدف", "Target size")));
            Sx.add(body, Sx.choices(this, new String[]{
                    Sx.t(this, "متوسط: حوالي نص حجم الأصل (50%)", "Medium: about half the original (50%)"),
                    Sx.t(this, "صغير: حوالي ربع حجم الأصل (25%)", "Small: about a quarter of the original (25%)")},
                    target, i -> { target = i; build(); }));
            edMb = new EditText(this);
            edMb.setHint(Sx.t(this, "أو اكتب حجم بالميجا لكل ملف (اختياري)", "Or type a size in MB per file (optional)"));
            edMb.setHintTextColor(Sx.sub(this));
            edMb.setTextColor(Sx.fg(this));
            edMb.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            edMb.setText(customMb);
            Sx.add(body, edMb);
        }

        Sx.add(body, Sx.header(this, Sx.t(this, "٣) إيه اللي هيحصل للملف", "3) What happens to the file")));
        Sx.add(body, Sx.note(this, planNote()));

        Sx.add(body, Sx.header(this, Sx.t(this, "٤) ابدأ", "4) Start")));
        Sx.add(body, Sx.button(this, Sx.t(this, "ابدأ الضغط", "Start compressing"), true, v -> start()));
        Sx.add(body, Sx.button(this, Sx.t(this, "إيقاف", "Stop"), false, v -> stop()));
        bar = Sx.progress(this);
        ((LinearLayout.LayoutParams) bar.getLayoutParams()).topMargin = Sx.dp(this, 14);
        bar.setProgress(pct);
        Sx.add(body, bar);
        txtStatus = Sx.text(this, status, 14, false);
        txtStatus.setPadding(0, Sx.dp(this, 8), 0, 0);
        Sx.add(body, txtStatus);
        Sx.add(body, Sx.note(this, Sx.t(this,
                "الناتج بيتحفظ في: Music/AudioCompressor . الأصل مبيتمسحش. سيب الشاشة شغالة أثناء الضغط. الحجم النهائي تقريبي وبيتعرض بعد كل ملف.",
                "Output goes to: Music/AudioCompressor . Originals are kept. Keep the screen on while compressing. The final size is approximate and shown after each file.")));

        if (!done.isEmpty()) {
            Sx.add(body, Sx.header(this, Sx.t(this, "٥) النتايج", "5) Results")));
            for (int i = 0; i < done.size(); i++) addResult(body, i, done.get(i));
        }

        Sx.add(body, Sx.header(this, Sx.t(this, "التحديث", "Update")));
        Sx.add(body, Sx.note(this, updText()));
        final String st = updState;
        Sx.add(body, Sx.button(this,
                "new".equals(st) ? Sx.t(this, "نزّل وثبّت " + updVer, "Download and install " + updVer)
                        : Sx.t(this, "اتأكد من التحديث", "Check for updates"), false, v -> {
                    if ("new".equals(updState)) Updater.install(this);
                    else if ("downloading".equals(updState) || "busy".equals(updState)) return;
                    else Updater.check(this, true);
                }));
    }

    private void addResult(LinearLayout body, int index, Done d) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Sx.dp(this, 10), 0, Sx.dp(this, 6));

        TextView title = Sx.text(this, d.name, 15, true);
        box.addView(title);

        String line;
        if (d.err != null) {
            line = Sx.t(this, "فشل: ", "Failed: ") + d.err;
        } else if (d.kept) {
            line = Sx.t(this, "اتساب زي ما هو (مفيش توفير): ", "Left as it is (no saving): ") + Sx.mb(d.in);
        } else {
            line = Sx.t(this, "قبل: ", "Before: ") + Sx.mb(d.in)
                    + Sx.t(this, "  بعد: ", "  After: ") + Sx.mb(d.out)
                    + Sx.t(this, "  توفير: ", "  Saved: ") + Plan.savedPercent(d.in, d.out) + "%"
                    + " · " + d.br / 1000 + " kbps";
        }
        TextView sub = Sx.note(this, line);
        sub.setPadding(0, Sx.dp(this, 2), 0, Sx.dp(this, 4));
        box.addView(sub);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        if (d.src != null) {
            final String key = "s" + index;
            row.addView(Sx.small(this, key.equals(playing) ? "⏸" : Sx.t(this, "▶︎ الأصل", "▶︎ Original"),
                    v -> toggle(key, d.src)));
        }
        if (d.saved != null) {
            final String key = "r" + index;
            row.addView(Sx.small(this, key.equals(playing) ? "⏸" : Sx.t(this, "▶︎ الناتج", "▶︎ Result"),
                    v -> toggle(key, d.saved)));
        }
        if (row.getChildCount() > 0) box.addView(row);

        Sx.add(body, box);
    }

    private String updText() {
        String ver = verName();
        switch (updState) {
            case "new":
                return Sx.t(this, "فيه إصدار أحدث: " + updVer + (updSize > 0 ? " (" + Sx.mb(updSize) + ")" : ""),
                        "A newer version is available: " + updVer + (updSize > 0 ? " (" + Sx.mb(updSize) + ")" : ""));
            case "downloading": return Sx.t(this, "بينزّل التحديث…", "Downloading the update…");
            case "ready": return Sx.t(this, "نزّل. كمّل التثبيت من الشاشة اللي هتفتح.", "Downloaded. Finish installing on the screen that opens.");
            case "perm": return Sx.t(this, "لازم تسمح للتطبيق إنه يثبّت تطبيقات، وبعدها ارجع هنا.", "Allow this app to install apps, then come back here.");
            case "permfail": return Sx.t(this, "مش قادر أفتح شاشة السماح بالتثبيت.", "Could not open the install permission screen.");
            case "current": return Sx.t(this, "إنت على آخر إصدار.", "You are on the latest version.");
            case "error": return Sx.t(this, "مش قادر أوصل لصفحة التحديثات دلوقتي.", "Cannot reach the updates page right now.");
            case "fail": return Sx.t(this, "التنزيل فشل. جرّب تاني.", "The download failed. Try again.");
            case "busy": return Sx.t(this, "فيه تنزيل شغال بالفعل.", "A download is already running.");
            case "badhash": case "badsig": case "badpkg": case "oldver":
                return Sx.t(this, "ملف التحديث مش سليم فاتشال.", "The update file was not valid, so it was removed.");
            default:
                return Sx.t(this, "الإصدار " + ver + ". التحديث بيتم من صفحة إصدارات التطبيق.",
                        "Version " + ver + ". Updates come from the app's releases page.");
        }
    }

    private String verName() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Throwable t) { return "1.0"; }
    }

    /** What the chosen setting will do to the first selected file, in plain words. */
    private String planNote() {
        if (items.isEmpty()) {
            return Sx.t(this,
                    "الناتج ملف m4a بترميز AAC، وبيتشغل على أي جهاز وأي برنامج. الأصل مبيتمسحش، والناتج بيتحفظ في Music/AudioCompressor. لو الضغط مش هيوفر مساحة، الملف بيتساب زي ما هو.",
                    "The result is an .m4a file encoded as AAC, which plays on any phone and any player. The original is never touched; results go to Music/AudioCompressor. If compressing would not save space, the file is left as it is.");
        }
        Compressor.Info inf = null;
        try { inf = Compressor.probe(this, items.get(0)); } catch (Exception ignored) {}
        if (inf == null) {
            return Sx.t(this, "مش قادر أقرا الملف ده. جرّب ملف تاني.", "Cannot read this file. Try another one.");
        }
        Compressor.fill(this, items.get(0), inf);
        long inSize = Sx.sizeOf(this, items.get(0));
        int br = plannedBitrate(inf, inSize);
        long est = Plan.estimateBytes(br, inf.durationUs);

        StringBuilder sb = new StringBuilder();
        sb.append(Sx.t(this, "الأول: ", "First: ")).append(Sx.displayName(this, items.get(0))).append("\n");
        sb.append(Sx.t(this, "الأصل: ", "Source: ")).append(Sx.codecName(inf.srcMime));
        if (inf.srcBitrate > 0) sb.append(" · ").append(inf.srcBitrate / 1000).append(" kbps");
        if (inf.srcRate > 0) sb.append(" · ").append(Sx.khz(inf.srcRate));
        if (inf.srcChannels > 0) sb.append(" · ").append(inf.srcChannels <= 1 ? Sx.t(this, "أحادي", "mono") : Sx.t(this, "ستيريو", "stereo"));
        if (inSize > 0) sb.append(" · ").append(Sx.mb(inSize));
        if (inf.durationUs > 0) sb.append(" · ").append(Sx.dur(inf.durationUs / 1000));
        sb.append("\n");
        sb.append(Sx.t(this, "الناتج: AAC ", "Output: AAC ")).append(br / 1000).append(" kbps · ")
                .append(Sx.t(this, "حوالي ", "about ")).append(Sx.mb(est)).append(Sx.t(this, " (تقديري)", " (estimate)"));
        sb.append("\n");
        if (inf.lossless) {
            sb.append(Sx.t(this,
                    "الأصل مش مضغوط، فالضغط لـ AAC هيوفر مساحة كبيرة من غير أي خسارة مسموعة.",
                    "The source is not compressed, so encoding to AAC saves a lot of space with no audible loss."));
        } else if (inf.srcBitrate > 0 && br >= inf.srcBitrate) {
            sb.append(Sx.t(this,
                    "الأصل مضغوط أصلاً بنفس البت ريت أو أقل، فمفيش فايدة من إعادة الضغط — الملف ده هيتساب زي ما هو. لو عايز توفر مساحة، اختار «متوازن» أو «أصغر حجم».",
                    "The source is already compressed at this bitrate or lower, so re-encoding gains nothing - the file will be left as it is. If you want the space back, pick Balanced or Smallest."));
        } else if (inSize > 0) {
            sb.append(Sx.t(this,
                    "الأصل مضغوط ببت ريت أعلى. الفرق في الحجم حوالي " + Plan.savedPercent(inSize, est)
                            + "%، وإعادة الضغط بتفقد تفاصيل صغيرة جدًا (جيل تاني من الضغط). اسمع الناتج قبل ما تمسح الأصل.",
                    "The source is compressed at a higher bitrate. The size drop is about " + Plan.savedPercent(inSize, est)
                            + "%, and re-encoding loses very small detail (a second generation of compression). Listen to the result before deleting the original."));
        }
        return sb.toString();
    }

    private int plannedBitrate(Compressor.Info inf, long inSize) {
        int ch = inf.srcChannels > 0 ? inf.srcChannels : 2;
        int br;
        if (mode == Plan.MODE_TARGET) {
            long want = 0;
            String typed = customMb.trim();
            if (!typed.isEmpty()) {
                try { want = (long) (Double.parseDouble(typed) * 1048576.0); } catch (Exception ignored) {}
            }
            if (want <= 0) {
                long base = inSize > 0 ? inSize : Plan.estimateBytes(192000, inf.durationUs);
                want = (long) (base * (target == 0 ? 0.5 : 0.25));
            }
            br = Plan.targetBitrate(inf.durationUs, want, ch);
        } else {
            br = Plan.baseBitrate(mode, ch);
        }
        return Plan.clampToSource(br, inf.srcBitrate);
    }

    // ------------------------------------------------------------------ picking

    private void handleShare(Intent in) {
        if (in == null) return;
        String a = in.getAction();
        ArrayList<Uri> got = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(a)) {
            Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) got.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(a)) {
            ArrayList<Uri> l = in.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (l != null) got.addAll(l);
        } else if (Intent.ACTION_VIEW.equals(a)) {
            Uri u = in.getData();
            if (u != null) got.add(u);
        }
        if (got.isEmpty() || running) return;
        items.clear();
        items.addAll(got);
        resetRun();
        build();
    }

    @Override protected void onNewIntent(Intent in) { super.onNewIntent(in); setIntent(in); handleShare(in); }

    private void pick() {
        if (running) return;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("audio/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "application/ogg"});
        startActivityForResult(i, REQ);
    }

    @Override protected void onActivityResult(int req, int res, Intent d) {
        super.onActivityResult(req, res, d);
        if (req != REQ || res != RESULT_OK || d == null) return;
        items.clear();
        if (d.getClipData() != null) {
            for (int i = 0; i < d.getClipData().getItemCount(); i++) items.add(d.getClipData().getItemAt(i).getUri());
        } else if (d.getData() != null) {
            items.add(d.getData());
        }
        resetRun();
        build();
    }

    private void resetRun() {
        totalIn = totalOut = 0;
        okCount = keptCount = failCount = 0;
        status = "";
        pct = 0;
        done.clear();
        stopPlay();
    }

    // ------------------------------------------------------------------ running

    private void start() {
        if (running) return;
        if (items.isEmpty()) {
            Toast.makeText(this, Sx.t(this, "اختار ملف الأول", "Pick a file first"), Toast.LENGTH_LONG).show();
            return;
        }
        if (Build.VERSION.SDK_INT <= 28 && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 7);
            return;
        }
        if (edMb != null) customMb = edMb.getText().toString().trim();
        running = true;
        cancel = false;
        cur = 0;
        pct = 0;
        totalIn = totalOut = 0;
        okCount = keptCount = failCount = 0;
        done.clear();
        stopPlay();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        build();
        runNext();
        poll();
    }

    @Override public void onRequestPermissionsResult(int rc, String[] p, int[] r) {
        super.onRequestPermissionsResult(rc, p, r);
        if (r.length > 0 && r[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) start();
    }

    private void stop() {
        if (!running) return;
        cancel = true;
        status = Sx.t(this, "بيتوقف…", "Stopping…");
        if (txtStatus != null) txtStatus.setText(status);
    }

    private void poll() {
        h.postDelayed(() -> {
            if (!running) return;
            if (bar != null) bar.setProgress(pct);
            poll();
        }, 400);
    }

    private void runNext() {
        if (cancel || cur >= items.size()) { finishAll(); return; }
        final Uri u = items.get(cur);
        final String name = Sx.displayName(this, u);
        final long inSize = Sx.sizeOf(this, u);

        Compressor.Info inf;
        try {
            inf = Compressor.probe(this, u);
            Compressor.fill(this, u, inf);
        } catch (Exception e) {
            Done d = new Done();
            d.name = name; d.in = inSize; d.src = u;
            d.err = Sx.t(this, "مش قادر أقرا الملف", "cannot read the file");
            done.add(d);
            failCount++;
            cur++;
            runNext();
            return;
        }
        final int br = plannedBitrate(inf, inSize);
        final Compressor.Info finf = inf;

        long est = Plan.estimateBytes(br, inf.durationUs);
        status = Sx.t(this, "بيضغط ", "Compressing ") + (cur + 1) + "/" + items.size() + " : " + name
                + "\n" + Sx.t(this, "الناتج: AAC ", "Output: AAC ") + br / 1000 + " kbps"
                + Sx.t(this, " | تقدير الحجم: ", " | estimated size: ") + Sx.mb(est)
                + (finf.srcBitrate > 0 ? Sx.t(this, " | الأصل: ", " | source: ") + finf.srcBitrate / 1000 + " kbps" : "");
        if (txtStatus != null) txtStatus.setText(status);
        pct = 0;

        final File out = new File(getCacheDir(), "ac_" + System.nanoTime() + Compressor.OUT_EXT);
        new Thread(() -> {
            String err = null;
            long outSize = 0;
            try {
                outSize = Compressor.encode(AudMain.this, u, out, br, new Pipeline.Watch() {
                    @Override public boolean cancelled() { return cancel; }
                    @Override public void progress(int p) { pct = p; }
                });
            } catch (Pipeline.Cancelled ce) {
                err = "cancel";
            } catch (Throwable t) {
                err = reason(t);
            }
            final String ferr = err;
            final long fos = outSize;
            h.post(() -> done(u, name, inSize, out, ferr, fos, br));
        }).start();
    }

    private String reason(Throwable t) {
        String m = t.getMessage();
        if (m != null && m.startsWith("too-many-channels")) {
            return Sx.t(this, "الملف فيه أكتر من قناتين صوت", "more than two audio channels");
        }
        if (m != null && m.equals("no-audio-track")) {
            return Sx.t(this, "مفيش صوت في الملف", "no audio track in the file");
        }
        if (t instanceof android.media.MediaCodec.CodecException) {
            return Sx.t(this, "الجهاز مش قادر يفك أو يضغط الصيغة دي", "the phone cannot decode or encode this format");
        }
        return Sx.t(this, "خطأ في الضغط", "compression error");
    }

    private void done(Uri u, String name, long inSize, File out, String err, long outSize, int br) {
        if (cancel) {
            out.delete();
            finishAll();
            return;
        }
        Done d = new Done();
        d.name = name;
        d.in = inSize;
        d.src = u;
        d.br = br;

        if (err != null) {
            out.delete();
            d.err = err;
            failCount++;
        } else if (inSize > 0 && outSize >= inSize) {
            out.delete();
            d.kept = true;
            keptCount++;
        } else {
            String base = name.contains(".") ? name.substring(0, name.lastIndexOf('.')) : name;
            Uri saved = Sx.saveAudio(this, out, base + "_c" + Compressor.OUT_EXT, Compressor.OUT_FILE_MIME);
            out.delete();
            if (saved == null) {
                d.err = Sx.t(this, "مش قادر أحفظ الملف", "cannot save the file");
                failCount++;
            } else {
                d.saved = saved;
                d.out = outSize;
                okCount++;
                totalIn += Math.max(0, inSize);
                totalOut += outSize;
            }
        }
        done.add(d);
        cur++;
        pct = 0;
        runNext();
    }

    private void finishAll() {
        running = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (cancel) {
            status = Sx.t(this, "اتوقف.", "Stopped.");
        } else {
            String saved = totalIn > 0 ? Math.round(100.0 * (totalIn - totalOut) / totalIn) + "%" : "0%";
            status = Sx.t(this, "✅ خلص. اتضغط: ", "✅ Done. Compressed: ") + okCount
                    + Sx.t(this, " | اتساب زي ما هو: ", " | left as it was: ") + keptCount
                    + Sx.t(this, " | فشل: ", " | failed: ") + failCount
                    + "\n" + Sx.t(this, "قبل: ", "Before: ") + Sx.mb(totalIn)
                    + Sx.t(this, "  بعد: ", "  After: ") + Sx.mb(totalOut)
                    + Sx.t(this, "  توفير: ", "  Saved: ") + saved;
        }
        cancel = false;
        pct = 100;
        build();
    }

    // ------------------------------------------------------------------ listening

    private void toggle(String key, Uri u) {
        if (key.equals(playing)) { stopPlay(); build(); return; }
        stopPlay();
        try {
            MediaPlayer p = new MediaPlayer();
            p.setDataSource(this, u);
            p.setOnCompletionListener(m -> { stopPlay(); build(); });
            p.prepare();
            p.start();
            mp = p;
            playing = key;
        } catch (Exception e) {
            stopPlay();
            Toast.makeText(this, Sx.t(this, "مش قادر أشغل الملف ده", "Cannot play this file"), Toast.LENGTH_SHORT).show();
        }
        build();
    }

    private void stopPlay() {
        if (mp != null) {
            try { mp.stop(); } catch (Exception ignored) {}
            try { mp.release(); } catch (Exception ignored) {}
            mp = null;
        }
        playing = "";
    }
}
