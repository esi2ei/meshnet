# MeshNet — AI-assisted UI/UX redesign research and implementation plan

**Date:** 2026-12-01  
**Scope:** Android APK dashboard implemented in React/Vite and hosted in the local Android WebView.  
**Working branch:** `fix/ui-ux-redesign-20261201`

## Executive decision

MeshNet does not need an AI chatbot embedded in the product to solve its current UI/UX problem. The immediate issue is an AI-generated interface that grew around implementation details instead of the user's primary jobs. The correct response is a human-directed, AI-assisted redesign: use AI to accelerate source inspection, alternatives, copy editing, consistency checks and regression scaffolding; keep product priorities, interaction decisions, security semantics and release acceptance under human review.

The redesign must preserve the offline-first behavior and the existing Android/Kotlin/Rust/JNI/React bridge. No cloud dependency, remote font, analytics, AI API call or additional permission is introduced by this work.

## Source-based diagnosis

The prior dashboard had several discoverability and information-architecture problems visible in source:

1. `PhoneWorkspace.tsx` was a single ~1,900-line component combining navigation, state, forms and every feature panel.
2. Eight destinations (Home, Settings, Network, Messages, Group & safety, Library, Wallet and Activity) were presented as a dense grid. All destinations appeared to have equal priority even though most people arrive to start a mesh, message someone or share a file.
3. The Home screen used a long getting-started checklist, a second directory explaining every tab, and a glossary. It described the product instead of helping users take the next useful action.
4. Runtime status was repeated in several blocks, and technical/security diagnostics were placed close to everyday actions. The result increased scanning effort and made the dashboard feel like an engineering console.
5. The styling mixed multiple nearly-black surfaces, borders, accent colors and compact copy. Repeated utility-class styling did not create a consistent visual hierarchy across feature areas.

These are source observations, not results from moderated user research. No user interview, task-completion study or physical-device usability session is claimed.

## Research findings: where AI helps UI/UX designers

### 1. AI is an accelerator, not the product designer

A 2025 systematic literature review analyzed 83 empirical studies of AI-enabled UX tools. The research found that AI was most often used to improve efficiency in evaluation-related activities, with additional use in ideation, prototyping and user simulation. It also identified the risks of automation overreliance and technology-first design that does not involve designers. The practical implication for MeshNet: use AI to expand options and inspect consistency, but do not delegate user needs, feature prioritization, trust decisions or usability acceptance to generated output.

