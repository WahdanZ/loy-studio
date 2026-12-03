# LOY Studio — 64×64 Pixel Animation & Mode Catalog (P7)

All 37 native 64×64 modes defined in `app/pixel_display/renderer.py` (`PIXEL_MODE_CATALOG`). Native 64×64 PNGs and animated GIFs are stored in `docs/next-generation/evidence/p7/{native_64x64,gifs}/`, with 4× nearest-neighbor contact sheets in `docs/next-generation/evidence/p7/gallery_*.png`.

| Category | Mode ID | Label | Frames / Delay | Transient Auto-Restore | Privacy-Safe |
| :--- | :--- | :--- | :---: | :---: | :---: |
| **Clocks (8)** | `clock.minimal` | Minimal Digital | 4 / 500 ms | Persistent | Yes |
| | `clock.editorial` | Editorial Stacked | 4 / 500 ms | Persistent | Yes |
| | `clock.analog` | Precision Analog | 4 / 500 ms | Persistent | Yes |
| | `clock.retro` | Retro Terminal | 4 / 450 ms | Persistent | Yes |
| | `clock.binary` | BCD Binary | 4 / 500 ms | Persistent | Yes |
| | `clock.weather` | Clock + Weather | 6 / 320 ms | Persistent | Yes |
| | `clock.night` | Red Night Clock | 2 / 800 ms | Persistent | Yes |
| | `clock.focus` | Focus Countdown | 4 / 500 ms | Persistent | Yes |
| **Developer (7)** | `dev.running` | Tests Running | 8 / 140 ms | Active task | Yes |
| | `dev.progress` | Task Progress | 8 / 160 ms | Active task | Yes |
| | `dev.passed` | Tests Passed | 8 / 130 ms | 7.0 s → restore | Yes |
| | `dev.failed` | Tests Failed | 8 / 130 ms | 8.0 s → restore | Yes |
| | `dev.cancelled` | Task Cancelled | 4 / 180 ms | 5.0 s → restore | Yes |
| | `dev.waiting` | Dev Waiting | 6 / 240 ms | Persistent | Yes |
| | `dev.attention` | Dev Attention | 8 / 150 ms | 8.0 s → restore | Yes |
| **AI Agent (5)** | `agent.working` | AI Working | 8 / 140 ms | Active session | Yes |
| | `agent.waiting_input` | AI Waiting Input | 8 / 170 ms | Active session | Yes |
| | `agent.review_required` | AI Review Required | 8 / 160 ms | 8.0 s → restore | Yes |
| | `agent.completed` | AI Completed | 6 / 140 ms | 6.0 s → restore | Yes |
| | `agent.failed` | AI Failed | 6 / 140 ms | 8.0 s → restore | Yes |
| **Notifications (5)** | `notif.new` | New Notification | 8 / 130 ms | 6.0 s → restore | Yes (no body/sender) |
| | `notif.priority` | Priority Attention | 8 / 120 ms | 7.0 s → restore | Yes (no body/sender) |
| | `notif.reminder` | Reminder | 8 / 140 ms | 6.0 s → restore | Yes (no body/sender) |
| | `notif.meeting_soon` | Upcoming Meeting | 8 / 140 ms | 8.0 s → restore | Yes (no title) |
| | `notif.dev_failure` | Developer Failure | 8 / 120 ms | 8.0 s → restore | Yes |
| **Focus & Meeting (6)** | `mode.focus` | Focus Session | 4 / 450 ms | Active focus | Yes |
| | `mode.break` | Break Session | 6 / 400 ms | Active break | Yes |
| | `mode.meeting` | Meeting / On Air | 8 / 160 ms | Active meeting | Yes |
| | `mode.recording` | Recording Active | 6 / 180 ms | Active recording | Yes |
| | `mode.available` | Available | 6 / 350 ms | Persistent | Yes |
| | `mode.away_night` | Away / Night | 4 / 600 ms | Persistent | Yes |
| **Media & Weather (3)** | `media.playing` | Music Ambient | 8 / 140 ms | Persistent (ambient bars) | Yes |
| | `weather.day` | Weather (Day) | 6 / 240 ms | Persistent | Yes |
| | `weather.night` | Weather (Night) | 6 / 260 ms | Persistent | Yes |
| **Ambient (3)** | `ambient.aurora` | Calm Aurora | 8 / 180 ms | Persistent | Yes |
| | `ambient.starfield` | Night Starfield | 8 / 220 ms | Persistent | Yes |
| | `ambient.seasonal` | Seasonal Drift | 8 / 200 ms | Persistent | Yes |
