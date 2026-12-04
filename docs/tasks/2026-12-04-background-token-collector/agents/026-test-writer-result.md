# D026 result — dayflow-test-writer W-tests (sixth assignment; CI test-bug repair)

Runtime ID aed3dde0f00325966. Completed ~08:34Z. Runtime-reported 121849 ms, 4 tool uses; subagent_tokens 236046
(final-request figure). Saved verbatim.

---

I fixed the failing test so its casing expectation depends on the host platform, and it now passes locally on Windows. The Linux result is unverified. I can't run Linux here, so the hosted Linux job is the evidence for that branch.

**Diff (`tools/workflow/collector.test.mjs`, 7 insertions, 2 deletions):**
- **Line 2599:** the test title now ends "…and casing counts on POSIX hosts only". It previously said "the casing may differ".
- **Lines 2617-2620:** the final `cased` assertion is now a platform branch.
  - On win32, the upper-cased task is ours, so install removes it (the old assertion).
  - Elsewhere, an upper-cased path is a different path, so the task stays registered.
  - A comment explains the case-sensitivity rule.
- **Unchanged:** the sibling-prefix (`install2`) and dashed (`install-old`) assertions.

The product's ownership check (`mentionsPath` in `collector.mjs`) uses the host platform, not the fake `win32` platform the in-process tests inject. That is why the condition is `process.platform`.

**Other platform assumptions:** none to fix. I grepped both test files for case folding and `win32` uses.
- Every other path-casing or Windows-only expectation is already guarded by `process.platform`. That includes the `pathKey` casing test, the POSIX `mentionsPath` assertions, the lock I/O-error test and the default-location computations.
- The `mentionsPath(..., 'win32')` calls pass the platform explicitly and use `win32.resolve`, so they behave the same on any host.
- `collector-lifecycle.test.mjs` is unchanged.
- This agrees with the hosted run, where this was the only Linux failure.

**Checks (Windows, local):**
- `node --test tools/workflow/collector.test.mjs`: 123 tests, 123 pass, 0 fail, 0 skipped.
- The target test alone passes.
- `node tools/workflow/validate.mjs`: exit 0.

**sha256 after the edit:**
- `tools/workflow/collector.test.mjs`: `fe2722435928bc0be9bb1f2740b2c553df5575fefe9e21fe6c90a9b9d43d3715`
- `tools/workflow/collector-lifecycle.test.mjs`: `428c5b566ff815b909e2f8c71e59c3f142eda2fcf94e54e32caa21e2f9910c6c` (unchanged)
