/* LOY Studio Automations: Rules (one ordered list, top match wins), Alerts (pop up, then restore) and Activity.
 * Vanilla JS on window.LOYUI and tokens.css. Zero inline style= attributes.
 * Background sources (weather, transit, calendar) live in Settings › Sources; the experimental on-device
 * schedule and the legacy LED-only Mac Context live in Settings › Advanced; widgets live in Studio.
 */
(() => {
  "use strict";

  // Desk scene rules in priority order (app/desk_rules.py RULES). Alerts are the rest of ruleList.
  const RULE_SCENE = { meeting: "meeting", call: "meeting", away: "away", night: "night", coding: "coding" };
  const RULE_WHEN = {
    meeting: () => "When a calendar meeting is on",
    call: () => "When you're in a call",
    away: (r) => `When you're away for ${r.idleMinutes || 10} min`,
    night: (r) => `During night hours (${r.nightFrom || "22:00"}–${r.nightTo || "07:00"})`,
    coding: () => "When a coding app is in front",
  };

  let shell = null; // built once so child inputs (and the moved schedule editor) survive 2.5s polls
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

  function card(cls, ...children) {
    return window.LOYUI.h("div", { class: `card auto-card ${cls || ""}`.trim() }, ...children);
  }

  function cardHead(title, metaEl, ...right) {
    const { h } = window.LOYUI;
    return h("div", { class: "row auto-card-head" },
      h("div", { class: "auto-card-title" }, h("h3", {}, title), metaEl || null),
      ...right);
  }

  function buildShell() {
    const rulesMount = document.getElementById("autoDeskRulesMount");
    const alertsMount = document.getElementById("autoAlertsMount");
    if (!rulesMount || !alertsMount || shell) return;
    const { h } = window.LOYUI;

    // --- Rules pane ---
    const nowText = h("span", { class: "auto-now-text" }, "Checking active engine…");
    const topBar = h("div", { class: "auto-top-bar" },
      h("div", { class: "auto-now-line" }, h("strong", {}, "Now: "), nowText));

    const rulesBody = h("div", { class: "auto-rules-body" });
    const rulesCard = card("auto-rules-card", rulesBody);

    const timeMeta = h("span", { class: "auto-sec-meta" }, "");
    const timeCard = card("auto-time-card",
      cardHead("Time rules", timeMeta),
      h("p", { class: "muted auto-hint" },
        "24h schedule for the LED panel. Used when no rule above matches; the first matching time rule wins."));
    const legacySched = document.getElementById("wsSchedule");
    if (legacySched) {
      Array.from(legacySched.children).forEach((child) => {
        if (child.classList.contains("seg-bar")) return;
        child.classList.remove("card");
        child.classList.add("auto-flat-card");
        timeCard.appendChild(child);
      });
    }
    rulesMount.replaceChildren(topBar, rulesCard, timeCard);

    // --- Alerts pane ---
    const alertsBody = h("div", {});
    const calAlert = document.getElementById("autoCardCalAlert");
    if (calAlert) calAlert.classList.remove("hidden");
    const alertsCard = card("auto-alerts-card", alertsBody, calAlert);
    const hydMeta = h("span", { class: "auto-sec-meta" }, "");
    const extras = h("div", { class: "grid-2 auto-alert-extras" });
    const hyd = document.getElementById("autoCardHydration");
    const wh = document.getElementById("autoCardWebhook");
    if (hyd) extras.appendChild(card("", hyd));
    if (wh) extras.appendChild(card("", wh));
    if (hyd) hyd.querySelector(".card-header")?.appendChild(hydMeta);
    alertsMount.replaceChildren(
      h("p", { class: "muted auto-alerts-intro" },
        "Alerts pop up on your screens and the LED panel, then the previous screen comes back."),
      alertsCard, extras);

    shell = { nowText, rulesCard, rulesBody, timeCard, timeMeta, alertsCard, alertsBody, hydMeta };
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
    if (mode === "next" && !(s.rules && s.rules.enabled)) until = "Rules paused";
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
      return `Rule · ${sc ? sc.label : s.scene || "Active"} (${s.auto.reason || "automatic"})`;
    }
    if (s && s.manual && s.scene) {
      const sched24 = activeScheduleName(led);
      return sched24 ? `${manualText(s)} · LED panel: time rule "${sched24}"` : manualText(s);
    }
    const sched24 = activeScheduleName(led);
    if (sched24) return `Time rule · ${sched24}`;
    if (document.getElementById("ctxEnabled")?.checked && !(s && s.rules && s.rules.enabled)) {
      return "Legacy Mac Context (Settings › Advanced)";
    }
    return "Manual — no automation active";
  }

  function updateSummaries(s, led) {
    if (!shell) return;
    const ruleCardsCount = document.querySelectorAll("#schedRulesList .sched-card").length;
    const parts = [scheduleOn(led) ? "On" : "Off"];
    if (ruleCardsCount > 0) parts.push(`${ruleCardsCount} rule${ruleCardsCount === 1 ? "" : "s"}`);
    const nowName = activeScheduleName(led); // empty while the schedule is off
    if (nowName) parts.push(`Now: ${nowName}`);
    shell.timeMeta.textContent = parts.join(" · ");

    const hydOn = Boolean(document.getElementById("hydEnabled")?.checked);
    const hydMin = document.getElementById("hydMin")?.value || "60";
    shell.hydMeta.textContent = hydOn ? `On · every ${hydMin}m` : "Off";

    shell.nowText.textContent = computeNowSummary(s, led);
  }

  function sceneLabel(s, id) {
    const sc = (s.scenes || []).find((x) => x.id === id);
    return sc ? sc.label : id;
  }

  function ruleParams(r, rules, patchRules) {
    const { h } = window.LOYUI;
    if (r.id === "night") {
      return h("label", { class: "inline muted auto-rule-param" },
        h("input", {
          type: "time", value: rules.nightFrom || "22:00", "aria-label": "Night starts",
          onchange: (e) => patchRules({ nightFrom: e.target.value }, "Night start updated"),
        }),
        "–",
        h("input", {
          type: "time", value: rules.nightTo || "07:00", "aria-label": "Night ends",
          onchange: (e) => patchRules({ nightTo: e.target.value }, "Night end updated"),
        }));
    }
    if (r.id === "away") {
      return h("label", { class: "inline muted auto-rule-param" },
        h("input", {
          type: "number", min: "2", max: "120", value: String(rules.idleMinutes || 10), class: "auto-num-sm",
          "aria-label": "Away after minutes",
          onchange: (e) => patchRules({ idleMinutes: Number(e.target.value) || 10 }, "Idle threshold updated"),
        }),
        "min");
    }
    return null;
  }

  function renderRules(s) {
    if (!shell || !s) return;
    const { h, switchEl } = window.LOYUI;
    const rules = s.rules || {};
    const ruleMap = rules.rules || {};
    const sceneRules = (s.ruleList || []).filter((r) => RULE_SCENE[r.id]);
    const patchRules = (patch, msg) => window.LOYDesk.post("/api/desk/admin/rules", patch, msg);
    const body = shell.rulesBody;
    if (body.contains(document.activeElement) && ["INPUT", "SELECT"].includes(document.activeElement.tagName)) return;

    window.LOYDesk.preserveFocus(body, () => {
      body.replaceChildren(
        cardHead("Rules", h("span", { class: "auto-sec-meta" }, "Top match wins"),
          switchEl({
            checked: Boolean(rules.enabled),
            label: rules.enabled ? "On" : "Paused",
            ariaLabel: "Run rules",
            onChange: (on) => patchRules({ enabled: on }, on ? "Rules on" : "Rules paused"),
          })),
        h("p", { class: "muted auto-hint" },
          rules.enabled
            ? (s.auto ? `Active now: ${s.auto.reason}` : "Watching calendar, calls, idle time, night hours and apps.")
            : "Paused — scenes change only when you pick them."),
        h("div", { class: "auto-rules-list" },
          ...sceneRules.map((r, idx) => {
            const on = Boolean(ruleMap[r.id]);
            const isNow = s.ruleNow === r.id;
            return h("div", { class: `list-row auto-rule-row${on ? "" : " is-off"}` },
              h("span", { class: "muted auto-rule-prio" }, `${idx + 1}`),
              h("div", { class: "auto-rule-info" },
                h("div", { class: "inline auto-rule-when" },
                  h("strong", {}, (RULE_WHEN[r.id] || (() => r.label))(rules)),
                  h("span", { class: "muted", "aria-hidden": "true" }, "→"),
                  h("span", { class: "badge auto-scene-badge" }, sceneLabel(s, RULE_SCENE[r.id])),
                  isNow ? h("span", { class: "badge online" }, "Active") : null,
                ),
                h("div", { class: "muted auto-hint" }, r.detail),
              ),
              ruleParams(r, rules, patchRules),
              switchEl({
                checked: on,
                ariaLabel: r.label,
                onChange: (checked) => patchRules({ rules: { [r.id]: checked } }, `${r.label} ${checked ? "on" : "off"}`),
              }),
            );
          }),
          h("div", { class: "list-row auto-rule-row auto-rule-fallback" },
            h("span", { class: "muted auto-rule-prio" }, `${sceneRules.length + 1}`),
            h("div", { class: "auto-rule-info" },
              h("div", { class: "inline auto-rule-when" },
                h("strong", {}, "Otherwise"),
                h("span", { class: "muted", "aria-hidden": "true" }, "→"),
                h("span", {}, "Time rules below (LED panel), or the scene you picked")),
            ),
          ),
        ),
      );
    });
  }

  function renderAlerts(s) {
    if (!shell || !s) return;
    const { h, switchEl } = window.LOYUI;
    const rules = s.rules || {};
    const ruleMap = rules.rules || {};
    const alertRules = (s.ruleList || []).filter((r) => !RULE_SCENE[r.id]);
    const patchRules = (patch, msg) => window.LOYDesk.post("/api/desk/admin/rules", patch, msg);
    const cal = s.calendarAccess;
    const calText = !cal || cal === "n/a" ? null
      : cal === "authorized" ? "Mac calendar: allowed."
        : `Mac calendar: ${({ not_determined: "not asked yet", denied: "not allowed", restricted: "blocked", write_only: "write only" })[cal] || "not available"}. Allow LOY Studio in System Settings › Privacy › Calendars, or set an ICS link in Settings › Sources.`;

    window.LOYDesk.preserveFocus(shell.alertsBody, () => {
      shell.alertsBody.replaceChildren(
        cardHead("Alerts", h("span", { class: "auto-sec-meta" }, rules.enabled ? "" : "Turn Rules on to use these")),
        h("div", { class: "auto-rules-list" },
          ...alertRules.map((r) => h("div", { class: "list-row auto-rule-row" },
            h("div", { class: "auto-rule-info" },
              h("strong", {}, r.label),
              h("div", { class: "muted auto-hint" }, r.detail)),
            switchEl({
              checked: Boolean(ruleMap[r.id]),
              disabled: !rules.enabled,
              ariaLabel: r.label,
              onChange: (checked) => patchRules({ rules: { [r.id]: checked } }, `${r.label} ${checked ? "on" : "off"}`),
            }))),
        ),
        h("div", { class: "prop-grid auto-alerts-grid" },
          h("span", { class: "k" }, "LED panel"),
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
    buildShell();
    if (shell) {
      // Rules and alerts are managed on the Mac only; phones and LAN browsers can't read them.
      shell.rulesCard.classList.toggle("hidden", !available);
      shell.alertsCard.classList.toggle("hidden", !available);
    }
    if (s) {
      renderRules(s);
      renderAlerts(s);
    }
    updateSummaries(s, led);
    renderActivityPane(s);
  }

  // Old section ids (deep links, command palette) map to the card that now holds them.
  function openSection(id) {
    if (!shell) return;
    const target = {
      schedule_24h: shell.timeCard,
      desk_rules: shell.rulesCard,
      desk_alerts: shell.alertsCard,
    }[id];
    if (!target) return;
    if (target === shell.alertsCard) document.querySelector('.seg-btn[data-live="liveAlerts"]')?.click();
    target.scrollIntoView({ behavior: "smooth", block: "start" });
  }

  window.LOYAutomations = { openSection };

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", buildShell);
  } else {
    buildShell();
  }

  if (window.LOYDesk) {
    window.LOYDesk.subscribe((s, led, available) => render(s, led, available));
  }
})();
