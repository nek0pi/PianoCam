#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
export PATH="$SDK/build-tools/35.0.0:$PATH"
J="$SDK/platforms/android-35/android.jar"
mkdir -p build/classes lib/arm64-v8a
"$SDK"/ndk/27.2.12479018/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android33-clang -shared -fPIC -Wall -Werror -O2 -Wl,-z,max-page-size=16384 src/usb.c -o lib/arm64-v8a/libpiano.so
aapt2 compile --dir res -o build/res.zip
aapt2 link --manifest AndroidManifest.xml -I "$J" -o build/base.apk build/res.zip
javac -source 11 -target 11 -Xlint:-options -classpath "$J" -d build/classes src/*.java
d8 --min-api 33 --lib "$J" --output build build/classes/studio/piano/cam/*.class
(cd build && zip -q base.apk classes.dex)
zip -q -0 build/base.apk lib/arm64-v8a/libpiano.so
zipalign -P 16 -f 4 build/base.apk build/aligned.apk
if [ ! -f build/local.jks ]; then
  (
    umask 077
    if [ ! -f build/signing.pass ]; then
      od -An -N32 -tx1 /dev/urandom | tr -d ' \n' > build/signing.pass
    fi
    keytool -genkeypair -keystore build/local.jks -storepass:file build/signing.pass \
      -alias local -keyalg RSA -validity 10000 -dname CN=PianoCam
  )
fi
apksigner sign --ks build/local.jks --ks-pass file:build/signing.pass --out PianoCam.apk build/aligned.apk
apksigner verify PianoCam.apk
