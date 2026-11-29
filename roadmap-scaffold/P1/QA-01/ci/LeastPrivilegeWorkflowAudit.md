# CI least-privilege workflow audit

Source review baseline: workflow permissions should be explicitly minimal; build/test jobs must not receive write access to contents, packages or deployments unless the named job requires it. Pull-request jobs must not expose secrets to untrusted fork code.

Audit triggers, `pull_request_target`, reusable workflow inputs, artifact provenance, checkout ref, token permissions, release tags, concurrency and deployment protection. Record each job's permission map and reviewer. Source inspection does not prove a successful workflow execution.
