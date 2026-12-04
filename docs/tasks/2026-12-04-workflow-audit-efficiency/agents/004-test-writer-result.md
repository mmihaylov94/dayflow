D004 preparation complete. Only the two assigned test files changed.

- **3 reporting cases:** strict stop-only classification, separate display/source labels, legacy saved-snapshot compatibility and unchanged measurements.
- **12 recorder/manifest cases:** process timestamps, immutable linked evidence, invalid transitions, legacy adoption/recovery, tampering, path safety, local/remote distinction, manifest changes/validation, filesystem metadata and CLI compatibility.
- Both validator fixtures include the new helper and guide.

**No tests were executed.** Ready for the stable verification assignment. Unix executable-mode coverage skips on Windows; file-symlink coverage skips only when Windows permissions prevent creating one.
