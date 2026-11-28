# Prompt for Gemini: Remote mode and the role picker

Paste everything between the lines into Gemini, started in `~/desk-panel`. If your Gemini can't
read files, paste `docs/desk-remote-plan.md` right after it.

---

You are working in the git worktree `~/desk-panel` (branch `feat/desk-panel` of the LOY Studio
repo). LOY Studio's Android app (`mobile/android`) has a native Desk part in the `:desk` module
(LOY Desk). Your task: add the **role picker** (Display / Remote / Host, with Host as "Coming
soon") and **Remote mode**, where a phone controls a desk hosted by LOY Studio on the Mac. The Mac
grants remote rights; a remote can never change what deck buttons run, grant rights, or remove
another remote.

First read `docs/desk-remote-plan.md` completely, then `docs/desk-os.md` for the protocol. Then:

1. Follow the plan's 5 steps in order. After each step run the Python tests
   (`~/loy-studio/.venv/bin/python -m pytest -q tests/`) and the Android build
   (`cd mobile/android && ./gradlew -Dorg.gradle.java.home=/Users/ahmedwahdan/Library/Java/JavaVirtualMachines/openjdk-22.0.2/Contents/Home :desk:testDebugUnitTest :app:assembleDebug`),
   then commit (`feat(desk-os): …` for Python/web, `feat(desk): …` for Android).
2. Write the Python tests the plan lists. Keep the existing 80 tests green.
3. Don't change Kotlin (1.9.25), AGP, Compose versions or `capacitor.settings.gradle`.
4. Commits use my git identity only: no `Co-Authored-By` lines, no "Generated with" lines.
5. Never install, reinstall, force-stop or clear LOY Studio on my phone. Use `emulator-5554`.
   Never grant permissions yourself.
6. UI text: plain, short English.
7. If a step can't be done as written, stop and tell me; don't invent a different design.
8. At the end report: what works (commands run and results), what you couldn't check, the
   commit list.

Start with step 1 (the remote role in the Python hub, with tests).

---
