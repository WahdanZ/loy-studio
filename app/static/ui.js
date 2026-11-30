/* LOY Studio shared UI primitives (P0-02, P0-03).
 * Vanilla JS, no build step. Exposed on window.LOYUI.
 */
(() => {
  "use strict";

  let overlayEl = null;
  let activeCleanup = null;
  let capabilities = {};

  function ensureOverlay() {
    if (!overlayEl || !document.body.contains(overlayEl)) {
      overlayEl = document.getElementById("uiOverlay");
      if (!overlayEl) {
        overlayEl = document.createElement("div");
        overlayEl.id = "uiOverlay";
        document.body.appendChild(overlayEl);
      }
    }
    return overlayEl;
  }

  function ensureToastStack() {
    let box = document.getElementById("uiToasts");
    if (!box) {
      box = document.createElement("div");
      box.id = "uiToasts";
      box.className = "ui-toasts";
      box.setAttribute("aria-live", "polite");
      box.setAttribute("aria-atomic", "false");
      document.body.appendChild(box);
    }
    return box;
  }

  function h(tag, attrs, ...kids) {
    const el = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs || {})) {
      if (v == null || v === false) continue;
      if (k === "class" || k === "className") el.className = v;
      else if (k === "style" && typeof v === "string") el.style.cssText = v;
      else if (k === "html") el.innerHTML = v;
      else if (k === "checked") el.checked = Boolean(v);
      else if (k === "value") el.value = v;
      else if (k === "disabled") el.disabled = Boolean(v);
      else if (k.startsWith("on") && typeof v === "function") el.addEventListener(k.slice(2), v);
      else el.setAttribute(k, v === true ? "" : String(v));
    }
    for (const kid of kids.flat(Infinity)) {
      if (kid != null && kid !== false) {
        el.append(kid instanceof Node ? kid : String(kid));
      }
    }
    return el;
  }

  function icon(id, cls = "") {
    const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    svg.setAttribute("class", cls ? `ico ${cls}` : "ico");
    svg.setAttribute("aria-hidden", "true");
    const use = document.createElementNS("http://www.w3.org/2000/svg", "use");
    use.setAttribute("href", id.startsWith("#") ? id : `#${id}`);
    svg.appendChild(use);
    return svg;
  }

  function toast(msgOrOpts, maybeAction) {
    const opts = typeof msgOrOpts === "string"
      ? { msg: msgOrOpts, action: maybeAction }
      : (msgOrOpts || {});
    const msg = opts.msg || "";
    const action = opts.action || null;
    const duration = typeof opts.duration === "number" ? opts.duration : 4500;
    const box = ensureToastStack();
    const el = h(
      "div",
      { class: "ui-toast", role: "status" },
      h("span", {}, msg),
      action
        ? h("button", {
            type: "button",
            class: "btn sm",
            onclick: () => {
              el.remove();
              if (typeof action.fn === "function") action.fn();
            },
          }, action.label)
        : null,
    );
    while (box.children.length >= 2) box.firstChild.remove();
    box.appendChild(el);
    if (duration > 0) {
      setTimeout(() => { if (el.parentNode) el.remove(); }, duration);
    }
    return el;
  }

  function closeOverlay() {
    if (activeCleanup) {
      const fn = activeCleanup;
      activeCleanup = null;
      fn();
    }
    const target = overlayEl || document.getElementById("uiOverlay");
    if (target) target.replaceChildren();
  }

  /** Show a custom overlay. `cleanup` runs however it closes, including when another overlay replaces it. */
  function openOverlay(node, cleanup = null) {
    closeOverlay();
    activeCleanup = typeof cleanup === "function" ? cleanup : null;
    ensureOverlay().appendChild(node);
  }

  function focusables(root) {
    return Array.from(
      root.querySelectorAll('button:not([disabled]), [href], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])')
    );
  }

  function dialog({
    title,
    body,
    confirm = "Confirm",
    cancel = "Cancel",
    danger = false,
    extra = null,
    onConfirm = null,
    onCancel = null,
  } = {}) {
    closeOverlay();
    const trigger = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    const titleId = `uiDlgTitle-${Date.now()}`;
    const bodyId = `uiDlgBody-${Date.now()}`;

    return new Promise((resolve) => {
      let settled = false;
      const finish = (ok) => {
        if (settled) return;
        settled = true;
        closeOverlay();
        if (trigger && typeof trigger.focus === "function" && document.contains(trigger)) {
          trigger.focus();
        }
        resolve(ok);
        if (ok && typeof onConfirm === "function") onConfirm();
        if (!ok && typeof onCancel === "function") onCancel();
      };

      const bodyNode = typeof body === "string"
        ? h("p", { id: bodyId, class: "ui-dialog-body" }, body)
        : (body ? h("div", { id: bodyId, class: "ui-dialog-body" }, body) : null);

      const cancelBtn = h("button", { type: "button", class: "btn", onclick: () => finish(false) }, cancel);
      const confirmBtn = h(
        "button",
        { type: "button", class: `btn ${danger ? "danger-fill" : "primary"}`, onclick: () => finish(true) },
        confirm,
      );

      const box = h(
        "div",
        {
          class: "ui-dialog",
          role: "alertdialog",
          "aria-modal": "true",
          "aria-labelledby": titleId,
          "aria-describedby": bodyNode ? bodyId : null,
        },
        h("h2", { id: titleId }, title || ""),
        bodyNode,
        extra || null,
        h("div", { class: "ui-dialog-actions" }, cancelBtn, confirmBtn),
      );

      const backdrop = h(
        "div",
        {
          class: "ui-dialog-back",
          onclick: (e) => { if (e.target === backdrop) finish(false); },
        },
        box,
      );

      const onKeyDown = (e) => {
        if (e.key === "Escape") {
          e.preventDefault();
          e.stopPropagation();
          finish(false);
          return;
        }
        if (e.key === "Tab") {
          const items = focusables(box);
          if (!items.length) return;
          const first = items[0];
          const last = items[items.length - 1];
          if (e.shiftKey && document.activeElement === first) {
            e.preventDefault();
            last.focus();
          } else if (!e.shiftKey && document.activeElement === last) {
            e.preventDefault();
            first.focus();
          }
        }
      };

      document.addEventListener("keydown", onKeyDown, true);
      activeCleanup = () => {
        document.removeEventListener("keydown", onKeyDown, true);
        if (!settled) {
          settled = true;
          resolve(false);
        }
      };

      ensureOverlay().appendChild(backdrop);
      (danger ? cancelBtn : confirmBtn).focus();
    });
  }

  function menu(anchor, items) {
    closeOverlay();
    const trigger = anchor instanceof HTMLElement ? anchor : (document.activeElement instanceof HTMLElement ? document.activeElement : null);
    const triggerKey = trigger && trigger.dataset ? trigger.dataset.focusKey : null;

    const dismiss = (restoreFocus = true) => {
      closeOverlay();
      if (!restoreFocus) return;
      if (trigger && typeof trigger.focus === "function" && document.contains(trigger)) {
        trigger.focus();
      } else if (triggerKey) {
        const ref = document.querySelector(`[data-focus-key="${CSS.escape(triggerKey)}"]`);
        if (ref && typeof ref.focus === "function") ref.focus();
      }
    };

    const m = h(
      "div",
      { class: "ui-menu", role: "menu" },
      ...(items || []).map((it) => {
        if (it === "-") return h("hr");
        if (it.label && !it.fn) return h("div", { class: "ui-menu-label" }, it.label);
        return h(
          "button",
          {
            type: "button",
            role: "menuitem",
            disabled: Boolean(it.disabled),
            onclick: () => {
              dismiss(false);
              if (typeof it.fn === "function") it.fn();
            },
          },
          it.icon ? icon(it.icon, "sm") : null,
          h("span", {}, it.text || ""),
          it.check ? h("span", { class: "ui-menu-check", "aria-hidden": "true" }, "✓") : null,
        );
      }),
    );

    const back = h("div", { class: "ui-menu-back", onclick: () => dismiss(true) });

    const onKeyDown = (e) => {
      const btns = Array.from(m.querySelectorAll('button[role="menuitem"]:not([disabled])'));
      if (e.key === "Escape") {
        e.preventDefault();
        e.stopPropagation();
        dismiss(true);
      } else if (e.key === "ArrowDown" && btns.length) {
        e.preventDefault();
        const idx = btns.indexOf(document.activeElement);
        btns[(idx + 1) % btns.length].focus();
      } else if (e.key === "ArrowUp" && btns.length) {
        e.preventDefault();
        const idx = btns.indexOf(document.activeElement);
        btns[(idx - 1 + btns.length) % btns.length].focus();
      }
    };

    document.addEventListener("keydown", onKeyDown, true);
    activeCleanup = () => document.removeEventListener("keydown", onKeyDown, true);

    ensureOverlay().append(back, m);

    if (anchor && typeof anchor.getBoundingClientRect === "function") {
      const r = anchor.getBoundingClientRect();
      const mw = Math.max(m.offsetWidth || 220, 220);
      const mh = m.offsetHeight || 160;
      m.style.left = `${Math.max(8, Math.min(window.innerWidth - mw - 8, r.left))}px`;
      m.style.top = `${Math.max(8, Math.min(window.innerHeight - mh - 8, r.bottom + 4))}px`;
    }
    const firstBtn = m.querySelector('button[role="menuitem"]:not([disabled])');
    if (firstBtn) firstBtn.focus();
  }

  function switchEl({ checked = false, label = "", ariaLabel = "", disabled = false, onChange = null } = {}) {
    let isChecked = Boolean(checked);
    const btn = h("button", {
      type: "button",
      class: "ui-switch",
      role: "switch",
      "aria-checked": isChecked ? "true" : "false",
      "aria-label": ariaLabel || label || null,
      disabled,
      onclick: () => {
        if (btn.disabled) return;
        isChecked = !isChecked;
        btn.setAttribute("aria-checked", isChecked ? "true" : "false");
        if (typeof onChange === "function") onChange(isChecked, btn);
      },
    });
    if (!label) return btn;
    return h("label", { class: "ui-switch-wrap" }, btn, h("span", {}, label));
  }

  function openInspector(content) {
    const el = document.getElementById("inspector");
    const shell = document.getElementById("appShell");
    if (!el || !shell) return;
    el.replaceChildren();
    if (content instanceof Node) el.appendChild(content);
    else if (typeof content === "string") el.textContent = content;
    shell.classList.add("has-inspector");
  }

  function closeInspector() {
    const el = document.getElementById("inspector");
    const shell = document.getElementById("appShell");
    if (el) el.replaceChildren();
    if (shell) shell.classList.remove("has-inspector");
  }

  function sheet({ title, content, onClose = null } = {}) {
    closeOverlay();
    const trigger = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    const titleId = `uiSheetTitle-${Date.now()}`;
    const finish = () => {
      closeOverlay();
      if (trigger && typeof trigger.focus === "function" && document.contains(trigger)) {
        trigger.focus();
      }
      if (typeof onClose === "function") onClose();
    };
    const closeBtn = h("button", { type: "button", class: "btn sm ghost", "aria-label": "Close", onclick: finish }, icon("i-x", "sm"));
    const box = h(
      "div",
      { class: "ui-dialog ui-sheet", role: "dialog", "aria-modal": "true", "aria-labelledby": titleId },
      h("div", { class: "ui-sheet-head" }, h("h2", { id: titleId }, title || ""), closeBtn),
      content || null,
    );
    const back = h("div", { class: "ui-dialog-back", onclick: (e) => { if (e.target === back) finish(); } }, box);
    const onKeyDown = (e) => {
      if (e.key === "Escape") {
        e.preventDefault();
        e.stopPropagation();
        finish();
      }
    };
    document.addEventListener("keydown", onKeyDown, true);
    activeCleanup = () => document.removeEventListener("keydown", onKeyDown, true);
    ensureOverlay().appendChild(back);
    const primary = box.querySelector(".btn.primary");
    (primary || closeBtn).focus();
    return finish;
  }

  function setCapabilities(caps) {
    if (caps && typeof caps === "object") {
      capabilities = { ...caps };
    }
  }

  function can(flag) {
    return Boolean(capabilities && capabilities[flag]);
  }

  window.LOYUI = {
    h,
    icon,
    toast,
    dialog,
    sheet,
    menu,
    switchEl,
    openInspector,
    closeInspector,
    closeOverlay,
    openOverlay,
    setCapabilities,
    can,
  };
})();
