# Session protocol decision record

**Decision: no custom ratchet is approved in this archive.**

The repository currently has P-256 device signing and shared-group AES-GCM encryption. The source does not establish a per-device forward-secret session protocol. A maintained, independently reviewed protocol/library must be evaluated before implementation; vodozemac is an evaluation candidate only, not a selected dependency.

## Required evaluation
- Maintainer activity, security advisories, supported platform and licence.
- Authenticated identity binding and device re-enrollment/revocation.
- Double-ratchet or equivalent forward secrecy/post-compromise recovery properties.
- Multi-device sessions, group-key distribution and rotation semantics.
- Serialization/versioning and published interoperability vectors.
- Android integration, storage requirements, backup/key-loss behavior and memory safety.

## Exit criteria
Named owner, selected library/version, signed decision, threat-model review, licence review, interoperability vectors and negative tests. Until then `ReviewedSessionProtocol` is an injection boundary and production session encryption must fail closed.
