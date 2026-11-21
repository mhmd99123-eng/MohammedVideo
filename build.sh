#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Set ANDROID_HOME to Android SDK}"
BT="$ANDROID_HOME/build-tools/35.0.0"
JAR="$ANDROID_HOME/platforms/android-35/android.jar"
mkdir -p build/compiled build/classes build/dex
"$BT/aapt2" compile --dir app/src/main/res -o build/compiled
"$BT/aapt2" link -o build/unsigned.apk -I "$JAR" --manifest app/src/main/AndroidManifest.xml --java build/generated build/compiled/*.flat
javac -encoding UTF-8 --release 8 -classpath "$JAR" -d build/classes app/src/main/java/com/mohammed/video/*.java
jar cf build/classes.jar -C build/classes .
"$BT/d8" --lib "$JAR" --min-api 29 --output build/dex build/classes.jar
(cd build/dex && zip -q -u ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk
if [ ! -f private-signing.p12 ]; then
 keytool -genkeypair -keystore private-signing.p12 -storetype PKCS12 -storepass mohammed-local -keypass mohammed-local -alias mohammed -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Mohammed Video, O=Personal'
fi
"$BT/apksigner" sign --ks private-signing.p12 --ks-pass pass:mohammed-local --key-pass pass:mohammed-local --out build/MohammedVideo-1.0.0.apk build/aligned.apk
"$BT/apksigner" verify --verbose build/MohammedVideo-1.0.0.apk
