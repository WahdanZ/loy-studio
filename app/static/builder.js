/* LOY Studio Draft Layout Builder (P3-05).
 * Isolated draft editing with drag reorder, resize handle, steppers, keyboard controls,
 * undo/redo, discard guard, and single Save call to /api/desk/admin/displays/{id}/layout.
 */
(() => {
  "use strict";

  const clone = (x) => JSON.parse(JSON.stringify(x));

  let active = null; // { screenId, screenName, kind, sceneId, items, undo, redo, dirty, sel, orient, page, pageCount, onClose }

  const MAX_PAGES = 4;
  const pageOf = (it) => it.page || 0;
  const setPage = (it, n) => { if (n > 0) it.page = n; else delete it.page; };
  /** Pages to show as tabs: every page a card is on, the one being edited, and pages added but still empty. */
  function pageTotal() {
    const used = active.items.reduce((m, it) => Math.max(m, pageOf(it) + 1), 1);
    return Math.min(MAX_PAGES, Math.max(used, active.page + 1, active.pageCount || 1));
  }
  function firstOnPage(n) {
    const i = active.items.findIndex((it) => pageOf(it) === n);
    return i;
  }

  function isOpen() {
    return active !== null;
  }

  function isDirty() {
    return Boolean(active && active.dirty);
  }

  function snapshot() {
    active.undo.push(clone(active.items));
    if (active.undo.length > 40) active.undo.shift();
    active.redo = [];
    active.dirty = true;
  }

  function doUndo() {
    if (!active || !active.undo.length) return;
    active.redo.push(clone(active.items));
    active.items = active.undo.pop();
    active.sel = Math.min(active.sel, Math.max(0, active.items.length - 1));
    active.dirty = true;
    render();
  }

  function doRedo() {
    if (!active || !active.redo.length) return;
    active.undo.push(clone(active.items));
    active.items = active.redo.pop();
    active.sel = Math.min(active.sel, Math.max(0, active.items.length - 1));
    active.dirty = true;
    render();
  }

  async function requestClose(force = false) {
    if (!active) return true;
    if (!force && active.dirty) {
      const ok = await window.LOYUI.dialog({
        title: "Discard layout changes?",
        body: `Your edits to ${active.screenName} haven't been saved yet.`,
        confirm: "Discard",
        danger: true,
      });
      if (!ok) return false;
    }
    const cb = active.onClose;
    active = null;
    document.removeEventListener("keydown", onBuilderKey);
    if (typeof cb === "function") cb();
    return true;
  }

  function onBuilderKey(e) {
    if (!active) return;
    if (["INPUT", "TEXTAREA", "SELECT"].includes(document.activeElement?.tagName)) return;
    if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "z") {
      e.preventDefault();
      e.shiftKey ? doRedo() : doUndo();
      return;
    }
    const idx = active.sel;
    if (idx < 0 || idx >= active.items.length) return;
    if (e.key === "Delete" || e.key === "Backspace") {
      e.preventDefault();
      snapshot();
      active.items.splice(idx, 1);
      active.sel = Math.max(0, idx - 1);
      render();
    } else if (e.key === "ArrowLeft" || e.key === "ArrowUp") {
      if (idx > 0) {
        e.preventDefault();
        snapshot();
        const [moved] = active.items.splice(idx, 1);
        active.items.splice(idx - 1, 0, moved);
        active.sel = idx - 1;
        render();
      }
    } else if (e.key === "ArrowRight" || e.key === "ArrowDown") {
      if (idx < active.items.length - 1) {
        e.preventDefault();
        snapshot();
        const [moved] = active.items.splice(idx, 1);
        active.items.splice(idx + 1, 0, moved);
        active.sel = idx + 1;
        render();
      }
    }
  }

  function estimateRows(items) {
    // Simple 4-column occupancy estimator for overflow warning
    const grid = [];
    const fits = (r, c, w, h) => {
      for (let y = r; y < r + h; y++) {
        for (let x = c; x < c + w; x++) {
          if (x >= 4 || (grid[y] && grid[y][x])) return false;
        }
      }
      return true;
    };
    let maxRow = 0;
    for (const it of items) {
      const w = Math.max(1, Math.min(4, it.w || 1));
      const h = Math.max(1, Math.min(4, it.h || 1));
      let placed = false;
      for (let r = 0; r < 24 && !placed; r++) {
        for (let c = 0; c <= 4 - w && !placed; c++) {
          if (fits(r, c, w, h)) {
            for (let y = r; y < r + h; y++) {
              grid[y] = grid[y] || [false, false, false, false];
              for (let x = c; x < c + w; x++) grid[y][x] = true;
            }
            maxRow = Math.max(maxRow, r + h);
            placed = true;
          }
        }
      }
    }
    return maxRow;
  }

  function open(screenId, sceneId, onClose) {
    const { desk } = window.LOYDesk.getState();
    if (!desk) return;
    const d = (desk.displayList || []).find((x) => x.id === screenId);
    if (!d) return;
    const scId = sceneId || desk.scene || "coding";
    const items = clone((d.layouts && d.layouts[scId]) || []);
    active = {
      screenId: d.id,
      screenName: d.name,
      kind: d.kind || "browser",
      sceneId: scId,
      items,
      undo: [],
      redo: [],
      dirty: false,
      sel: items.length ? 0 : -1,
      orient: "landscape", // desk phones and tablets stand on their side; Portrait previews an upright one
      page: 0,
      pageCount: 1,
      onClose,
    };
    document.addEventListener("keydown", onBuilderKey);
    render();
  }

  function render() {
    const mount = document.getElementById("screensMount");
    if (!mount || !active) return;
    const { desk } = window.LOYDesk.getState();
    const { h, icon } = window.LOYUI;
    const scenes = (desk && desk.scenes) || [];
    // Only the cards this kind of display can show (a browser has no phone calendar, notes or music),
    // so Save never fails with "can't show on this display".
    const catalog = ((desk && desk.catalog) || []).filter((c) => !Array.isArray(c.kinds) || c.kinds.includes(active.kind));
    const labelMap = Object.fromEntries(catalog.map((c) => [c.id, c.label]));
    const scObj = scenes.find((x) => x.id === active.sceneId);
    const scColor = scObj ? scObj.color : "#3b82f6";

    const used = new Set(active.items.map((x) => x.card));
    const maxRows = active.orient === "portrait" ? 6 : 3;
    const onPage = active.items.map((it, idx) => [it, idx]).filter(([it]) => pageOf(it) === active.page);
    const estRows = estimateRows(onPage.map(([it]) => it));
    const overflow = estRows > maxRows;
    const total = pageTotal();

    // Left: Card catalog
    const catalogPane = h("div", { class: "builder-catalog" },
      h("h3", { style: "font-size:12px;text-transform:uppercase;letter-spacing:.04em;color:var(--text-tertiary);margin:0 0 10px;" }, "Cards"),
      ...catalog.map((c) => {
        const isUsed = used.has(c.id);
        return h("button", {
          type: "button",
          class: "catalog-item",
          disabled: isUsed,
          onclick: () => {
            snapshot();
            const card = { card: c.id, w: c.w || 2, h: c.h || 1 };
            setPage(card, active.page); // a new card goes on the page being edited
            active.items.push(card);
            active.sel = active.items.length - 1;
            render();
          },
        },
          h("span", {}, c.label),
          h("span", { class: "sz" }, isUsed ? "Added" : `${c.w || 2}×${c.h || 1}`),
        );
      }),
    );

    // Center: Top bar + device frame grid
    const sceneSelect = h("select", {
      "aria-label": "Scene layout",
      onchange: async (e) => {
        const nextScene = e.target.value;
        if (active.dirty) {
          const ok = await window.LOYUI.dialog({
            title: "Discard layout changes?",
            body: "Switching scenes will discard your unsaved edits to this layout.",
            confirm: "Discard",
            danger: true,
          });
          if (!ok) { e.target.value = active.sceneId; return; }
        }
        const d = (desk.displayList || []).find((x) => x.id === active.screenId);
        active.sceneId = nextScene;
        active.items = clone((d && d.layouts && d.layouts[nextScene]) || []);
        active.undo = [];
        active.redo = [];
        active.dirty = false;
        active.sel = active.items.length ? 0 : -1;
        active.page = 0;
        active.pageCount = 1;
        render();
      },
    }, ...scenes.map((sc) => h("option", { value: sc.id, selected: sc.id === active.sceneId }, sc.label)));

    const topBar = h("div", { class: "builder-bar" },
      h("button", { type: "button", class: "btn sm", onclick: () => requestClose(false) }, "← Back"),
      h("strong", {}, active.screenName),
      sceneSelect,
      h("div", { class: "seg" },
        h("button", {
          type: "button",
          "aria-selected": active.orient === "portrait" ? "true" : "false",
          onclick: () => { active.orient = "portrait"; render(); },
        }, "Portrait"),
        h("button", {
          type: "button",
          "aria-selected": active.orient === "landscape" ? "true" : "false",
          onclick: () => { active.orient = "landscape"; render(); },
        }, "Landscape"),
      ),
      h("button", { type: "button", class: "btn sm", disabled: !active.undo.length, title: "Undo (⌘Z)", onclick: doUndo }, icon("i-undo", "sm")),
      h("button", { type: "button", class: "btn sm", disabled: !active.redo.length, title: "Redo (⇧⌘Z)", onclick: doRedo }, icon("i-redo", "sm")),
      active.dirty ? h("span", { class: "inline", style: "gap:5px;font-size:12px;color:var(--status-warning);" }, h("span", { class: "dirty-dot" }), "Unsaved") : null,
      overflow ? h("span", { class: "badge warning", title: "Cards that don't fit move to an extra page on that screen" }, `Over ${maxRows} rows: the rest moves to a new page`) : null,
      h("span", { style: "flex:1;" }),
      h("button", {
        type: "button",
        class: "btn sm",
        onclick: async () => {
          const ok = await window.LOYUI.dialog({
            title: "Reset layout to default?",
            body: `Restore the built-in ${scObj?.label || active.sceneId} layout on ${active.screenName}?`,
            confirm: "Reset to default",
          });
          if (!ok) return;
          await window.LOYDesk.post(`/api/desk/admin/displays/${encodeURIComponent(active.screenId)}/layout`, { scene: active.sceneId, items: null }, "Reset to default layout");
          await requestClose(true);
        },
      }, "Reset"),
      h("button", { type: "button", class: "btn sm", onclick: () => requestClose(false) }, "Cancel"),
      h("button", {
        type: "button",
        class: "btn sm primary",
        disabled: !active.dirty,
        onclick: async () => {
          await window.LOYDesk.post(
            `/api/desk/admin/displays/${encodeURIComponent(active.screenId)}/layout`,
            { scene: active.sceneId, items: active.items },
            `Saved ${scObj?.label || active.sceneId} layout`,
          );
          active.dirty = false;
          await requestClose(true);
        },
      }, "Save"),
    );

    // Interactive 4-col build grid
    let dragFrom = -1;
    const gridEl = h("div", { class: "build-grid" },
      ...onPage.map(([it, idx]) => {
        const isScene = it.card === "mode" || it.card === "scene";
        const tile = h("div", {
          class: `build-tile${isScene ? " scene" : ""}`,
          style: `grid-column:span ${it.w};grid-row:span ${it.h};--sc:${scColor};`,
          tabindex: "0",
          "aria-selected": active.sel === idx ? "true" : "false",
          draggable: "true",
          onclick: () => { active.sel = idx; render(); },
          ondragstart: (e) => {
            dragFrom = idx;
            tile.classList.add("dragging");
            e.dataTransfer.effectAllowed = "move";
          },
          ondragend: () => {
            dragFrom = -1;
            tile.classList.remove("dragging");
          },
          ondragover: (e) => {
            e.preventDefault();
            if (dragFrom !== -1 && dragFrom !== idx) tile.classList.add("drop-target");
          },
          ondragleave: () => tile.classList.remove("drop-target"),
          ondrop: (e) => {
            e.preventDefault();
            tile.classList.remove("drop-target");
            if (dragFrom === -1 || dragFrom === idx) return;
            snapshot();
            const [moved] = active.items.splice(dragFrom, 1);
            active.items.splice(idx, 0, moved);
            active.sel = idx;
            render();
          },
        },
          h("span", { class: "t-title" }, labelMap[it.card] || it.card),
          h("span", { class: "t-size" }, `${it.w}×${it.h}`),
          h("div", {
            class: "resize",
            title: "Drag to resize",
            onpointerdown: (e) => {
              e.stopPropagation();
              e.preventDefault();
              const startX = e.clientX;
              const startY = e.clientY;
              const origW = it.w;
              const origH = it.h;
              const cellW = Math.max(40, gridEl.clientWidth / 4);
              const cellH = Math.max(40, gridEl.clientHeight / maxRows);
              let changed = false;
              const onMove = (ev) => {
                const nw = Math.max(1, Math.min(4, Math.round(origW + (ev.clientX - startX) / cellW)));
                const nh = Math.max(1, Math.min(4, Math.round(origH + (ev.clientY - startY) / cellH)));
                if (nw !== it.w || nh !== it.h) {
                  if (!changed) { snapshot(); changed = true; }
                  it.w = nw;
                  it.h = nh;
                  tile.style.gridColumn = `span ${nw}`;
                  tile.style.gridRow = `span ${nh}`;
                  const szEl = tile.querySelector(".t-size");
                  if (szEl) szEl.textContent = `${nw}×${nh}`;
                }
              };
              const onUp = () => {
                window.removeEventListener("pointermove", onMove);
                window.removeEventListener("pointerup", onUp);
                if (changed) render();
              };
              window.addEventListener("pointermove", onMove);
              window.addEventListener("pointerup", onUp);
            },
          }),
        );
        return tile;
      }),
    );

    // Page tabs: each page is a screen the display swipes to (or flips to, with the slideshow on).
    const pageTabs = h("div", { class: "builder-pages", role: "tablist", "aria-label": "Pages" },
      ...Array.from({ length: total }, (_, n) => {
        const count = active.items.filter((it) => pageOf(it) === n).length;
        return h("button", {
          type: "button",
          role: "tab",
          class: "builder-page-tab",
          "aria-selected": n === active.page ? "true" : "false",
          onclick: () => {
            active.page = n;
            const first = firstOnPage(n);
            active.sel = first;
            render();
          },
        }, `Page ${n + 1}`, h("span", { class: "muted" }, ` · ${count}`));
      }),
      total < MAX_PAGES
        ? h("button", {
            type: "button",
            class: "btn sm ghost",
            onclick: () => {
              active.pageCount = total + 1;
              active.page = total;
              active.sel = -1;
              render();
            },
          }, "+ Add page")
        : null,
      onPage.length === 0 ? h("span", { class: "muted builder-pages-hint" }, "Empty page: add cards from the list on the left. Empty pages are left out.") : null,
    );

    const stage = h("div", { class: "builder-stage" },
      topBar,
      pageTabs,
      h("div", { class: "builder-canvas" },
        h("div", { class: `device-frame${active.orient === "landscape" ? " landscape" : ""}` }, gridEl),
      ),
    );

    // Right: Properties panel
    const selItem = active.items[active.sel] || null;
    const propsPane = h("div", { class: "builder-props" },
      h("h3", { style: "font-size:12px;text-transform:uppercase;letter-spacing:.04em;color:var(--text-tertiary);margin:0 0 12px;" }, "Tile Properties"),
      selItem
        ? h("div", { class: "stack" },
            h("strong", { style: "font-size:15px;" }, labelMap[selItem.card] || selItem.card),
            h("div", { class: "row" },
              h("span", { class: "muted" }, "Width"),
              h("div", { class: "inline", style: "gap:6px;" },
                h("button", { type: "button", class: "btn sm", disabled: selItem.w <= 1, onclick: () => { snapshot(); selItem.w--; render(); } }, "−"),
                h("strong", { style: "min-width:18px;text-align:center;" }, String(selItem.w)),
                h("button", { type: "button", class: "btn sm", disabled: selItem.w >= 4, onclick: () => { snapshot(); selItem.w++; render(); } }, "+"),
              ),
            ),
            h("div", { class: "row" },
              h("span", { class: "muted" }, "Height"),
              h("div", { class: "inline", style: "gap:6px;" },
                h("button", { type: "button", class: "btn sm", disabled: selItem.h <= 1, onclick: () => { snapshot(); selItem.h--; render(); } }, "−"),
                h("strong", { style: "min-width:18px;text-align:center;" }, String(selItem.h)),
                h("button", { type: "button", class: "btn sm", disabled: selItem.h >= 4, onclick: () => { snapshot(); selItem.h++; render(); } }, "+"),
              ),
            ),
            h("div", { class: "row" },
              h("span", { class: "muted" }, "Page"),
              h("div", { class: "inline", style: "gap:6px;" },
                h("button", {
                  type: "button",
                  class: "btn sm",
                  "aria-label": "Move to the previous page",
                  disabled: pageOf(selItem) <= 0,
                  onclick: () => { snapshot(); setPage(selItem, pageOf(selItem) - 1); active.page = pageOf(selItem); render(); },
                }, "←"),
                h("strong", { style: "min-width:18px;text-align:center;" }, String(pageOf(selItem) + 1)),
                h("button", {
                  type: "button",
                  class: "btn sm",
                  "aria-label": "Move to the next page",
                  disabled: pageOf(selItem) >= MAX_PAGES - 1,
                  onclick: () => {
                    snapshot();
                    setPage(selItem, pageOf(selItem) + 1);
                    active.page = pageOf(selItem);
                    active.pageCount = Math.max(active.pageCount || 1, active.page + 1);
                    render();
                  },
                }, "→"),
              ),
            ),
            h("div", { class: "row" },
              h("span", { class: "muted" }, "Order"),
              h("div", { class: "inline", style: "gap:6px;" },
                h("button", {
                  type: "button",
                  class: "btn sm",
                  disabled: active.sel <= 0,
                  onclick: () => {
                    snapshot();
                    const [m] = active.items.splice(active.sel, 1);
                    active.items.splice(active.sel - 1, 0, m);
                    active.sel--;
                    render();
                  },
                }, "↑"),
                h("button", {
                  type: "button",
                  class: "btn sm",
                  disabled: active.sel >= active.items.length - 1,
                  onclick: () => {
                    snapshot();
                    const [m] = active.items.splice(active.sel, 1);
                    active.items.splice(active.sel + 1, 0, m);
                    active.sel++;
                    render();
                  },
                }, "↓"),
              ),
            ),
            h("button", {
              type: "button",
              class: "btn sm danger",
              style: "margin-top:8px;",
              onclick: () => {
                snapshot();
                active.items.splice(active.sel, 1);
                active.sel = Math.max(0, active.sel - 1);
                render();
              },
            }, "Remove card"),
          )
        : h("p", { class: "muted", style: "font-size:12px;" }, "Select a tile on the grid to resize, reorder, or remove it."),
    );

    mount.replaceChildren(h("div", { class: "builder-shell" }, catalogPane, stage, propsPane));
  }

  window.LOYBuilder = { open, isOpen, isDirty, requestClose };
})();
