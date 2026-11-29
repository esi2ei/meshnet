# npm lockfile review

**State: blocked until genuine registry metadata/lockfile is available.**

Generate `package-lock.json` with the declared Node/npm version on a trusted provisioned host; review every resolved URL, integrity hash, optional/native package and transitive version. Then collect the exact npm cache or `node_modules` from that lock.

Acceptance:
```sh
npm ci --offline
npm run lint
npm run build
```
The lockfile must be committed as source and verified with `npm ci`; a hand-written lockfile or offline empty cache is not acceptable.
