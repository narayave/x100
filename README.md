# x100

Personal Android camera (sideloaded, not on Play Store) that makes Galaxy photos look like Fujifilm X100VI shots:
live Classic Chrome / Classic Neg film sims with Fuji-style recipes (white balance + shift, highlight/shadow,
color, color chrome, FX blue, grain, sharpness, clarity), 24/35/50/70mm framing, 3:2, EV dial.

**Lenses**: 24mm is the main camera, uncropped. 70mm switches to the real 3x telephoto (`TELE_ZOOM`). 35 and 50mm have no
lens of their own, so they crop the main camera, like the phone's own 2x.

## Recipes

Tap **Q** for the Fuji-style quick menu: every setting of the current recipe in a grid, edited live on the
viewfinder. Edits save automatically; Save as new to branch a recipe, Rename, Delete. **Reorder** opens the whole
list from the right: hold a recipe and drag it to change its place in the strip. Recipes are stored on the phone
(SharedPreferences JSON). The app starts with 8 X-Trans V recipes plus plain Portra 400 from fujixweekly.com (`PRESETS` in `Recipe.kt`).
Dynamic range and noise reduction are skipped: Samsung's processing has already done both before we see the photo.
Photos save to `DCIM/X100/DSCFnnnn.JPG`. Each photo carries its recipe in EXIF: readable settings in
ImageDescription, JSON in UserComment. Videos carry the same in MP4 metadata (`com.apple.quicktime.software` /
`description`, plus `com.vedanth.x100.recipe` JSON). **From photo** in the Q menu reads either back into a new saved recipe.

**Edit** (above the thumbnail) opens any photo or video on the phone, shows it with the current recipe, and saves a
re-developed copy (3:2, like everything x100 makes; HDR videos are tone-mapped to SDR). Shots taken from now on keep their untouched camera original in app storage
(`files/originals/<ImageUniqueID>.jpg`), so re-editing never stacks looks. Older x100 photos have no original and get
the new look on top of the old one; the editor says so.

**Roll**: tap the thumbnail to swipe through everything shot with x100, newest first (recipe name on each photo).
Edit, Share or tap to open it in the phone's gallery for zoom/delete. It lists only files this app created (no storage
permission), so an uninstall + reinstall hides older shots from the roll; they stay in the gallery.

**Selfie** switches to the front camera: the viewfinder is mirrored, saved photos and videos are not.

**Video** (above the shutter): the viewfinder shows the look, but the camera records the clean stream (up to 4K, 4:3,
stabilized when the phone supports it) to `files/originals/<id>.mp4`. When you stop, Media3 Transformer develops it with
the recipe into `DSCFnnnn.MP4` (the thumbnail pulses meanwhile, roughly the clip's length). The clean clip is kept, so
re-editing never stacks looks; a develop cut short by the app being killed finishes on the next launch.

## Build the APK

```bash
export JAVA_HOME=$(brew --prefix openjdk@17)
./gradlew test dist          # -> dist/x100.apk       updates the installed X100
./gradlew distBeta           # -> dist/x100-beta.apk  installs next to it as "X100 β" (own recipes and roll)
```

Needs the Android SDK at the path in `local.properties` (`sdkmanager "platforms;android-35" "build-tools;35.0.0" platform-tools`).

## Install on the phone

1. Samsung: Settings → Security and privacy → **Auto Blocker → off** (it blocks sideloading).
2. Either
   - send `dist/x100.apk` to the phone (Quick Share / Drive), tap it, allow "Install unknown apps"; or
   - USB debugging on, then `adb install -r dist/x100.apk`.

Rebuilds on the same Mac keep the same debug key, so updates install over the old app. Bump `versionCode` /
`versionName` in `app/build.gradle.kts` for each release.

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
