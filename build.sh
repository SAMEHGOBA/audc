#!/bin/bash
# audc (ضاغط الصوت) build script.
# Needs: JDK 17 at $JAVA_HOME, Android SDK with platforms;android-34 + build-tools;34.0.0
# Keep VC/VN in sync with app/build.gradle (versionCode / versionName).
set -e
BT=${BT:-/tmp/sdkroot/build-tools/34.0.0}
ANDROID_JAR=${ANDROID_JAR:-/tmp/sdkroot/platforms/android-34/android.jar}
VC=${VC:-1}
VN=${VN:-1.0}
export PATH=$JAVA_HOME/bin:$BT:$PATH
cd "$(dirname "$0")"
rm -rf build gen && mkdir -p build gen build/classes build/dex

# aapt2 needs the package and version in the manifest; Gradle puts them in build.gradle,
# so the build script writes its own copy of the manifest with them filled in.
sed "s|<manifest |<manifest package=\"com.samgoba.audiocompressor\" android:versionCode=\"$VC\" android:versionName=\"$VN\" |" \
  app/src/main/AndroidManifest.xml > build/AndroidManifest.xml

aapt2 compile --dir app/src/main/res -o build/compiled.zip
aapt2 link -o build/audc-unsigned.apk --manifest build/AndroidManifest.xml \
  -I "$ANDROID_JAR" --java gen build/compiled.zip

javac -encoding UTF-8 -source 11 -target 11 -classpath "$ANDROID_JAR" \
  -d build/classes $(find gen app/src/main/java -name '*.java')

d8 --min-api 24 --lib "$ANDROID_JAR" --output build/dex $(find build/classes -name '*.class')

cp build/audc-unsigned.apk build/audc-dex.apk
( cd build/dex && zip -q ../audc-dex.apk classes*.dex )
zipalign -f 4 build/audc-dex.apk build/audc-aligned.apk
apksigner sign --ks "${KS_FILE:-audc.keystore}" --ks-pass "env:KS_PASS" \
  --key-pass "env:KS_PASS" --out "build/audc-$VN.apk" build/audc-aligned.apk
apksigner verify "build/audc-$VN.apk" && echo "OK: build/audc-$VN.apk"
