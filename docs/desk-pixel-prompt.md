# Prompt for Gemini: Pixel on the phone (LED mirror + Pixel look)

Paste everything between the lines into Gemini, started in `~/desk-panel`. If your Gemini can't
read files, paste `docs/desk-pixel-plan.md` right after it.

---

You are working in the git worktree `~/desk-panel` (branch `feat/desk-panel` of the LOY Studio
repo). LOY Studio's Android app (`mobile/android`) has a native Desk part in the `:desk` module
(LOY Desk). Your task: add two things on the phone:

1. an **LED mirror** card that shows the same 64×64 animation the LED panel plays right now, with
   square pixels (also on browser displays at `/display`);
2. a **Pixel look** switch in Settings: a retro LED-style desk screen with a pixel clock.

First read `docs/desk-pixel-plan.md` completely, then `docs/desk-os.md`. The hub already sends what
the LED plays (`led.preview` in every `state` message) and the phone already parses it, so this is
mostly UI. Then:

1. Do step 0 first: the uncommitted meeting-notes work touches the same files. Finish and commit it
   on its own (tests green), or stop and ask me. Never mix it into the pixel commits.
2. Follow steps 1 to 4 in order. After each step run the Python tests
   (`~/loy-studio/.venv/bin/python -m pytest -q tests/`) and the Android build
   (`cd mobile/android && ./gradlew -Dorg.gradle.java.home=<path to a JDK 21+> :desk:testDebugUnitTest :app:assembleDebug`),
   then commit (`feat(desk-os): …` for Python/web, `feat(desk): …` for Android).
3. Write the tests the plan lists. Keep every existing test green.
4. Don't change Kotlin (1.9.25), AGP, Compose versions, minSdk or `capacitor.settings.gradle`. No new
   libraries (no Coil, Glide or font packages) and no external images: use `ImageDecoder`,
   `BitmapFactory` and a built-in 5×7 bitmap font.
5. The card id `led` must be the same in `app/desk_layout.py`, `hub/Cards.kt`, `host/HostLayout.kt`
   and `app/static/display.js`.
6. Commits use my git identity only: no `Co-Authored-By` lines, no "Generated with" lines.
7. Never install, reinstall, force-stop or clear LOY Studio on my phone. Use `emulator-5554`. Never
   grant permissions yourself.
8. UI text: plain, short English.
9. If a step can't be done as written, stop and tell me; don't invent a different design.
10. At the end report: what works (commands run and results), screenshots of both looks, what you
    couldn't check (the real LED panel, my phone), and the commit list.

Start with step 0.

---
