D005 complete; implementation is stable again.

- Evidence uses {path, algorithm: "sha256-utf8-lf-v1", sha256}.
- Hashing rejects invalid UTF-8 and normalizes CRLF to LF; files remain unchanged.
- Missing/unknown hash modes are rejected.
- Generated-view markers accept LF and CRLF.

Syntax check passed. No tests or other files changed. Tester and coordinator received the updated contract.
