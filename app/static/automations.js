/* LOY Studio Unified Automations (Collapsible Rules + Persistent Activity Filter).
 * Vanilla JS on window.LOYUI and tokens.css. Zero inline style= attributes.
 */
(() => {
  "use strict";

  const STORAGE_KEY = "loy_auto_sections_v1";
  const SECTION_IDS = [
    "desk_rules",
    "desk_alerts",
    "schedule_24h",
    "mac_context",
    "live_sources",
    "webhook",
    "hydration",
  ];

  let openState = null; // null until initialized from localStorage or defaults
  let defaultsPending = false; // first visit: open the in-charge sections once real data arrives
  let rulesShell = null; // built once so <details> and child inputs survive 2.5s polls
  let activityFilter = "";
  let activityDom = null; // built once so filter input never loses focus
  let timelineBucket = "all"; // all | upcoming | current | observed
  let latestTimeline = null;
  let timelineFetchAt = 0;
  let latestDevState = null;
  let devFetchAt = 0;
  let latestNotifState = null;
  let notifFetchAt = 0;
  let notifViewMode = "active"; // active | history | prefs
  let notifFilterCat = "all";
  let notifQuery = "";
  let latestDesk = null;
  let latestLed = null;

  function loadSavedOpen() {
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (!raw) return null;
      const parsed = JSON.parse(raw);
      return parsed && typeof parsed === "object" ? parsed : null;
    } catch (_) {
      return null;
    }
  }

  function saveOpenState() {
    if (!openState) return;
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(openState));
    } catch (_) {
      /* restricted storage */
    }
  }

  function initOpenState(s, led) {
    if (openState) return;
    const saved = loadSavedOpen();
    const sched = led && led.schedule_summary ? led.schedule_summary : null;
    const schedActive = Boolean(sched && sched.enabled && sched.active);
    const rulesOn = Boolean(s && s.rules && s.rules.enabled);
    const macCtxOn = Boolean(document.getElementById("ctxEnabled")?.checked && !rulesOn);
    openState = {
      desk_rules: true,
      desk_alerts: false,
      schedule_24h: schedActive,
      mac_context: macCtxOn,
      live_sources: false,
      webhook: false,
      hydration: false,
    };
    if (saved) {
      for (const id of SECTION_IDS) {
        if (typeof saved[id] === "boolean") openState[id] = saved[id];
      }
    } else {
      defaultsPending = true;
    }
  }

  /**
   * First visit only (nothing saved yet): the page is built before the first refresh, so open the section
   * that is in charge once the data is in. Never saved: only the user's own toggles are remembered.
   */
  function applyFirstVisitDefaults(s, led) {
    if (!defaultsPending || !rulesShell || !s) return;
    defaultsPending = false;
    const rulesOn = Boolean(s.rules && s.rules.enabled);
    const sched = led && led.schedule_summary ? led.schedule_summary : null;
    const want = {
      schedule_24h: Boolean(sched && sched.enabled && sched.active),
      mac_context: Boolean(!rulesOn && document.getElementById("ctxEnabled")?.checked),
    };
    for (const [id, open] of Object.entries(want)) {
      if (!open) continue;
      openState[id] = true;
      rulesShell.sections[id].detailsEl.open = true;
    }
    syncExpandAllButton();
  }

  function makeSection(id, title) {
    const { h, icon } = window.LOYUI;
    const metaEl = h("span", { class: "auto-sec-meta" }, "");
    const bodyEl = h("div", { class: "auto-sec-body" });
    const summaryEl = h(
      "summary",
      { class: "auto-sec-summary" },
      icon("i-right", "sm auto-chev"),
      h("span", { class: "auto-sec-title" }, title),
      metaEl,
    );
    const detailsEl = h("details", { class: "auto-section", "data-section": id }, summaryEl, bodyEl);
    detailsEl.addEventListener("toggle", () => {
      if (!openState) openState = {};
      syncExpandAllButton();
      // Opening by code (defaults, deep links) sets openState first; only a real user toggle differs here.
      if (openState[id] === detailsEl.open) return;
      openState[id] = detailsEl.open;
      defaultsPending = false;
      saveOpenState();
    });
    return { id, detailsEl, metaEl, bodyEl };
  }

  function syncExpandAllButton() {
    if (!rulesShell) return;
    const allOpen = SECTION_IDS.every((id) => rulesShell.sections[id].detailsEl.open);
    rulesShell.toggleAllBtn.textContent = allOpen ? "Collapse all" : "Expand all";
  }

  function buildRulesShell(s, led) {
    const mount = document.getElementById("autoDeskRulesMount");
    if (!mount || rulesShell) return;

    initOpenState(s, led);
    const { h } = window.LOYUI;

    const nowText = h("span", { class: "auto-now-text" }, "Checking active engine…");
    const toggleAllBtn = h(
      "button",
      {
        type: "button",
        class: "btn sm ghost",
        onclick: () => {
          const allOpen = SECTION_IDS.every((id) => rulesShell.sections[id].detailsEl.open);
          const next = !allOpen;
          for (const id of SECTION_IDS) {
            rulesShell.sections[id].detailsEl.open = next;
            openState[id] = next;
          }
          saveOpenState();
          syncExpandAllButton();
        },
      },
      "Expand all",
    );

    const topBar = h(
      "div",
      { class: "auto-top-bar" },
      h("div", { class: "auto-now-line" }, h("strong", {}, "Now: "), nowText),
      toggleAllBtn,
    );

    const priorityPolicy = h(
      "div",
      { class: "callout auto-policy" },
      h(
        "div",
        {},
        h("strong", {}, "Priority policy: "),
        "While a Desk rule is active (Meeting → Call → Away → Night → Coding), the 24h time rules below wait; a time rule that starts meanwhile applies once the Desk rule ends. Time rules change only the Desk Panel and show as an LED override. While Desk rules are on, Mac Context auto-switching stays off.",
      ),
    );

    const defs = [
      ["desk_rules", "Desk rules"],
      ["desk_alerts", "Desk alerts"],
      ["schedule_24h", "24h schedule"],
      ["mac_context", "Mac Context"],
      ["live_sources", "Live sources"],
      ["webhook", "Alert webhook"],
      ["hydration", "Hydration"],
    ];

    const sections = {};
    const sectionNodes = defs.map(([id, title]) => {
      const sec = makeSection(id, title);
      sec.detailsEl.open = Boolean(openState[id]);
      sections[id] = sec;
      return sec.detailsEl;
    });

    // Move existing static schedule & routine cards cleanly into their collapsible bodies (once)
    const legacySched = document.getElementById("wsSchedule");
    if (legacySched) {
      const flashCard = document.getElementById("schedFlashCard");
      Array.from(legacySched.children).forEach((child) => {
        if (child.classList.contains("seg-bar")) return;
        if (child === flashCard) return;
        child.classList.remove("card");
        child.classList.add("auto-flat-card");
        sections.schedule_24h.bodyEl.appendChild(child);
      });
      if (flashCard) {
        flashCard.classList.remove("card");
        flashCard.classList.add("auto-flat-card");
        const advWrap = h(
          "details",
          { class: "advanced auto-nested-adv" },
          h("summary", {}, "Experimental · Save schedule to display memory"),
          flashCard,
        );
        sections.schedule_24h.bodyEl.appendChild(advWrap);
      }
    }

    const macCtx = document.getElementById("autoCardMacCtx");
    if (macCtx) sections.mac_context.bodyEl.appendChild(macCtx);

    const wx = document.getElementById("autoCardWeather");
    const tr = document.getElementById("autoCardTransit");
    if (wx || tr) {
      const liveGrid = h("div", { class: "grid-2" });
      if (wx) liveGrid.appendChild(wx);
      if (tr) liveGrid.appendChild(tr);
      sections.live_sources.bodyEl.appendChild(liveGrid);
    }

    const wh = document.getElementById("autoCardWebhook");
    if (wh) sections.webhook.bodyEl.appendChild(wh);

    const hyd = document.getElementById("autoCardHydration");
    if (hyd) sections.hydration.bodyEl.appendChild(hyd);

    const listContainer = h("div", { class: "auto-sections-list" }, ...sectionNodes);
    mount.replaceChildren(topBar, priorityPolicy, listContainer);

    rulesShell = { nowText, toggleAllBtn, sections };
    syncExpandAllButton();
  }

  /**
   * The 24h schedule's on/off from the server summary (refreshed every poll). The page's own switch is only
   * a fallback: it starts out checked in the HTML before the schedule has loaded.
   */
  function scheduleOn(led) {
    const sched = led && led.schedule_summary ? led.schedule_summary : null;
    if (sched && typeof sched.enabled === "boolean") return sched.enabled;
    return Boolean(document.getElementById("schedEnabled")?.checked);
  }

  function activeScheduleName(led) {
    const sched = led && led.schedule_summary ? led.schedule_summary : null;
    if (!scheduleOn(led) || !sched || !sched.active) return "";
    return sched.active.name || sched.active.label || "Active rule";
  }

  const UNTIL_TEXT = {
    next: "until the next automatic change",
    hour: "held",
    tomorrow: "held until tomorrow morning",
    ts: "held",
    keep: "held until you change it",
  };

  function manualText(s) {
    const sc = (s.scenes || []).find((x) => x.id === s.scene);
    const name = sc ? sc.label : s.scene;
    const mode = s.manualUntilMode || "next";
    let until = UNTIL_TEXT[mode] || UNTIL_TEXT.next;
    if ((mode === "hour" || mode === "ts") && s.manualUntil) {
      until = `held until ${new Date(s.manualUntil).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })}`;
    }
    if (mode === "next" && !(s.rules && s.rules.enabled)) until = "Desk rules paused";
    return `Manual · ${name} (${until})`;
  }

  function computeNowSummary(s, led) {
    const timerRunning = Boolean(s && s.timer && s.timer.phase !== "idle");
    if (timerRunning) {
      const leftMin = Math.max(0, Math.ceil((s.timer.endsAt - Date.now()) / 60000));
      return `Focus timer · ${s.timer.phase === "focus" ? "Focus" : "Break"} (${leftMin}m left)`;
    }
    if (s && !s.manual && s.auto) {
      const sc = (s.scenes || []).find((x) => x.id === s.scene);
      return `Desk rule · ${sc ? sc.label : s.scene || "Active"} (${s.auto.reason || "automatic"})`;
    }
    if (s && s.manual && s.scene) {
      const sched24 = activeScheduleName(led);
      return sched24 ? `${manualText(s)} · Desk Panel: 24h schedule "${sched24}"` : manualText(s);
    }
    const sched24 = activeScheduleName(led);
    if (sched24) return `24h schedule · ${sched24}`;
    if (document.getElementById("ctxEnabled")?.checked && !(s && s.rules && s.rules.enabled)) {
      return "Mac Context auto-mode";
    }
    return "Manual — no automation active";
  }

  function updateSectionSummaries(s, led) {
    if (!rulesShell) return;
    const rules = (s && s.rules) || {};
    const rulesOn = Boolean(rules.enabled);
    const sched = led && led.schedule_summary ? led.schedule_summary : null;

    // 1. Desk rules
    if (!rulesOn) {
      rulesShell.sections.desk_rules.metaEl.textContent = "Paused";
    } else if (s && s.auto && s.auto.reason) {
      rulesShell.sections.desk_rules.metaEl.textContent = `On · Active: ${s.auto.reason}`;
    } else {
      rulesShell.sections.desk_rules.metaEl.textContent = "On · Watching";
    }

    // 2. Desk alerts
    const ledAlertTxt = rules.alertLed ? "LED on" : "LED off";
    const buzzTxt = rules.alertBuzz ? "Buzz on" : "Buzz off";
    rulesShell.sections.desk_alerts.metaEl.textContent = rulesOn
      ? `${ledAlertTxt} · ${buzzTxt}`
      : `Paused · ${ledAlertTxt} · ${buzzTxt}`;

    // 3. 24h schedule
    const ruleCardsCount = document.querySelectorAll("#schedRulesList .sched-card").length;
    const parts24 = [scheduleOn(led) ? "On" : "Off"];
    if (ruleCardsCount > 0) parts24.push(`${ruleCardsCount} rule${ruleCardsCount === 1 ? "" : "s"}`);
    const nowName = activeScheduleName(led); // empty while the schedule is off
    if (nowName) parts24.push(`Now: ${nowName}`);
    rulesShell.sections.schedule_24h.metaEl.textContent = parts24.join(" · ");

    // 4. Mac Context
    const ctxOn = Boolean(document.getElementById("ctxEnabled")?.checked);
    rulesShell.sections.mac_context.metaEl.textContent = rulesOn
      ? "Off — Desk rules in charge"
      : (ctxOn ? "On" : "Off");

    // 5. Live sources
    const wxAuto = Boolean(document.getElementById("wxAuto")?.checked);
    const trAuto = Boolean(document.getElementById("trAuto")?.checked);
    const calAuto = Boolean(document.getElementById("ctxCalClock")?.checked);
    const activeSources = [wxAuto && "Weather", trAuto && "Transit", calAuto && "Calendar"].filter(Boolean);
    rulesShell.sections.live_sources.metaEl.textContent = activeSources.length
      ? `Auto: ${activeSources.join(", ")}`
      : "Weather · Transit · Calendar";

    // 6. Alert webhook
    rulesShell.sections.webhook.metaEl.textContent = "POST /api/notify";

    // 7. Hydration
    const hydOn = Boolean(document.getElementById("hydEnabled")?.checked);
    const hydMin = document.getElementById("hydMin")?.value || "60";
    rulesShell.sections.hydration.metaEl.textContent = hydOn ? `On · every ${hydMin}m` : "Off";

    rulesShell.nowText.textContent = computeNowSummary(s, led);
  }

  function renderDeskRulesBodies(s) {
    if (!rulesShell || !s) return;
    const { h, switchEl } = window.LOYUI;
    const rules = s.rules || {};
    const ruleMap = rules.rules || {};
    const ruleList = s.ruleList || [];
    const patchRules = (patch, msg) => window.LOYDesk.post("/api/desk/admin/rules", patch, msg);

    // Desk Rules body (preserve focus if user is inside it)
    const rulesBody = rulesShell.sections.desk_rules.bodyEl;
    if (!rulesBody.contains(document.activeElement) || !["INPUT", "SELECT"].includes(document.activeElement.tagName)) {
      window.LOYDesk.preserveFocus(rulesBody, () => {
        rulesBody.replaceChildren(
          h("div", { class: "row auto-body-head" },
            h("div", {},
              h("p", { class: "muted" },
                rules.enabled
                  ? (s.auto ? `Active now: ${s.auto.reason}` : "Watching calendar, calls, idle, and night hours")
                  : "Paused — scenes change only when you pick them",
              ),
            ),
            switchEl({
              checked: Boolean(rules.enabled),
              ariaLabel: "Enable Desk Rules",
              onChange: (on) => patchRules({ enabled: on }, on ? "Desk rules enabled" : "Desk rules paused"),
            }),
          ),
          h("div", { class: "inline auto-rule-params" },
            h("label", { class: "inline muted" },
              "Night hours",
              h("input", {
                type: "time",
                value: rules.nightFrom || "22:00",
                onchange: (e) => patchRules({ nightFrom: e.target.value }, "Night start updated"),
              }),
              "–",
              h("input", {
                type: "time",
                value: rules.nightTo || "07:00",
                onchange: (e) => patchRules({ nightTo: e.target.value }, "Night end updated"),
              }),
            ),
            h("label", { class: "inline muted" },
              "Away after",
              h("input", {
                type: "number",
                min: "2",
                max: "120",
                value: String(rules.idleMinutes || 10),
                class: "auto-num-sm",
                onchange: (e) => patchRules({ idleMinutes: Number(e.target.value) || 10 }, "Idle threshold updated"),
              }),
              "min",
            ),
          ),
          h("div", { class: "auto-rules-list" },
            ...ruleList.map((r, idx) => {
              const on = Boolean(ruleMap[r.id]);
              const isNow = s.ruleNow === r.id;
              return h("div", { class: "list-row auto-rule-row" },
                h("span", { class: "muted auto-rule-prio" }, `${idx + 1}`),
                h("div", { class: "auto-rule-info" },
                  h("div", { class: "inline" },
                    h("strong", {}, r.label),
                    isNow ? h("span", { class: "badge online" }, "Active") : null,
                  ),
                  h("div", { class: "muted" }, r.detail),
                ),
                switchEl({
                  checked: on,
                  ariaLabel: r.label,
                  onChange: (checked) => patchRules({ rules: { [r.id]: checked } }, `${r.label} ${checked ? "on" : "off"}`),
                }),
              );
            }),
          ),
        );
      });
    }

    // Desk Alerts body
    const cal = s.calendarAccess;
    const calText = !cal || cal === "n/a" ? null
      : cal === "authorized" ? "Mac calendar: allowed."
        : `Mac calendar: ${({ not_determined: "not asked yet", denied: "not allowed", restricted: "blocked", write_only: "write only" })[cal] || "not available"}. Allow LOY Studio in System Settings › Privacy › Calendars, or set an ICS link under Mac Context below.`;

    const alertsBody = rulesShell.sections.desk_alerts.bodyEl;
    window.LOYDesk.preserveFocus(alertsBody, () => {
      alertsBody.replaceChildren(
        h("p", { class: "muted" }, "Meeting-soon and Claude Code alerts on your screens."),
        h("div", { class: "prop-grid auto-alerts-grid" },
          h("span", { class: "k" }, "Desk Panel"),
          switchEl({
            checked: Boolean(rules.alertLed),
            disabled: !rules.enabled,
            label: "Flash alerts on the LED",
            onChange: (on) => patchRules({ alertLed: on }, on ? "LED flashes alerts" : "LED alert flash off"),
          }),
          h("span", { class: "k" }, "Phones"),
          switchEl({
            checked: Boolean(rules.alertBuzz),
            disabled: !rules.enabled,
            label: "Buzz on alerts",
            onChange: (on) => patchRules({ alertBuzz: on }, on ? "Phones buzz on alerts" : "Phone buzz off"),
          }),
        ),
        calText ? h("p", { class: "muted auto-cal-note" }, calText) : null,
      );
    });
  }

  function fmtTimelineTime(ms) {
    if (!ms) return "";
    const d = new Date(ms);
    return d.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", hour12: false });
  }

  async function refreshUnifiedTimeline(force = false) {
    const now = Date.now();
    if (!force && now - timelineFetchAt < 2000) return;
    timelineFetchAt = now;
    try {
      const res = await fetch("/api/desk/admin/events/timeline");
      if (!res.ok) return;
      const data = await res.json();
      if (data && data.enabled) {
        latestTimeline = data;
        if (latestDesk) renderActivityList(latestDesk);
      }
    } catch (_) {
      /* fallback to legacy activity list */
    }
  }

  async function actOnNotification(nid, action) {
    try {
      await fetch(`/api/desk/admin/events/notifications/${encodeURIComponent(nid)}`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ action }),
      });
      await refreshUnifiedTimeline(true);
    } catch (_) {
      /* ignore */
    }
  }

  function renderUnifiedTimeline(s) {
    const { h } = window.LOYUI;
    const tl = latestTimeline;
    if (!tl) {
      activityDom.listWrap.replaceChildren(h("p", { class: "muted auto-empty" }, "Loading unified timeline…"));
      return;
    }
    const q = activityFilter.trim().toLowerCase();
    const matchesQ = (item) =>
      !q || `${item.title || ""} ${item.subtitle || ""} ${item.category || ""} ${item.source || ""}`.toLowerCase().includes(q);

    const upcoming = (tl.upcoming || []).filter(matchesQ);
    const current = (tl.current || []).filter(matchesQ);
    const observed = (tl.completed || []).filter(matchesQ);

    const sections = [];
    const addSection = (key, heading, items, renderItem) => {
      if (timelineBucket !== "all" && timelineBucket !== key) return;
      if (!items.length) return;
      sections.push(
        h("div", { class: "auto-tl-group" },
          h("div", { class: "muted auto-tl-heading" }, `${heading} (${items.length})`),
          h("ul", { class: "home-activity auto-act-ul" }, ...items.map(renderItem)),
        ),
      );
    };

    addSection("upcoming", "Upcoming (Planned)", upcoming, (it) =>
      h("li", { class: "auto-act-item" },
        h("time", {}, fmtTimelineTime(it.starts_at)),
        h("div", {},
          h("div", { class: "inline auto-act-head" },
            h("strong", {}, it.title || ""),
            h("span", { class: "badge auto-act-by" }, "planned"),
          ),
          h("div", { class: "why" }, `Ends ${fmtTimelineTime(it.ends_at)}`),
        ),
      ),
    );

    addSection("current", "Current (Active)", current, (it) => {
      const isNotif = String(it.id || "").startsWith("notif:");
      const nid = isNotif ? String(it.id).slice(6) : "";
      return h("li", { class: "auto-act-item" },
        h("time", {}, fmtTimelineTime(it.starts_at || it.occurred_at)),
        h("div", {},
          h("div", { class: "inline auto-act-head" },
            h("strong", {}, it.title || ""),
            h("span", { class: "badge auto-act-by" }, it.status || it.category || "active"),
            isNotif && it.status !== "acknowledged"
              ? h("button", { type: "button", class: "btn sm ghost", onclick: () => actOnNotification(nid, "acknowledged") }, "Ack")
              : null,
            isNotif
              ? h("button", { type: "button", class: "btn sm ghost", onclick: () => actOnNotification(nid, "dismissed_loy") }, "Dismiss in LOY")
              : null,
          ),
          it.subtitle ? h("div", { class: "why" }, it.subtitle) : null,
        ),
      );
    });

    addSection("observed", "Completed / Observed", observed, (it) =>
      h("li", { class: "auto-act-item" },
        h("time", {}, fmtTimelineTime(it.occurred_at)),
        h("div", {},
          h("div", { class: "inline auto-act-head" },
            h("strong", {}, it.title || ""),
            h("span", { class: "badge auto-act-by" }, it.category || it.source || "event"),
          ),
          it.subtitle ? h("div", { class: "why" }, it.subtitle) : null,
        ),
      ),
    );

    const bucketBar = h("div", { class: "inline auto-tl-buckets" },
      ...[
        ["all", "All"],
        ["upcoming", `Upcoming (${upcoming.length})`],
        ["current", `Current (${current.length})`],
        ["observed", `Observed (${observed.length})`],
      ].map(([id, label]) =>
        h("button", {
          type: "button",
          class: `btn sm ${timelineBucket === id ? "primary" : "ghost"}`,
          onclick: () => {
            timelineBucket = id;
            renderUnifiedTimeline(s);
          },
        }, label),
      ),
    );

    if (!sections.length) {
      activityDom.listWrap.replaceChildren(
        bucketBar,
        h("p", { class: "muted auto-empty" }, q ? "No matching timeline entries." : "No timeline events recorded yet."),
      );
      return;
    }
    activityDom.listWrap.replaceChildren(bucketBar, ...sections);
  }

  function renderActivityList(s) {
    if (!activityDom || !s) return;
    if (s.eventsEnabled) {
      renderUnifiedTimeline(s);
      return;
    }
    const { h } = window.LOYUI;
    const scenesById = Object.fromEntries((s.scenes || []).map((sc) => [sc.id, sc]));
    const all = Array.isArray(s.activity) ? s.activity : [];
    const q = activityFilter.trim().toLowerCase();
    const filtered = q
      ? all.filter((a) => `${a.what} ${a.why} ${a.by} ${a.scene || ""}`.toLowerCase().includes(q))
      : all;

    if (!filtered.length) {
      activityDom.listWrap.replaceChildren(
        h("p", { class: "muted auto-empty" }, q ? "No matching activity entries." : "No activity recorded yet in this session."),
      );
      return;
    }

    activityDom.listWrap.replaceChildren(
      h("ul", { class: "home-activity auto-act-ul" },
        ...filtered.map((a) => {
          const sc = a.scene ? scenesById[a.scene] : null;
          let dotEl = null;
          if (sc) {
            dotEl = h("span", { class: "auto-scene-dot" });
            dotEl.style.backgroundColor = sc.color;
          }
          return h("li", { class: "auto-act-item" },
            h("time", {}, a.t || ""),
            h("div", {},
              h("div", { class: "inline auto-act-head" },
                dotEl,
                h("strong", {}, a.what || ""),
                a.by ? h("span", { class: "badge auto-act-by" }, a.by) : null,
              ),
              a.why ? h("div", { class: "why" }, a.why) : null,
            ),
          );
        }),
      ),
    );
  }

  function renderContextCard(s) {
    if (!activityDom) return;
    let ctxWrap = activityDom.ctxWrap;
    if (!ctxWrap) return;
    if (!s || !s.contextEnabled || !s.context) {
      ctxWrap.replaceChildren();
      return;
    }
    const { h } = window.LOYUI;
    const c = s.context;
    const profiles = [
      ["", "Automatic (Follow active app)"],
      ["android_studio", "Android Studio / Flutter"],
      ["vscode", "Visual Studio Code"],
      ["browser", "Browser"],
      ["finder", "Finder"],
      ["media", "Media"],
      ["meeting", "Meeting"],
      ["generic", "Generic Desk"],
    ];
    const sel = h("select", {
      class: "auto-ctx-select",
      "aria-label": "Adaptive profile override",
      onchange: async (e) => {
        const val = e.target.value || null;
        await fetch("/api/desk/admin/context/override", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ profile: val }),
        });
      },
    }, ...profiles.map(([id, label]) =>
      h("option", { value: id, selected: (c.manual_override_profile || "") === id }, label),
    ));
    const provBadges = (c.providers || []).map((p) =>
      h("span", { class: "badge auto-act-by", title: p.reason || p.label }, `${p.available ? "●" : "○"} ${p.label}`),
    );
    const connectedCount = (s.displays || []).filter((d) => d.online).length;
    ctxWrap.replaceChildren(
      h("div", { class: "callout auto-ctx-callout" },
        h("div", { class: "row auto-act-bar" },
          h("div", {},
            h("strong", {}, `Adaptive Context: ${c.app_name} (${c.profile_id})`),
            h("div", { class: "muted" },
              `Bundle: ${c.bundle_id} · Rev #${c.context_revision} · Accessibility: ${c.accessibility_status} · Connected displays: ${connectedCount}`,
            ),
          ),
          sel,
        ),
        h("div", { class: "inline auto-ctx-providers" }, ...provBadges),
      ),
    );
  }

  async function refreshDevState(force = false) {
    const now = Date.now();
    if (!force && now - devFetchAt < 2500) return;
    devFetchAt = now;
    try {
      const res = await fetch("/api/desk/admin/dev/state");
      if (!res.ok) return;
      const data = await res.json();
      if (data && data.enabled) {
        latestDevState = data;
        if (latestDesk) renderDevWorkspacesCard(latestDesk);
      }
    } catch (_) {
      /* ignore */
    }
  }

  function renderDevWorkspacesCard(s) {
    if (!activityDom || !activityDom.devWrap) return;
    const wrap = activityDom.devWrap;
    if (!s || !s.devTasksEnabled) {
      wrap.replaceChildren();
      return;
    }
    const { h } = window.LOYUI;
    const st = latestDevState;
    if (!st) {
      wrap.replaceChildren(h("div", { class: "callout" }, "Loading trusted developer workspaces…"));
      return;
    }
    const pathInput = h("input", {
      type: "text",
      class: "auto-act-search",
      placeholder: "Local Flutter project path (e.g. ~/projects/my_app)",
      "aria-label": "Flutter workspace path",
    });
    const nameInput = h("input", {
      type: "text",
      class: "auto-act-search",
      placeholder: "Display name (optional)",
      "aria-label": "Workspace display name",
    });
    const regBtn = h("button", {
      type: "button",
      class: "btn sm primary",
      onclick: async () => {
        const rp = pathInput.value.trim();
        if (!rp) return;
        const r = await fetch("/api/desk/admin/dev/workspaces", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ root_path: rp, name: nameInput.value.trim() || undefined, trusted: false }),
        });
        if (r.ok) {
          pathInput.value = "";
          nameInput.value = "";
          await refreshDevState(true);
        }
      },
    }, "Register");

    const wsRows = (st.workspaces || []).map((w) =>
      h("li", { class: "auto-act-item" },
        h("div", {},
          h("div", { class: "inline auto-act-head" },
            h("strong", {}, w.name),
            h("span", { class: "badge auto-act-by" }, w.trusted ? "Trusted" : "Untrusted"),
            w.workspace_id === st.active_workspace_id ? h("span", { class: "badge auto-act-by" }, "Active") : null,
            w.fvm_version ? h("span", { class: "badge auto-act-by" }, `FVM ${w.fvm_version}`) : null,
            h("button", {
              type: "button",
              class: "btn sm ghost",
              onclick: async () => {
                await fetch(`/api/desk/admin/dev/workspaces/${encodeURIComponent(w.workspace_id)}/trust`, {
                  method: "POST",
                  headers: { "Content-Type": "application/json" },
                  body: JSON.stringify({ trusted: !w.trusted }),
                });
                await refreshDevState(true);
              },
            }, w.trusted ? "Revoke Trust" : "Approve Trust"),
            w.trusted ? h("button", {
              type: "button",
              class: "btn sm ghost",
              onclick: async () => {
                await fetch(`/api/desk/admin/dev/workspaces/${encodeURIComponent(w.workspace_id)}/select`, { method: "POST" });
                await refreshDevState(true);
              },
            }, "Select") : null,
          ),
          h("div", { class: "why" }, w.valid ? w.root_path : `⚠ ${w.validation_error || "Invalid workspace"}`),
        ),
      ),
    );

    const activeTask = st.runner && st.runner.active ? st.runner.active : null;
    const taskBanner = activeTask
      ? h("div", { class: "inline auto-act-head" },
          h("strong", {}, `Task (${activeTask.status}): `),
          h("span", {}, `${activeTask.workspace_name} · ${activeTask.summary}`),
          st.runner.running
            ? h("button", {
                type: "button",
                class: "btn sm ghost",
                onclick: async () => {
                  await fetch("/api/desk/admin/dev/tasks/cancel", { method: "POST" });
                  await refreshDevState(true);
                },
              }, "Cancel")
            : null,
        )
      : h("div", { class: "muted" }, "No active developer task.");

    wrap.replaceChildren(
      h("div", { class: "callout auto-dev-callout" },
        h("strong", {}, "Trusted Developer Workspaces (Flutter)"),
        h("p", { class: "muted" }, st.trust_boundary_notice || "Running tests executes trusted local project code (not a sandbox)."),
        taskBanner,
        h("div", { class: "inline auto-act-head" }, pathInput, nameInput, regBtn),
        wsRows.length ? h("ul", { class: "home-activity auto-act-ul" }, ...wsRows) : h("p", { class: "muted" }, "No Flutter workspaces registered yet."),
      ),
    );
  }

  async function refreshNotifState(force = false) {
    const now = Date.now();
    if (!force && now - notifFetchAt < 2500) return;
    notifFetchAt = now;
    try {
      const res = await fetch("/api/desk/admin/notifications");
      if (!res.ok) return;
      const data = await res.json();
      if (data && data.enabled) {
        latestNotifState = data;
        if (latestDesk) renderNotifInboxCard(latestDesk);
      }
    } catch (_) {
      /* ignore */
    }
  }

  async function patchNotifConfig(patch) {
    await fetch("/api/desk/admin/notifications/config", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(patch),
    });
    await refreshNotifState(true);
  }

  function renderNotifInboxCard(s) {
    if (!activityDom || !activityDom.notifWrap) return;
    const wrap = activityDom.notifWrap;
    if (!s || !s.notificationsEnabled) {
      wrap.replaceChildren();
      return;
    }
    const { h } = window.LOYUI;
    const st = latestNotifState;
    if (!st) {
      wrap.replaceChildren(h("div", { class: "callout" }, "Loading notification center…"));
      return;
    }
    const cfg = st.config || {};
    const tabBar = h("div", { class: "inline auto-tl-buckets" },
      ...[
        ["active", `Inbox (${st.unread_count || 0} unread)`],
        ["history", `History (${(st.history || []).length})`],
        ["prefs", "Preferences"],
      ].map(([id, label]) =>
        h("button", {
          type: "button",
          class: `btn sm ${notifViewMode === id ? "primary" : "ghost"}`,
          onclick: () => {
            notifViewMode = id;
            renderNotifInboxCard(s);
          },
        }, label),
      ),
    );

    let bodyNode;
    if (notifViewMode === "prefs") {
      const pkgInput = h("input", {
        type: "text",
        class: "auto-act-search",
        placeholder: "Add Android package (e.g. com.slack)",
        "aria-label": "Allowed Android package",
      });
      bodyNode = h("div", { class: "auto-notif-prefs" },
        h("div", { class: "inline auto-act-head" },
          h("button", {
            type: "button",
            class: `btn sm ${cfg.sharing_enabled ? "primary" : "ghost"}`,
            onclick: () => patchNotifConfig({ sharing_enabled: !cfg.sharing_enabled }),
          }, cfg.sharing_enabled ? "Android Sharing: ON" : "Android Sharing: OFF (Default)"),
          h("button", {
            type: "button",
            class: `btn sm ${cfg.quiet_hours_enabled ? "primary" : "ghost"}`,
            onclick: () => patchNotifConfig({ quiet_hours_enabled: !cfg.quiet_hours_enabled }),
          }, cfg.quiet_hours_enabled ? `Quiet Hours: ${cfg.quiet_start_hour}:00–${cfg.quiet_end_hour}:00` : "Quiet Hours: OFF"),
          h("button", {
            type: "button",
            class: `btn sm ${cfg.quiet_in_focus ? "primary" : "ghost"}`,
            onclick: () => patchNotifConfig({ quiet_in_focus: !cfg.quiet_in_focus }),
          }, cfg.quiet_in_focus ? "Quiet in LOY Focus: ON" : "Quiet in LOY Focus: OFF"),
          h("button", {
            type: "button",
            class: `btn sm ${cfg.quiet_in_meeting ? "primary" : "ghost"}`,
            onclick: () => patchNotifConfig({ quiet_in_meeting: !cfg.quiet_in_meeting }),
          }, cfg.quiet_in_meeting ? "Quiet in Meeting: ON" : "Quiet in Meeting: OFF"),
          h("button", {
            type: "button",
            class: `btn sm ${cfg.allow_source_dismiss ? "primary" : "ghost"}`,
            onclick: () => patchNotifConfig({ allow_source_dismiss: !cfg.allow_source_dismiss }),
          }, cfg.allow_source_dismiss ? "Source Dismissal: Opt-In ON" : "Source Dismissal: OFF"),
        ),
        h("div", { class: "inline auto-act-head" },
          pkgInput,
          h("button", {
            type: "button",
            class: "btn sm ghost",
            onclick: () => {
              const p = pkgInput.value.trim();
              if (!p) return;
              const next = Array.from(new Set([...(cfg.allowed_packages || []), p]));
              patchNotifConfig({ allowed_packages: next });
              pkgInput.value = "";
            },
          }, "Allow App"),
        ),
        h("p", { class: "muted" },
          `Allowed apps: ${(cfg.allowed_packages || []).join(", ") || "none (metadata-only default)"} · Retention: ${cfg.retention_days || 14}d · Raw sensitive bodies never persisted.`,
        ),
      );
    } else {
      const list = notifViewMode === "history" ? (st.history || []) : (st.items || []);
      const q = notifQuery.trim().toLowerCase();
      const filtered = list.filter((n) => {
        if (notifFilterCat !== "all" && (n.category || "notification") !== notifFilterCat) return false;
        if (q && !`${n.title || ""} ${n.subtitle || ""} ${n.source || ""}`.toLowerCase().includes(q)) return false;
        return true;
      });
      const filterBar = h("div", { class: "inline auto-act-head" },
        h("input", {
          type: "text",
          class: "auto-act-search",
          placeholder: "Filter notifications…",
          value: notifQuery,
          oninput: (e) => {
            notifQuery = e.target.value;
            renderNotifInboxCard(s);
          },
        }),
        ...["all", "developer", "notification"].map((cat) =>
          h("button", {
            type: "button",
            class: `btn sm ${notifFilterCat === cat ? "primary" : "ghost"}`,
            onclick: () => {
              notifFilterCat = cat;
              renderNotifInboxCard(s);
            },
          }, cat === "all" ? "All" : cat),
        ),
      );
      const rows = filtered.map((n) =>
        h("li", { class: "auto-act-item" },
          h("div", {},
            h("div", { class: "inline auto-act-head" },
              h("strong", {}, n.title || n.source),
              h("span", { class: "badge auto-act-by" }, n.priority || "normal"),
              h("span", { class: "badge auto-act-by" }, n.acknowledged ? "Acknowledged" : (n.state || "received")),
              n.source_unavailable ? h("span", { class: "badge auto-act-by" }, "Source offline") : null,
              n.dismiss_source_pending ? h("span", { class: "badge auto-act-by" }, "Dismissing on phone…") : null,
              notifViewMode === "active" && !n.acknowledged ? h("button", {
                type: "button",
                class: "btn sm ghost",
                onclick: async () => {
                  await actOnNotification(n.notification_id, "acknowledged");
                  await refreshNotifState(true);
                },
              }, "Ack") : null,
              notifViewMode === "active" ? h("button", {
                type: "button",
                class: "btn sm ghost",
                onclick: async () => {
                  await actOnNotification(n.notification_id, "dismissed_loy");
                  await refreshNotifState(true);
                },
              }, "Dismiss in LOY") : null,
              notifViewMode === "active" && n.can_dismiss_source && !n.dismiss_source_pending ? h("button", {
                type: "button",
                class: "btn sm ghost",
                onclick: async () => {
                  await fetch(`/api/desk/admin/notifications/${encodeURIComponent(n.notification_id)}/dismiss-source`, { method: "POST" });
                  await refreshNotifState(true);
                },
              }, "Dismiss on Phone") : null,
            ),
            n.subtitle ? h("div", { class: "why" }, n.subtitle) : null,
          ),
        ),
      );
      bodyNode = h("div", {},
        filterBar,
        rows.length ? h("ul", { class: "home-activity auto-act-ul" }, ...rows) : h("p", { class: "muted" }, notifViewMode === "history" ? "No notification history." : "Inbox clear."),
      );
    }

    wrap.replaceChildren(
      h("div", { class: "callout auto-notif-callout" },
        h("div", { class: "row auto-act-bar" },
          h("div", {},
            h("strong", {}, `Notification Center (${st.unread_count || 0} unread)`),
            h("div", { class: "muted" },
              `LOY Focus: ${st.loy_focus_active ? "ON" : "OFF"} · OS Focus: ${st.os_focus_status || "unknown"}`,
            ),
          ),
          tabBar,
        ),
        bodyNode,
      ),
    );
  }

  function renderActivityPane(s) {
    const mount = document.getElementById("autoActivityMount");
    if (!mount) return;
    if (!s) {
      mount.replaceChildren();
      activityDom = null;
      return;
    }

    if (!activityDom || !mount.contains(activityDom.card)) {
      const { h } = window.LOYUI;
      const input = h("input", {
        type: "text",
        class: "auto-act-search",
        placeholder: "Filter activity (scene, rule, LED, timer…)",
        "aria-label": "Filter activity log",
        value: activityFilter,
        oninput: (e) => {
          activityFilter = e.target.value;
          if (latestDesk) renderActivityList(latestDesk);
        },
      });
      const ctxWrap = h("div", { class: "auto-ctx-wrap" });
      const devWrap = h("div", { class: "auto-dev-wrap" });
      const notifWrap = h("div", { class: "auto-notif-wrap" });
      const listWrap = h("div", { class: "auto-act-list" });
      const card = h("div", { class: "card" },
        ctxWrap,
        devWrap,
        notifWrap,
        h("div", { class: "row auto-act-bar" },
          h("div", {},
            h("h2", {}, "Activity Log"),
            h("p", { class: "muted" }, "Every scene change, rule trigger, LED override, and join event — explaining why your desk changed."),
          ),
          input,
        ),
        listWrap,
      );
      mount.replaceChildren(card);
      activityDom = { card, input, listWrap, ctxWrap, devWrap, notifWrap };
    }

    renderContextCard(s);
    if (s.devTasksEnabled) {
      refreshDevState(false);
      renderDevWorkspacesCard(s);
    } else if (activityDom.devWrap) {
      activityDom.devWrap.replaceChildren();
    }
    if (s.notificationsEnabled) {
      refreshNotifState(false);
      renderNotifInboxCard(s);
    } else if (activityDom.notifWrap) {
      activityDom.notifWrap.replaceChildren();
    }
    if (s.eventsEnabled) {
      refreshUnifiedTimeline(false);
    }
    renderActivityList(s);
  }

  function render(s, led, available = true) {
    latestDesk = s;
    latestLed = led;
    buildRulesShell(s, led);
    if (rulesShell) {
      // Desk rules and alerts are managed on the Mac only; phones and LAN browsers can't read them.
      for (const id of ["desk_rules", "desk_alerts"]) {
        rulesShell.sections[id].detailsEl.classList.toggle("hidden", !available);
      }
    }
    if (s) renderDeskRulesBodies(s);
    applyFirstVisitDefaults(s, led);
    updateSectionSummaries(s, led);
    renderActivityPane(s);
  }

  function openSection(id) {
    if (!rulesShell || !rulesShell.sections[id]) return;
    rulesShell.sections[id].detailsEl.open = true;
    openState[id] = true;
    saveOpenState();
    syncExpandAllButton();
    rulesShell.sections[id].detailsEl.scrollIntoView({ behavior: "smooth", block: "start" });
  }

  window.LOYAutomations = { openSection };

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", () => buildRulesShell(latestDesk, latestLed));
  } else {
    buildRulesShell(latestDesk, latestLed);
  }

  if (window.LOYDesk) {
    window.LOYDesk.subscribe((s, led, available) => render(s, led, available));
  }
})();
