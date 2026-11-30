# Branch protection evidence

**Checked:** 2026-11-30  
**Branch:** `main` at `837add64dd9d9f663491a6377867ad3c9d69f767`

## Observed repository state

- GitHub's branch object reports `protected: false` for `main`.
- The repository rulesets endpoint returned an empty list; the same query with `includes_parents=true` also returned an empty list.
- The branch-protection details endpoint returned HTTP 403 to the connected integration because it lacks the required administration access. Therefore, legacy branch-protection details and bypass actors could not be inspected or changed here.
- Based on the visible branch/ruleset responses, no required CI gate is currently enforced for `main`. Do not infer protection from successful PR workflows alone.

## Required administrator action

Configure and record a `main` ruleset that requires pull requests, blocks force-push and branch deletion, and requires the following exact CI checks before merge:

- `Typecheck and production build (Node 22)`
- `Offline infrastructure and roadmap validation`
- `Android debug APK and instrumentation tests`
- `vodozemac-host-and-android`

Also record the reviewer/bypass policy and confirm that stale approvals are dismissed when the head changes. Attach a dated settings export or screenshot and identify the reviewer. This repository configuration was **not changed** by the current integration.
