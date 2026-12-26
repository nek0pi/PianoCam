# PianoCam

Record a piano performance on Android with the phone camera and the digital piano’s stereo USB audio. PianoCam waits for a Yamaha input before enabling the record button. It saves a single MP4 and provides a shortcut to the Android share sheet.

**[Download PianoCam.apk](https://github.com/nek0pi/PianoCam/releases/latest/download/PianoCam.apk)** · [All releases](https://github.com/nek0pi/PianoCam/releases) · [MIT license](LICENSE)

## Install

The APK targets ARM64 phones running Android 13 or later with USB host support. The working setup is a Google Pixel 8 and a Yamaha P-125 (USB 0499:1718). Other models and firmware may behave differently. A USB MIDI connection alone does not carry the piano’s sound.

1. Download the APK from Releases on your phone. Open it and allow installation from that source if prompted. You can turn that permission off again after installation.
2. Grant camera and audio recording access. Approve USB access when the piano is attached.
3. Connect the piano and follow the steps below. PianoCam has no internet permission. Recordings stay on the phone unless you share them or use a separate backup service.

## Video quality

Tap the quality control below the record button before starting a take.

| Menu option | Output | Target video bitrate | Approximate storage per minute |
| --- | --- | --- | --- |
| Full HD · 30 fps (default) | 1920 × 1080 | 24 Mbps | 182 MB |
| 4K · 60 fps | 3840 × 2160 | 90 Mbps | 677 MB |

The 4K option depends on the active camera and H.264 encoder. On Pixel 8, use the rear camera for 4K60. If a camera rejects a session or the phone runs hot, switch to Full HD. Actual frame rates and file sizes depend on the device.

## Record

1. Power the P-125 on. Connect USB TO HOST to the phone using a USB-C to USB-B data cable, or use a USB-C host adapter and the piano's USB cable.
2. Open PianoCam and allow camera, audio and Yamaha USB access. Play a few notes. Check for a green Yamaha label and a responding meter. Hold the label for USB details or tap to retry.
3. Tap the red circle to record and the square to stop. Keep the app foregrounded. Set phone orientation before starting. The controls stay portrait and the file uses a rotation tag.
4. Tap the thumbnail to play or Share to choose a target such as Instagram if installed. Videos appear under Movies/PianoCam. No broad storage access is needed.
5. Tap the quality label for 1080p or 4K. Tap the circular arrow to switch cameras. Tap the zoom number to cycle through available ratios.

For a first test, play several sharp notes with your fingers visible, stop, and review playback for sound and timing. Leave free space to finalize the file.

## Audio

For the P-125 (0499:1718), PianoCam prefers the Pixel’s Android USB audio driver. It requests 44.1 kHz stereo unprocessed audio and checks the selected input ID after every read. If unavailable, the recorder attempts direct USB access. Long-press the source label to see the last take’s route and gap count or change the preferred driver for the next connection.

The bundled libpiano.so uses usbfs isochronous requests with the file descriptor granted by Android. The app looks for Yamaha vendor 0499 and reads USB Audio Class 1 stereo 16-bit PCM format descriptors at 44.1 or 48 kHz. Disconnect other Yamaha devices during use. A MIDI-only endpoint cannot supply audio. If direct startup fails, the app tries Android USB recording with a Yamaha or Digital Piano route and checks the device ID after each read. The label shows Android when this path is used. The rate in this mode is the requested recording rate and Android may resample. A route change or stream failure stops the take.

The recording uses H.264 at the selected frame rate with AAC-LC stereo at 320 kbps. Timing uses camera timestamps and USB sample counts. There is no long-take clock drift correction. A short take can fail if stopped before both tracks start.

## Local build

On Linux, install a JDK (17 or newer), zip, Android SDK platform 35, build tools 35.0.0, NDK 27.2.12479018 and platform tools. Set `ANDROID_HOME` if the SDK is outside `~/Android/Sdk`.

```sh
bash test/run.sh
bash build.sh
adb install --no-incremental -r PianoCam.apk
```

The build generates a private signing key and password in `build/local.jks` and `build/signing.pass`. Back them up securely to sign updates. A local build cannot update an APK signed with a different key. Keep your videos backed up before switching builds.

### Phone tests

Run `bash test/build.sh` to build the optional separate probe. With an authorized phone attached, run the commands below. Wait for the probe to close between launches.

```sh
adb install --no-incremental -r build/probe/PianoCam.apk
adb shell am start -n studio.piano.probe/studio.piano.cam.Probe
adb shell am start -n studio.piano.probe/studio.piano.cam.Probe --ez uhd true
adb logcat -d -s Probe:I PianoCam:E
adb uninstall studio.piano.probe
```

The probe checks a USB descriptor fixture, generates four seconds of test frames and stereo tones with eight simulated missing packets, reads the resulting MP4 metadata, and removes the test video. Check for eight repairs, two tracks, correct dimensions and frame rate, and start times within 50 ms. Verify live camera and piano capture separately.

## USB dropouts

For the direct 44.1 kHz path with one packet per millisecond, the recorder keeps a 10 ms lookahead. It estimates lost audio from both sides of empty packets and checks for a sudden jump at the expected position of an omitted 45-frame packet. This can reduce clicks. It cannot recover the exact lost signal. Long-press the Yamaha label for counts since connection. The Android route and 48 kHz bypass this packet check.

On either P-125 route at 44.1 kHz, a second check runs before AAC encoding. It looks for groups of sharp waveform discontinuities spaced 396 stereo frames apart, as observed on the P-125. For matching bursts it estimates a 45-frame gap per step with a two-sided prediction model, using nearby samples for context. It leaves other PCM data unchanged. This is a heuristic and could miss a different fault or react to repetitive transients. If a gap count appears, the app estimated missing samples. A zero count means this particular pattern was absent. The app stores the latest summary in local preferences.

To replay a local stereo signed 16-bit little-endian 44.1 kHz PCM stream through this check on the desktop, run `javac -d build/check src/WaveGuard.java test/Replay.java` followed by `java -cp build/check studio.piano.cam.Replay input.pcm output.pcm`.

Run the simulated loss test with `javac -d build/check src/UsbPcm.java test/UsbPcmTest.java && java -cp build/check studio.piano.cam.UsbPcmTest`.
