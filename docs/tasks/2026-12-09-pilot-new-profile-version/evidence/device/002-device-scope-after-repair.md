# Device scope after repair round 1

Repaired snapshot fingerprint `39d9af7b7312d67b7f793351d8af933a776accf102585d97dcf678c1cce24891`, compared with the
device-verified snapshot `30e5cc4687316a6c719800112ac9729c62ac94d71e745ff864e8bc4dd44af274` (evidence/002-verification.json,
device run R001 in evidence/device/001-device-acceptance.md) by `fingerprint --compare`:

- changed: `apps/mobile/composeApp/src/commonTest/.../ProfileVersionCaptionTest.kt` (host test only),
  `docs/DECISIONS.md`, `docs/DESIGN.md`, `docs/V1_SPEC.md`;
- no change under `apps/mobile/composeApp/src/commonMain` (the declared device shared path), `androidMain`,
  `androidDeviceTest` or `androidApp`.

The app's UI code and the device tests are byte-identical to the snapshot accepted on emulator-5554, so the device cases
and the manual Android UI acceptance (android-ui) from R001 still describe this build's Profile page. The device scope
for the repaired snapshot is therefore `none` (`no-device-impact`), with the prior evidence as the manifest baseline; the
changed host test runs again through the configured commands. Coordinator decision; reviewed by the independent code
reviewer in the targeted re-review.
