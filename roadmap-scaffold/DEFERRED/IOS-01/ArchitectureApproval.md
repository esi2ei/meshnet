# iOS architecture approval — deferred

**State: DEFERRED.** iOS implementation is not part of the current Android-first acceptance scope.

## Re-entry conditions
1. Android networking, identity, encrypted storage and release architecture are accepted.
2. Cross-platform protocol specifications and interoperability vectors are stable.
3. A threat model covers iOS Keychain/Secure Enclave, background execution, local-network permissions, BLE/Wi-Fi transports and VPN entitlement limitations.
4. An iOS owner and supported OS/device matrix are named.
5. A platform-specific privacy and App Store review is completed.

## Approval record (not yet granted)
- Product owner: NOT RECORDED
- Security reviewer: NOT RECORDED
- Architecture decision: DEFERRED
- Approval date: NOT RECORDED
- Decision reference: NOT RECORDED

Do not infer iOS support from shared Kotlin/domain code or the presence of this document.
