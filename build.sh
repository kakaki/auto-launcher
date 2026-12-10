#!/bin/zsh
# Buduje Auto Launcher bez Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner.
set -euo pipefail
cd "$(dirname "$0")"

SDK="$HOME/Library/Android/sdk"
BT="$SDK/build-tools/36.0.0"
JAR="$SDK/platforms/android-37.0/android.jar"
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"

KS="keys/launcher.jks"   # klucz testowy, hasło: android
if [[ ! -f $KS ]]; then
  mkdir -p keys
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android \
    -alias launcher -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Auto Launcher" >/dev/null
fi

rm -rf build && mkdir -p build/gen build/classes build/dex

"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/unsigned.apk -I "$JAR" --manifest AndroidManifest.xml \
  --java build/gen --min-sdk-version 29 --target-sdk-version 31 build/res.zip

javac -source 11 -target 11 -nowarn -Xlint:-options -cp "$JAR" -d build/classes \
  $(find src build/gen -name '*.java')

"$BT/d8" --release --min-api 29 --lib "$JAR" --output build/dex $(find build/classes -name '*.class')

(cd build/dex && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --out build/AutoLauncher.apk build/aligned.apk

ls -la build/AutoLauncher.apk
