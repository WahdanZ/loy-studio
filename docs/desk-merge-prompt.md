# Prompt for Gemini: merge Desk Panel into LOY Studio's Android app

Paste everything between the lines into Gemini (Gemini CLI or Gemini in Android Studio), started
in `~/desk-panel`. If your Gemini can't read files, paste `docs/desk-merge-plan.md` right after it.

---

You are working in a git worktree at `~/desk-panel` (branch `feat/desk-panel` of the LOY Studio
repo). Your task: merge the standalone Android app **Desk Panel** (`desk-panel/`) into **LOY
Studio's Android app** (`mobile/android`), so there is one app (`io.github.wahdanz.loystudio`) with
two parts: the existing Studio screens, and a new native **Desk** part (home screen, dashboard, app
drawer, settings) that drives the LED panel in-process through `DisplayHub`.

First read `docs/desk-merge-plan.md` completely. It has the facts about both codebases, the rules,
and 7 numbered steps. Then:

1. Follow the steps in order. After each step, build (`./gradlew :desk:testDebugUnitTest
   :app:assembleDebug` in `mobile/android`) and commit with a short message in the style of the
   repo's history (`feat(desk): …`). Stop and tell me if a step can't be done as written; don't
   improvise a different design.
2. Do not change Kotlin (1.9.25), AGP (8.7.2), `capacitor.settings.gradle`, or the Python hub in
   `app/`.
3. Commits use my git identity only. No `Co-Authored-By` lines and no "Generated with" lines.
4. Never install, reinstall, force-stop or clear LOY Studio on my phone. Use the emulator
   `emulator-5554`. Never grant permissions yourself.
5. UI text: plain, short English.
6. Before you start a step, say which step. When everything is done, report: what works (with the
   commands you ran and their results), what you could not check, and the commit list.

Start with step 1 (baseline: `npm ci`, `npm run android`, and a clean build before any change).

---
