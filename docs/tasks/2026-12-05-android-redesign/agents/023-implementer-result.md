I've added the P2-4 fallback: both scrolls now wait until the keyboard has finished opening, so they run against the final, smaller viewport. It builds and is installed on the emulator, but it hasn't been checked on the device yet.

**What changed** (still only `TaskEditorScreen.kt`; with D022 the file now has 60 lines added and 11 removed):
- **New wait:** a private function `awaitKeyboardSettled(imeBottom: () -> Int)` replaces the single `withFrameNanos { }` that ran just before the `try`. It always waits at least one frame, then:
  - If the keyboard is closed, it waits up to 500 ms (`KeyboardShowTimeout`) for it to start opening. If it never opens, it returns.
  - Once the keyboard is open or opening, it waits up to 1,000 ms (`KeyboardSettleTimeout`) until the keyboard height stays the same for 2 frames in a row (`KEYBOARD_STABLE_FRAMES`).
- **Inputs:** `density` and `WindowInsets.ime` are read during composition and passed in as `{ imeInsets.getBottom(density) }`. I moved the existing `density` line up so the effect can use it; the short-mode check uses the same value as before.
- **Imports:** `androidx.compose.foundation.layout.ime`, `kotlin.time.Duration.Companion.milliseconds` and `kotlinx.coroutines.withTimeoutOrNull`. No `android.*` imports and no new dependencies.

**Why this waits correctly:**
- **Shared code only:** `WindowInsets.ime` comes from Compose's shared layout code, and it compiles in shared code with Compose Multiplatform 1.13.0. On Android it carries the keyboard's animated height, which is the same value the action row already sits on top of.
- **Detects the end of the animation:** while the keyboard animates, its height changes every frame. If it stays the same for 2 frames, the animation is over, and the layout has already used the final height before the scrolls run.
- **The 6G case:** the keyboard is still at 0 when Save focuses Title, so the first step waits for it to start rising instead of scrolling straight away.
- **Can't hang:** each wait has a time limit. With a hardware keyboard or no keyboard, the most it adds is 500 ms. If the keyboard is already open, it adds about 2 frames.
- **Cancellation is unchanged:** the wait sits before the `try`, as the old frame wait did. A time limit only ends the wait, it doesn't throw. If you leave the editor during the wait, the cancellation passes through without the request being acknowledged, so the request is kept. The request is still acknowledged only after the scroll attempt ends.

**Commands run** (from `apps/mobile`, one at a time):
- `./gradlew :androidApp:assembleDebug -q` passed with no output.
- `./gradlew :androidApp:installDebug` passed: "Installed on 1 device" (`Pixel_8(AVD) - 16`). Finished at 2026-12-05T16:16:40+02:00.

**Gaps:**
- Device re-check is NOT RUN and is yours. It should cover:
  - 6G at 200% (keyboard closed, Save).
  - The keyboard-open path in Edit and New, which passed before this change.
  - 6F/6G at default size, to confirm no regression.
- `checkSharedSources`, the full `build` with lint, and `testAndroidHostTest` were NOT RUN.
- **Known side effects of the time limits:**
  - Focusing Category, a read-only field, with the keyboard closed now scrolls about 500 ms later, because no keyboard opens. With a hardware keyboard, every focus request scrolls about 500 ms later.
  - If the keyboard starts opening only after 500 ms, the scrolls still run before it finishes.
  - If the animation pauses for 2 frames before it ends, the wait stops early.
  - All of these were checked in code only.
- The docs updates still wait for your measured results (P2-2).

Changed file: `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt`
