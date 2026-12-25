package com.samgoba.audiocompressor;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;

public class SettingsActivity extends Activity {
    private String stamp;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        build();
    }

    @Override protected void onResume() {
        super.onResume();
        if (!Sx.stamp(this).equals(stamp)) build();
    }

    private String ver() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Throwable t) { return "1.0"; }
    }

    private void build() {
        stamp = Sx.stamp(this);
        Sx.Page p = new Sx.Page(this, Sx.t(this, "الإعدادات", "Settings"), false, true);
        LinearLayout body = p.body;

        Sx.add(body, Sx.header(this, Sx.t(this, "اللغة", "Language")));
        Sx.add(body, Sx.choices(this, new String[]{"العربية", "English"}, Sx.ar(this) ? 0 : 1, i -> {
            Sx.setLang(this, i == 0 ? "ar" : "en");
            build();
        }));

        Sx.add(body, Sx.header(this, Sx.t(this, "الثيم", "Theme")));
        Sx.add(body, Sx.choices(this, new String[]{
                Sx.t(this, "أسود (خلفية سودا وكتابة بيضا)", "Black (black background, white text)"),
                Sx.t(this, "أبيض (خلفية بيضا وكتابة سودا)", "White (white background, black text)")},
                Sx.dark(this) ? 0 : 1, i -> {
                    Sx.setDark(this, i == 0);
                    build();
                }));

        Sx.add(body, Sx.header(this, Sx.t(this, "عن التطبيق", "About")));
        Sx.add(body, Sx.note(this, Sx.t(this, "الإصدار ", "Version ") + ver()));
        Sx.add(body, Sx.note(this, Sx.t(this,
                "كل المعالجة على الموبايل نفسه. مفيش حساب ومفيش رفع لأي مكان. الملفات الأصلية مبتتغيرش، والناتج بيتحفظ كنسخة جديدة في Music/AudioCompressor.",
                "All processing happens on the phone. No account, nothing is uploaded anywhere. Original files are never changed; results are saved as new copies in Music/AudioCompressor.")));
        Sx.add(body, Sx.note(this, Sx.t(this,
                "النتيجة ملف AAC داخل m4a، وده اللي بيتشغل على كل الأجهزة والبرامج. إعادة الضغط لملف مضغوط أصلًا بتفقد تفاصيل صغيرة، فاسمع الناتج قبل ما تمسح الأصل.",
                "The result is AAC inside an .m4a, which plays on every phone and player. Re-compressing a file that is already compressed loses a little detail, so listen to the result before deleting the original.")));
    }
}
