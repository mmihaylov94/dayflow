Assignment: D033, dayflow-plan-critic, W-critic, replacement (prior runtime adae245b6af857df6 belongs to an earlier session), phase critique (prompt 003).
Goal and done condition: Independently critique the finalized plan docs/tasks/2026-12-05-android-redesign/plans/004-final-ref.md (→ agents/032-planner-result.md) against prompts/003.md and the actual code. Return prioritized, actionable findings with evidence. Budget: at most 12 read/search tool calls, and reserve turns for the report. Report unverified claims as gaps.
Focus:
(a) Is any requirement in prompt 003 missing or weakened? Examples: "Retry succeeds once"; data preserved; Notes = valid title + 10,001 characters; Category = scripted repository rejection; focus; the complete visible error; Cancel and Save reachable at 200% landscape with Gboard open; RTL reconciliation; failure injection kept out of production; screenshots and failures recorded on the PR; TalkBack left pending.
(b) Feasibility and risk of the harness design: KMP androidDeviceTest wiring with commonTest visibility (AGP 9.4.1, Compose Multiplatform 1.13.0, see apps/mobile/gradle/libs.versions.toml), the test-only host activity versus MainActivity fidelity, wiring `check` to the device-test assemble task (CI impact), and the risk of the production APK containing test code.
(c) Whether the assertions really prove the claims. Examples: clipped-vs-unclipped bounds, IME top, `input tap` reachability, and the V2 IME-closed caveat against "with Gboard open".
(d) Overengineering: anything the owner's request does not need.
State: branch feat/2026-12-05-android-redesign at 8d9b8ea, clean. Owner answer Q5: commit curated PNGs under evidence/p003/.
Ownership: READ ONLY. Checks: NO COMMANDS.
Return: outcome, numbered findings (severity blocker/major/minor, evidence, suggested fix), gaps, next action.
