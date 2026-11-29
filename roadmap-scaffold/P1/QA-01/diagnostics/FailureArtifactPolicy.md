# Failure artifact policy

For each failed task, preserve: command, working directory, archive/source hash, tool versions, exit code, relevant stdout/stderr, test names and sanitized crash/logcat excerpts. Upload only the smallest reproducible artifact; redact secrets, keys, message bodies, device identifiers, tokens and personal data.

A test skipped because its SDK/dependency is absent must be reported as NOT RUN, not PASS. A Kotlin stub compilation is a syntax/type-shape check and must not be labelled an Android build. Keep successful and failed artifacts with the same run ID for auditability.
