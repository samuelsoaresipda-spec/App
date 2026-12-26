#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:?Configure ANDROID_HOME}"
TOOLS="$SDK/build-tools/35.0.0"
ANDROID="$SDK/platforms/android-35/android.jar"
bash fetch_deps.sh
rm -rf build/classes build/dex build/package
mkdir -p build/classes build/dex build/package/lib/arm64-v8a
ORT=build/deps/ort/classes.jar
"$TOOLS/aapt2" compile --dir app/src/main/res -o build/res.zip
"$TOOLS/aapt2" link -I "$ANDROID" --manifest app/src/main/AndroidManifest.xml -A app/src/main/assets -o build/base.apk build/res.zip
if [[ -n "${ECJ_JAR:-}" ]]; then
 java -jar "$ECJ_JAR" -source 8 -target 8 -proc:none -bootclasspath "$ANDROID:$TOOLS/core-lambda-stubs.jar" -classpath "$ORT" -d build/classes $(find app/src/main/java -name '*.java')
else
 javac -source 8 -target 8 -encoding UTF-8 -bootclasspath "$ANDROID:$TOOLS/core-lambda-stubs.jar" -classpath "$ORT" -d build/classes $(find app/src/main/java -name '*.java')
fi
"$TOOLS/d8" --lib "$ANDROID" --min-api 26 --output build/dex "$ORT" $(find build/classes -name '*.class')
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q -j ../unsigned.apk classes*.dex)
cp build/deps/ort/jni/arm64-v8a/*.so build/package/lib/arm64-v8a/
(cd build/package && zip -q -r ../unsigned.apk lib)
"$TOOLS/zipalign" -f 4 build/unsigned.apk build/aligned.apk
KEY="${SIGNING_KEY:-$(cd .. && pwd)/.private/texturefusion.keystore}"
if [[ ! -f "$KEY" ]];then mkdir -p "$(dirname "$KEY")"; keytool -genkeypair -keystore "$KEY" -storepass android -keypass android -alias androiddebugkey -dname 'CN=Android Debug,O=Android,C=US' -keyalg RSA -keysize 2048 -validity 10000;fi
"$TOOLS/apksigner" sign --ks "$KEY" --ks-key-alias "${SIGNING_ALIAS:-androiddebugkey}" --ks-pass "pass:${SIGNING_STORE_PASS:-android}" --key-pass "pass:${SIGNING_KEY_PASS:-android}" --out build/Texture-Fusion-AI-1.3.2.apk build/aligned.apk
"$TOOLS/apksigner" verify --verbose build/Texture-Fusion-AI-1.3.2.apk
