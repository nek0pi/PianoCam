set -eu
cd "$(dirname "$0")/.."
mkdir -p build/probe/src
cp -r res build.sh build/probe/
cp src/* test/Probe.java build/probe/src/
sed 's/package="studio.piano.cam"/package="studio.piano.probe"/;s/android:name=".Main"/android:name="studio.piano.cam.Probe"/;s/ android:label="PianoCam"/ android:label="PianoCam Test"/' AndroidManifest.xml > build/probe/AndroidManifest.xml
sed -i 's/if(!granted()) requestPermissions/if(false) requestPermissions/' build/probe/src/Main.java
bash build/probe/build.sh
