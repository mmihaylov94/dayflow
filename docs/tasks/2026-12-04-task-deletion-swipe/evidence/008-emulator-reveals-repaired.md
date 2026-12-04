# Evidence 008: swipe reveals on the repaired build (addendum to evidence 006)

Coordinator, 2026-12-04 ~20:52 local, in response to reviewer D017 finding 1 (option B). Same device and APK as evidence 006 (emulator-5554, Pixel_8, Android 16; APK of fingerprint b734196691519eabb5cb773dd22788e54261fa193cb0b9374ae55f8200b3a060, still installed; code unchanged since). Disposable task "ZZ reveal 7" created in Random, then deleted by swipe + Delete.

| Check | Result | Screenshot (.dayflow/ui-deletion/, ignored) |
| --- | --- | --- |
| Held right-to-left drag to ~450 px offset: red trash on neutral background at the right edge | Pass | 21-repaired-reveal-left.png |
| Dragged back under threshold and released: no dialog, task unchanged | Pass | dump |
| Held left-to-right drag to ~450 px offset: primary checkmark at the left edge | Pass | 22-repaired-reveal-right.png |
| Dragged back under threshold and released: no completion (Random 0 of 1) | Pass | dump |
| Swipe-delete of the disposable task with Delete: removed | Pass | dump |
