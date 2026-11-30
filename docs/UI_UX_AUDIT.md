# MeshNet UI/UX audit and design decisions

**Date:** 2026-11-30  
**Scope:** Android APK launcher identity, bundled React/WebView dashboard, navigation and Android JavaScript bridge coverage.

## Baseline findings

- The WebView header used a generic activity glyph while Android used a separate circular hexagon/medical-cross mark. Web colors were near-black/cyan while Android resources declared navy/teal.
- The 1,673-line device workspace exposed six task sections. On narrow screens its six-column navigation compressed labels; several secondary labels and metadata were rendered at 9–11 px. Inputs and buttons frequently used 40–44 px minimum heights.
- The Kotlin bridge and TypeScript NativeBridge declaration both contained 82 methods. The component called 80 methods directly; the application shell called getRuntimeStatus, while getOfflineWalletAddress was a redundant read path without a user-visible action.
- Advanced group, trust, arbitration, relay and settlement controls were already surfaced in the Group / Wallet / Network areas. The main issue was discoverability and density, not a need to duplicate service implementations.

## Online and platform references

- Android core quality guidance emphasizes consistent Android interaction patterns, clear state feedback and adaptive quality: https://developer.android.com/docs/quality-guidelines/core/core-app-quality
- Android accessibility guidance recommends at least 48 dp touch targets, 4.5:1 contrast for ordinary text, and meaningful descriptions for non-text controls: https://developer.android.com/design/ui/mobile/guides/foundations/accessibility
- Android large-screen guidance favors adaptive layouts, navigation rails/drawers and multipane content: https://developer.android.com/guide/topics/large-screens/user-interface
- Tailscale's device/admin interface groups device identity, connectivity and access management in a central operational console: https://tailscale.com/docs/features/client/device-web-interface and https://tailscale.com/docs/reference/user-roles

The implementation borrows these interaction principles without copying another product's branding or implying MeshNet has hosted coordination or operational guarantees it does not provide.

## Changes in this pass

- Introduced one MeshNet mesh-node mark for the web favicon/header and Android adaptive launcher icon; aligned core colors around navy and teal.
- Prioritized device controls above telemetry on phone-sized viewports while retaining a side-by-side console on wide displays.
- Reflowed navigation from six compressed columns to a 3-column phone layout and six-column wide layout; added an icon, accessible name and task summary for each section.
- Increased secondary text sizing and established a 48 px minimum for dashboard controls; improved focus treatment and page contrast.
- Added an explicit offline-wallet address refresh action so the read API is also accessible from the wallet screen.
- Added tools/verify_ui_feature_coverage.py to fail when Kotlin bridge methods, TypeScript declarations, UI calls or navigation panels drift apart. The verifier is part of the offline validation entry point.

## Verification boundary

Static bridge/navigation verification checks the source-level contract, not the usability of actual Android interactions. The React production build, APK packaging, Android TalkBack review, measured color contrast, small/large-screen device review and physical-device usability checks require exact-head CI and device evidence. No source-only check is described as physical-device or release acceptance.
