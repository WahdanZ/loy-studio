# ADR-003: Semantic-First Adaptive Touch Bar & Separate Experimental Mirror Investigation

- **Date:** 2026-12-02 (Updated after P0 Approval)
- **Status:** Approved
- **Context:** Target Mac is `MacBookPro18,3` (14-inch M1 Pro, no physical Touch Bar) running `macOS 26.0` and `Xcode 26.3`. Apple's `NSTouchBar` is app-owned with no documented public cross-app mirror or input injection API; `DFRFoundation.framework` is private; `sindresorhus/touch-bar-simulator` is discontinued.
- **Decision:**
  1. **Primary Production Architecture (Semantic Controls):** Driven by event-driven `NSWorkspace` foreground bundle observation → explicitly authorized Accessibility (`AXUIElement`) metadata → curated application profiles → application-specific integrations → dynamic semantic action descriptors → persistent user-defined pinned actions → strict `context_revision` stale-context rejection.
  2. **Separate Experimental Native Mirror Investigation:** Retain an isolated, off-by-default experimental research track (`LOY_EXP_TOUCHBAR_MIRROR=0`) to test actual feasibility on `MacBookPro18,3` / `macOS 26.0` (evaluating Xcode 26.3 simulator behavior, historical OSS approaches, and Apple APIs) and document real experimental results and limitations rather than assuming outcomes.
  3. **Hard Security Invariants:** Never disable SIP, weaken macOS security, or ship private API dependencies in the production application.
- **Consequences:** Production Adaptive Touch Bar ships reliably on all Apple Silicon Macs, independent of any experimental Touch Bar mirror outcome.
