Assignment: D014, dayflow-implementer, logical worker W-impl-A, resume (runtime aabf95af7db9f33ef), phase repair (device finding, U-8).

Goal and done condition: the splash mark no longer clips on the system splash mask. Apply the owner's answer U-8 exactly: in `apps/mobile/androidApp/src/main/res/drawable/dayflow_splash_mark.xml` only, wrap the vector's existing content in one new `<group android:pivotX='160' android:pivotY='160' android:scaleX='0.92' android:scaleY='0.92'>`. Use the same quote style. Change nothing else: keep every existing group, path and attribute byte-for-byte inside the wrapper. `docs/branding/dayflow_splash_mark.xml` stays unchanged (never edit it).

Evidence: the device screenshots on API 26 and API 36 show the bottom-left corner of the "D" cut diagonally, while the supplied SVG has a square corner. Geometry: the corner sits at 100.5 dp against the 96 dp mask radius; at 0.92 it moves to 92.4 dp.

Checks: from apps/mobile, run `./gradlew :androidApp:assembleDebug :androidApp:lintDebug`. Report the exit code, the lint warning list, and a diff summary proving that the only change is the wrapper: `git diff --stat` plus a byte comparison of the inner content against docs/branding/dayflow_splash_mark.xml. Nothing else is writing now.

Return (≈100 words): the change, the checks, and the confirmation that the inner content is identical.
