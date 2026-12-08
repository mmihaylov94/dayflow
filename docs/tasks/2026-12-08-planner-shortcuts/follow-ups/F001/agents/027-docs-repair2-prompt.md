F001 repair round 2 of 2 (final). APPLY mode. See follow-ups/F001/agents/023-reviewer-closure-result.md, Nit 2, and decisions/001-review-dispositions.md, round 2.

Own only these files:
- docs/ARCHITECTURE.md
- docs/DECISIONS.md
- docs/V1_SPEC.md
- docs/DESIGN.md

Add one omission everywhere the guard's coverage is listed: the full-width strip beside a sheet's drag handle, about 380 × 48 dp on a 412 dp window, is not guarded. A second finger there does not cancel a month or week swipe, and nothing there is tappable. Making the guarded slot full width would widen Material3's tap, tooltip and focus bounds, so that is pending owner review.

Places to change:
- ARCHITECTURE.md:94
- DECISIONS.md:82 (D-74) and :113 (P-34 limitation 35)
- V1_SPEC.md:332 (AC-TF63)
- DESIGN.md:173, which currently says only "not the scrims": also add the top inset strip there, matching the other docs.

Keep each addition to a clause. Do not claim anything else changed. Report the exact changed sentences.
