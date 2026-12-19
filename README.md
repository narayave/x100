# x100

Personal Android camera (sideloaded, not on Play Store) that makes Galaxy photos look like Fujifilm X100VI shots:
live Classic Chrome / Classic Neg film sims with Fuji-style recipes (white balance + shift, highlight/shadow,
color, color chrome, FX blue, grain, sharpness, clarity), 35/50/70mm framing, 3:2, EV dial.

## Recipes

Tap **Q** for the Fuji-style quick menu: every setting of the current recipe in a grid, edited live on the
viewfinder. Edits save automatically; Save as new to branch a recipe, Rename, Delete. Recipes are stored on the phone
(SharedPreferences JSON). The app starts with 8 X-Trans V recipes plus plain Portra 400 from fujixweekly.com (`PRESETS` in `Recipe.kt`).
Dynamic range and noise reduction are skipped: Samsung's processing has already done both before we see the photo.
Photos save to `DCIM/X100/DSCFnnnn.JPG`. Each photo carries its recipe in EXIF: readable settings in
ImageDescription, JSON in UserComment. **From photo** in the Q menu reads that back into a new saved recipe.

**Edit** (above the thumbnail) opens any photo on the phone, shows it with the current recipe, and saves a
re-developed copy. Shots taken from now on keep their untouched camera original in app storage
(`files/originals/<ImageUniqueID>.jpg`), so re-editing never stacks looks. Older x100 photos have no original and get
the new look on top of the old one; the editor says so.

**Roll**: tap the thumbnail to swipe through everything shot with x100, newest first (recipe name on each photo).
Edit, Share or tap to open it in the phone's gallery for zoom/delete. It lists only files this app created (no storage
permission), so an uninstall + reinstall hides older shots from the roll; they stay in the gallery.

**Selfie** switches to the front camera: the viewfinder is mirrored, saved photos and videos are not.

**Video** (above the shutter) records the viewfinder's look, upright, as `DSCFnnnn.MP4` (H.264, ~1080p, 30fps, AAC). The
look pass is drawn a second time into a MediaRecorder surface. Video files don't carry the recipe.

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
| Nostalgic Neg | same, `Provia to Nostalgic Neg sRGB.cube` |
| Bleach Bypass | same, `Provia to Bleach Bypass sRGB.cube` (Fuji's Eterna Bleach Bypass) |
| Portra 400 | G'MIC "Kodak Portra 400" (`color_presets/negative_new/clut/kodak_portra_400.zip`, Pat David's film emulations) |

Compare candidates on real phone photos:

```bash
python3 -m venv tools/.venv && tools/.venv/bin/pip install numpy pillow scipy
tools/.venv/bin/python -I tools/lut_tools.py sheet out.jpg --images phone*.jpg --luts a.cube b.cube --refs DSCF*.JPG
tools/.venv/bin/python -I tools/lut_tools.py derive "Provia-CC.cube" --provia provia_sRGB.cube --target "classic chrome_sRGB.cube"
tools/.venv/bin/python -I tools/lut_tools.py check   # derive() self-check against abpy's shipped LUT
```

## Tuning knobs

- `MAIN_LENS_MM` in `MainActivity.kt`: 35mm-equivalent of the main lens (24 for the S25), which drives 35/50/70 framing.
- Top of the "Recipe -> shader amounts" section in `Recipe.kt`: how much one Fuji step does (WB shift, tone, color,
  chrome, sharpness, clarity, grain). Set by eye; calibrate against in-camera RAW conversions from a real Fuji.
- `CLARITY_DIV` / `GRAIN_DIV` in `LutRenderer.kt`: clarity radius and grain size as fractions of the short side.

## Test on an emulator

`sdkmanager emulator "system-images;android-35;google_apis;arm64-v8a"`, create an AVD with `hw.camera.back=virtualscene`,
then `adb install -r dist/x100.apk`. The virtual scene is enough to check the shaders, preview rotation and saving.
