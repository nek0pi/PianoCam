#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/check
javac -d build/check src/{WaveGuard,UsbPcm}.java test/{GuardTest,UsbPcmTest,Replay}.java
java -cp build/check studio.piano.cam.UsbPcmTest
java -cp build/check studio.piano.cam.GuardTest
