# Local companion security review

**State: review specification populated; actual security review pending.**

Review the Android local companion/WebView boundary for: origin allow-listing, WebViewAssetLoader origin, JavaScript bridge method allow-list, caller/frame origin checks, message size limits, exported activities/receivers/services, intent validation, file URI handling, local HTTP binding and authentication, cleartext policy, clipboard/notification exposure and debug-only endpoints.

Required evidence: manifest export table, bridge-method inventory, test proving untrusted origins cannot invoke privileged methods, local-server bind address and authentication trace, release-vs-debug configuration diff, and an independent reviewer sign-off. Do not mark the review passed based only on source presence.
