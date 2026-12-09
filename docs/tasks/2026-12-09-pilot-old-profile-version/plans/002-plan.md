# Plan revision 002 (final)

Base: plan revision 001 (agents/002-planner-result.md), unchanged except these accepted critic
corrections (reviews/001-critic-dispositions.md):

1. ARCHITECTURE.md: update the line-89 `App(...)` "Platform slots" signature with `versionName`
   (plain `String` from the host) as well as the line-96 Android wiring.
2. DECISIONS.md D-75 (Confirmed): only the prompt's requirements; the BuildConfig route, required
   no-default parameter, bodySmall/8 dp/centered styling and the device-test value are labeled
   implementation defaults inline. Note it extends D-60; D-60 unchanged.
3. `PlannerRoot` positional call in App.kt: thread `versionName` in the matching slot (or named).
4. `PlannerText.versionLabel` goes in the function section with a Profile/D-75 comment.
5. V1_SPEC AC-TF11 amended, tags `(H, D, M)`. README:160 update is mandatory.
6. Manual acceptance adds a landscape screenshot scrolled to the bottom (AC-106); original
   wm size/density/font_scale/uimode recorded and restored. Evidence lives in the task's evidence/.
7. Implementer also checks docs/IMPLEMENTATION_PLAN.md and DESIGN.md's implementation-status area
   for Profile wording.

Ownership, interface and verification route are as in revision 001.
