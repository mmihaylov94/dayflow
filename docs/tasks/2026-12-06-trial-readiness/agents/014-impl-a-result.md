The splash mark in `res` now has its content wrapped in one `<group android:pivotX='160' android:pivotY='160' android:scaleX='0.92' android:scaleY='0.92'>…</group>`, using the same single quotes. Nothing else changed, and the build and lint both pass.

**Inner content is identical:** compared byte for byte with `docs/branding/dayflow_splash_mark.xml`, everything before the wrapper, inside it and after it matches exactly. The file grew by 101 bytes, which is exactly the wrapper's opening and closing tags. The branding file is untouched (sha256 `0c2ab72f…`).

**Diff summary:** both files are untracked, so plain `git diff --stat` shows nothing. I used `git diff --no-index --stat` between the two copies instead: 1 file, 1 line changed. The file is a single line, so this is the wrapper.

**Checks:** `./gradlew :androidApp:assembleDebug :androidApp:lintDebug` from `apps/mobile` exited 0. Lint warnings:
- `OldTargetApi` was already there.
- `VectorPath` and `VectorRaster` are on the splash mark, which stays because the asset must not be edited.

The fix still needs to be confirmed on a device: new splash screenshots on API 26 and API 36 should show the "D" corner square.
