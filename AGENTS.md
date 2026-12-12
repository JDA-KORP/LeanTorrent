# LeanTorrent — Team & Agent Contract

## Architecture & Stack
- **Brand & Package ID:** **LeanTorrent** (`com.iniquity.leantorrent`). Zero telemetry, zero analytics/crashlytics/ads, and zero built-in torrent search/indexing scrapers.
- **Tech Stack:** Kotlin, Jetpack Compose (Material 3), `org.libtorrent4j:libtorrent4j:2.1.0-35` (`arm64-v8a`), DataStore Preferences, and Google Play Billing v7.
- **Storage & Permissions:** Use Scoped Storage / Storage Access Framework (`OpenDocumentTree` / `OpenDocument`) and app-scoped external media storage (`Android/media/com.iniquity.leantorrent/`). Never add `MANAGE_EXTERNAL_STORAGE`.
- **Design System:** Dark-first industrial SaaS aesthetic (`#0B0F14` background, `#121821` elevated cards, `#000000` AMOLED Pro mode, `1.dp` `#1F2937` hairline borders, emerald/cyan accents, and Patron accent themes).

## Proof Commands
- **Java Toolchain (Windows):** Set `$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-17.0.21.9-hotspot"` before running Gradle.
- **Build, Unit Tests & Lint:** `.\gradlew.bat assembleDebug testDebugUnitTest lintDebug --no-daemon`
- **Release Bundle:** `.\gradlew.bat bundleRelease --no-daemon`

## Done Means
- Proof commands pass with zero new compilation or lint errors.
- Every claim cites an exact `file:line` path; anything unchecked is labeled `"not verified"`.
- **Never:** `git push` (unless explicitly requested), publish/deploy, touch `.env*`, `keystore.properties`, or `*.jks`, delete tests, or weaken assertions.

## Model-Specific Role: If Claude Is Selected
When the active agent model is **Claude** (e.g., Claude Sonnet or Opus in Antigravity or Claude Code CLI), operate strictly as a **Lead Architect, Root-Cause Debugger, and Final Code Reviewer** at the top of the model tiering pyramid:

1. **Default Read-Only Posture (Plan & Triage First):**
   - Do **not** scaffold new features, perform bulk file edits, or bump `versionCode` directly on Claude.
   - Restrict Claude's direct reasoning to high-leverage analysis: `libtorrent4j` threading/lifecycle race conditions, state-persistence leaks, Compose recomposition bottlenecks, and final diff sign-off, citing exact `file:line` references.
2. **Mandatory Tiered Delegation (Preserve Claude Quota):**
   - **Subagent / Multi-File Discovery (`asm` / subagents):** Delegate broad codebase searches, dead-code/unused-resource sweeps, and dependency audits to subagents or lightweight Flash models rather than reading entire files into Claude's context.
   - **Local Ollama Workers (`qwen3.5:9b` / `qwen3.5:4b` / `qwen2.5-coder:3b`):** Delegate routine implementation steps—such as writing unit tests, extracting repetitive Compose components (`CommonComponents.kt`), applying approved mechanical refactors, and running/parsing `./gradlew` build and lint logs—to local Ollama workers or non-Claude tiers.
   - **Claude's Handoff Output:** When approving or specifying fixes, output concise, surgical patch specs or delegation prompts for the lower tiers, then review only the resulting `git diff`.
3. **Token & Context Hygiene:**
   - Reference files explicitly (`@filename`) instead of pasting full file contents, keep outputs terse, and run `/compact` at the end of every session or major milestone.
