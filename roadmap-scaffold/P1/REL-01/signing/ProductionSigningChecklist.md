# Production signing checklist

- [ ] Product owner approves release scope and package identity.
- [ ] Release keystore generated and held outside repository by accountable owner.
- [ ] Alias/passwords provisioned via secret manager, never committed or placed in ZIP.
- [ ] Key backup/recovery and rotation custody documented.
- [ ] Signed AAB certificate fingerprint verified independently.
- [ ] Debug/test keys excluded from release build.
- [ ] Reproducible build inputs and provenance retained.
- [ ] Store privacy/data safety declaration reviewed.
- [ ] Release owner explicitly approves signing and publication.

**Current state: NOT READY.** No production signing material is present or requested in this offline bundle.
