# x100

Personal Android camera (sideloaded, not on Play Store) that makes Galaxy photos look like Fujifilm X100VI shots:
live Classic Chrome / Classic Neg film sims, 35/50/70mm framing, 3:2, grain, EV dial.
Photos save to `DCIM/X100/DSCFnnnn.JPG`.

## Build the APK

```bash
export JAVA_HOME=$(brew --prefix openjdk@17)
./gradlew test dist          # -> dist/x100.apk
```

Needs the Android SDK at the path in `local.properties` (`sdkmanager "platforms;android-35" "build-tools;35.0.0" platform-tools`).

## Install on the phone

1. Samsung: Settings → Security and privacy → **Auto Blocker → off** (it blocks sideloading).
2. Either
   - send `dist/x100.apk` to the phone (Quick Share / Drive), tap it, allow "Install unknown apps"; or
   - USB debugging on, then `adb install -r dist/x100.apk`.

Rebuilds on the same Mac keep the same debug key, so updates install over the old app.

## Film sims

`app/src/main/assets/luts/*.cube`: every file is one sim, named after the file. These are **gitignored** (licensing), so recreate them:

| Sim | Source |
|---|---|
| Classic Chrome | G'MIC "Fuji XTrans III Classic Chrome" (gmic.eu/color_presets) |
| Classic Neg | abpy/FujifilmCameraProfiles `provia conversion luts/Provia to Classic Neg sRGB.cube` (CC-BY-NC-SA 4.0) |

Compare candidates on real phone photos:

```bash
python3 -m venv tools/.venv && tools/.venv/bin/pip install numpy pillow scipy
tools/.venv/bin/python -I tools/lut_tools.py sheet out.jpg --images phone*.jpg --luts a.cube b.cube --refs DSCF*.JPG
tools/.venv/bin/python -I tools/lut_tools.py derive "Provia-CC.cube" --provia provia_sRGB.cube --target "classic chrome_sRGB.cube"
tools/.venv/bin/python -I tools/lut_tools.py check   # derive() self-check against abpy's shipped LUT
```

## Tuning knobs

- `MAIN_LENS_MM` in `MainActivity.kt`: 35mm-equivalent of the main lens (24 for the S25), which drives 35/50/70 framing.
- `GRAIN` in `MainActivity.kt`: grain strength for weak/strong.
