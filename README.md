# 24A

*Your phone, loaded with film.* Android camera (sideloaded for now, Play Store planned) that gives phone photos
the look of a Fujifilm X100VI:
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
Photos save to `DCIM/24A/24A_nnnn.JPG`. Each photo carries its recipe in EXIF: readable settings in
ImageDescription, JSON in UserComment. Videos carry the same in MP4 metadata (`com.apple.quicktime.software` /
`description`, plus `com.vedanth.film24a.recipe` JSON). **From photo** in the Q menu reads either back into a new saved recipe.

**Edit** (above the thumbnail) opens any photo or video on the phone with its own recipe (the one it was shot with,
else the camera's), and saves a
re-developed copy (3:2, like everything 24A makes; HDR videos are tone-mapped to SDR). Shots taken from now on keep their untouched camera original in app storage
(`files/originals/<ImageUniqueID>.jpg`), so re-editing never stacks looks. Photos without a kept original and get
the new look on top of the old one; the editor says so.

Picking a recipe or tweaking it in Q there changes only that shot, never the camera's recipe or your saved ones;
**Save as new** in Q keeps the tweak as a recipe.

**Roll**: tap the thumbnail for a grid of everything shot with 24A, newest first. Tap one to view it full resolution
(pinch or double-tap to zoom, swipe for the next, recipe name on each photo); Edit, Share, or Gallery to open it in the
phone's gallery app. It lists only files this app created (no storage
permission), so an uninstall + reinstall hides older shots from the roll; they stay in the gallery.

**Selfie** switches to the front camera: the viewfinder is mirrored, saved photos and videos are not.

**Video** (above the shutter): the viewfinder shows the look, but the camera records the clean stream (up to 4K, 4:3,
stabilized when the phone supports it) to `files/originals/<id>.mp4`. When you stop, Media3 Transformer develops it with
the recipe into `24A_nnnn.MP4` (the thumbnail pulses meanwhile, roughly the clip's length). The clean clip is kept, so
re-editing never stacks looks; a develop cut short by the app being killed finishes on the next launch.

## Name and icon

24A is the number printed on a film's edge between frames 24 and 25; the launcher icon
(`res/drawable/ic_launcher_foreground.xml`) is that strip of film. App id `com.vedanth.film24a` (ids can't start with a
digit). The app was called X100 up to 0.2 (`com.vedanth.x100`): 24A installs as a separate app, and **From photo** reads
recipes back from X100 photos and videos. Film sim and preset names still use Fujifilm and Kodak names; they go before
the Play Store, along with the non-commercial LUTs.

## Build the APK

```bash
export JAVA_HOME=$(brew --prefix openjdk@17)
./gradlew test dist          # -> dist/24a.apk       updates the installed 24A
./gradlew distBeta           # -> dist/24a-beta.apk  installs next to it as "24A β" (own recipes and roll)
```

Needs the Android SDK at the path in `local.properties` (`sdkmanager "platforms;android-35" "build-tools;35.0.0" platform-tools`).

## Install on the phone

1. Samsung: Settings → Security and privacy → **Auto Blocker → off** (it blocks sideloading).
2. Either
   - send `dist/24a.apk` to the phone (Quick Share / Drive), tap it, allow "Install unknown apps"; or
   - USB debugging on, then `adb install -r dist/24a.apk`.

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
then `adb install -r dist/24a.apk`. The virtual scene is enough to check the shaders, preview rotation and saving.