Source: [Designing With AI: A Systematic Literature Review (2025)](https://onlinelibrary.wiley.com/doi/full/10.1155/ahci/3869207).

### 2. Use real design context, not one-shot prompts

Figma documents AI-assisted workflows for exploring and refining designs, creating editable first drafts, prototyping and getting context-aware feedback from actual selected frames/components. Its own guidance describes AI feedback as a starting point rather than a replacement for expert review. For MeshNet, a design prompt should include the real user task, screen size, existing component system, feature/security boundaries and the current source—not merely ask for a "modern dashboard".

Sources: [Figma AI overview](https://help.figma.com/hc/en-us/articles/23870272542231-Get-started-with-Figma-AI), [Figma AI design feedback](https://www.figma.com/solutions/ai-design-feedback-agent/).

### 3. Evaluate the interaction, not only the screenshot

Nielsen Norman Group's usability heuristics emphasize visibility of system status, natural language, consistency, error prevention, recognition rather than recall, and minimalist design. MeshNet especially needs clear separation between:
- local mesh session state;
- optional online integration state;
- group encryption readiness;
- experimental delivery readiness;
- user-visible action results.

These states must never be merged into a single green "secure/connected" badge. A missing receipt is not proof that a peer is offline, and optional E2EE is not implicitly active.

Source: [10 Usability Heuristics for User Interface Design](https://www.nngroup.com/articles/ten-usability-heuristics/).

### 4. Adapt navigation to the device

Android's responsive navigation guidance recommends adapting navigation to available window size; compact windows should not simply reuse an expanded-screen navigation pattern. The product should keep primary everyday tasks obvious on phones, while advanced destinations remain discoverable without taking over the Home screen.

Source: [Android adaptive navigation patterns](https://developer.android.com/design/ui/mobile/guides/layout-and-content/layout-and-nav-patterns).

### 5. Accessibility is a design constraint

WCAG 2.2 includes a 24×24 CSS-pixel minimum target criterion with defined exceptions and a visible-focus requirement. Android's platform guidance is commonly more generous for touch interaction; MeshNet's existing 48px control floor should therefore remain a project invariant rather than be reduced to the WCAG minimum. Contrast, focus, reduced motion, readable text and TalkBack semantics need both source-level and device-level validation.

Sources: [WCAG 2.2](https://www.w3.org/TR/WCAG22/), [W3C Target Size (Minimum)](https://www.w3.org/WAI/WCAG22/Understanding/target-size-minimum.html), [Android accessibility guidance](https://developer.android.com/design/ui/mobile/guides/foundations/accessibility).

## Design direction

The product should feel like a calm, trustworthy local-network utility—not a debug console.

### Information architecture

- **Primary navigation:** Home, Messages, Network and Files.
- **More menu:** Group & safety, Wallet, Settings and Activity.
- The four common destinations remain directly visible; secondary and administrative tools remain available and are not deleted.
- Home is a task-oriented status dashboard, not a feature catalogue.
- Network configuration remains the place for starting/stopping the local mesh and configuring radio/IP options.
- Advanced protocol, governance, arbitration, settlement, delivery evidence and recovery controls remain behind clear disclosures within their current feature areas.

### Home screen

The redesigned Home screen provides:
- one clear headline based on the actual local mesh state;
- one primary next action (set up or manage the mesh);
- four shortcuts to Messages, Files, Group & safety and Wallet;
- a compact connection-readiness summary;
- one collapsed "How MeshNet works" explanation.

### Visual system

- Light, neutral page canvas with white content surfaces; deep navy/teal reserved for the brand and primary network action.
- A single consistent card/border/radius/spacing language across the dashboard.
- Status colors have meaning and readable text; color is never the only status signal.
- Body and helper copy must remain legible on a phone; controls keep the 48px minimum target already enforced by the project.
- Narrow screens use one-column content layouts; expanded screens use multiple columns where content benefits from them.
- Focus indicators and reduced-motion behavior are explicit.

## Changes in this implementation pass

- Replaced the eight-button primary navigation grid with four high-frequency destinations and an accessible More menu for the other four.
- Rebuilt Home around the real mesh state, a primary network action, task shortcuts and concise device status.
- Replaced the old tab directory and long first-screen glossary with a collapsed explanatory disclosure.
- Added one visual system for the app shell, status summaries, navigation, shortcuts and feature-panel styling.
- Kept the existing native bridge methods, event handling and feature panels in place. No network/protocol schema or persistence code was changed.
- Kept the browser preview explicitly labelled as a preview; it does not pretend to control local radios.

## AI-assisted design workflow to use going forward

1. **Observe:** inspect the actual React/Kotlin UI, bridge contract and device screenshots. Separate source facts from assumptions.
2. **Define tasks:** identify the top user jobs and their prerequisites before arranging components.
3. **Generate alternatives:** ask AI for at least two information-architecture and visual alternatives using the real product constraints.
4. **Critique with evidence:** evaluate each alternative against Nielsen heuristics, WCAG, Android adaptive guidance and MeshNet's security truth statements.
5. **Implement incrementally:** change one user journey or shared component at a time; preserve bridge signatures and feature access.
6. **Verify:** run typecheck/build, source-level UI invariants and focused Android regressions. Use CI for APK and emulator checks.
7. **Validate with people:** perform moderated task tests on a small and a large Android screen; record completion, time, errors, confusion and participant quotes. AI-generated personas and simulated users may help prepare scenarios but do not count as real user evidence.
8. **Iterate:** fix the highest-severity observed blocker first, then repeat only the affected tests plus the project CI gates.

## Acceptance checklist

- [ ] Every existing feature remains reachable.
- [ ] No React action is relabelled as successful without the native result.
- [ ] No optional online integration, global bridge or experimental protocol is silently enabled.
- [ ] The Home screen explains what is happening and what the user can do next.
- [ ] Navigation works at 320px width and on expanded screens without clipped labels or horizontal scrolling.
- [ ] Interactive controls meet the project's 48px floor; focus and keyboard states are visible.
- [ ] Contrast and text scaling are reviewed; TalkBack is exercised on an Android device.
- [ ] Node typecheck and production build pass; exact-head CI packages and signs the APK and runs API 36 instrumentation.
- [ ] Human usability testing is completed before calling the redesign accepted.
- [ ] Physical Android device, OEM/radio lifecycle and TalkBack results are recorded separately from emulator CI.

## Known validation limits

The source changes and static accessibility markers do not prove that the visual result is good on every OEM, display density, font scale or accessibility service. This branch needs exact-head CI, APK inspection on a phone-sized screen and a larger screen, TalkBack review, and short task-based user testing. No user testing or physical-device acceptance is claimed by this document.


## Accessibility implementation follow-up — 2026-12-01

A source-level pass after the first redesign commit found that some newly introduced helper labels fell below the project's 12 px dashboard text floor, and the collapsed Home help summary overrode the 48 px touch-target invariant. The implementation now enforces a 12 px minimum for CSS pixel font declarations and a 48 px minimum for that summary; the offline verifier rejects regressions.

The More toggle synchronizes its open-state ref synchronously to avoid a fast Android system-Back race. Both Escape and Android Back close the menu and restore keyboard focus to the toggle. Selecting a secondary destination also returns focus to the More toggle after the section updates. API 36 instrumentation now verifies that behavior while More is open, then reopens it to validate More → Settings → Home.

The More toggle announces which secondary destination is active, each More item exposes `aria-current`, and Escape closes the menu and returns keyboard focus to the toggle. The Android system-Back instrumentation now uses the redesigned More-menu flow rather than selectors from the removed eight-destination grid.

This improves source-level accessibility and test alignment; it does not replace TalkBack, display/font-scale testing, device inspection or moderated user sessions. Exact-head API 36 CI remains the automated acceptance gate, and human UX acceptance remains pending.


The accessibility follow-up also recalibrates muted text colors for the new light surfaces. Source calculations found that several inherited secondary labels did not meet 4.5:1; those tokens are now darker, and the offline verifier computes contrast ratios for representative dashboard text/background pairs. This is not a claim that every dynamic/conditional color has been fully audited in a rendered Android UI.
