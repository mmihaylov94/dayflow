D010 is complete and frozen.

task-record.mjs now rejects recorder-managed evidence by canonical filesystem path, using native realpath expansion and Windows-only case folding. Case and available 8.3 aliases are checked before hashing, appending records, or modifying views. Distinct case-sensitive POSIX paths remain distinct.

Syntax check passed. No tests, commits, or other files changed. The existing single-writer assumption remains; this is not protection against adversarial filesystem races.
