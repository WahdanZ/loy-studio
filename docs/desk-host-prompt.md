# Prompt for Gemini: Host mode (a phone runs the desk)

Use this **after** Remote mode is done. Paste everything between the lines into Gemini, started in
`~/desk-panel`. If your Gemini can't read files, paste `docs/desk-host-plan.md` right after it.

---

You are working in the git worktree `~/desk-panel` (branch `feat/desk-panel` of the LOY Studio
repo). LOY Studio's Android app (`mobile/android`) has a native Desk part in the `:desk` module
(LOY Desk) with a role picker (Display / Remote / Host). Your task: build **Host mode**, so a phone
runs the desk with no Mac: other phones and browsers join it, and it runs scenes, the focus timer,
layouts, the phone-side rules, alerts and the LED panel (in-process through `DisplayHub`).

The Mac hub in Python is the reference. **The protocol must stay identical**, so the existing
phone client (`hub/HubClient.kt`) and browser display (`app/static/display.js`) work against a
phone host without changes.

First read `docs/desk-host-plan.md` completely (it has the design decisions already made: NanoHTTPD
2.3.1 + its WebSocket module on port 18420, assets copied from `app/static/`, what a phone host
can't do). Then read `docs/desk-os.md`, `app/desk_os.py`, `app/desk_layout.py`,
`app/desk_rules.py` and the Desk OS tests in `tests/`. Then:

1. Follow the plan's 5 steps in order. After each step run
   `cd mobile/android && ./gradlew -Dorg.gradle.java.home=/Users/ahmedwahdan/Library/Java/JavaVirtualMachines/openjdk-22.0.2/Contents/Home :desk:testDebugUnitTest :app:assembleDebug`
   and commit (`feat(desk): …`).
2. Port behavior faithfully and write the Kotlin unit and integration tests the plan lists. Never
   store a display token, only its SHA-256 hash.
3. Don't change Kotlin (1.9.25), AGP, Compose versions, `capacitor.settings.gradle`, or the Python
   hub.
4. Commits use my git identity only: no `Co-Authored-By` lines, no "Generated with" lines.
5. Never install, reinstall, force-stop or clear LOY Studio on my phone. Use `emulator-5554`.
   Never grant permissions yourself.
6. UI text: plain, short English.
7. If a step can't be done as written, stop and tell me; don't invent a different design.
8. At the end report: what works (commands run and results), what you couldn't check (for example
   real-phone Bonjour and the LED panel), and the commit list.

Start with step 1 (the Kotlin hub core, with tests).

---
