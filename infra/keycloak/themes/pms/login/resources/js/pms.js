/*
 * Cement PMS sign-in behaviour. Everything here is an enhancement: with scripts off, every form still
 * posts to Keycloak and works.
 */
(() => {
  "use strict";

  const $ = (s, r = document) => r.querySelector(s);
  const $$ = (s, r = document) => [...r.querySelectorAll(s)];

  /* ---------------------------------------------------------------- initials */
  function initials() {
    for (const el of $$("[data-initials]")) {
      const name = (el.dataset.initials || "").replace(/@.*$/, "");
      const parts = name.split(/[\s._-]+/).filter(Boolean);
      el.textContent = (parts.length > 1 ? parts[0][0] + parts[1][0] : name.slice(0, 2)).toUpperCase();
    }
  }

  /* ---------------------------------------------------------------- show / hide password */
  function toggles() {
    for (const btn of $$("[data-pms-toggle]")) {
      const fields = btn.dataset.pmsToggle.split(" ").map((id) => document.getElementById(id)).filter(Boolean);
      btn.addEventListener("click", () => {
        const show = fields[0].type === "password";
        const main = fields[0];
        const start = main.selectionStart, end = main.selectionEnd;
        for (const f of fields) f.type = show ? "text" : "password";
        btn.setAttribute("aria-pressed", String(show));
        btn.setAttribute("aria-label", show ? btn.dataset.labelHide : btn.dataset.labelShow);
        main.focus({ preventScroll: true });
        try { main.setSelectionRange(start, end); } catch { /* not every input type allows it */ }
      });
    }
  }

  /* ---------------------------------------------------------------- Caps Lock */
  function capsLock() {
    for (const note of $$("[data-pms-caps]")) {
      const input = document.getElementById(note.dataset.pmsCaps);
      if (!input) continue;
      const check = (e) => { if (e.getModifierState) note.hidden = !e.getModifierState("CapsLock"); };
      input.addEventListener("keydown", check);
      input.addEventListener("keyup", check);
      input.addEventListener("blur", () => { note.hidden = true; });
    }
  }

  /* ---------------------------------------------------------------- one submit, with a visible state */
  function submits() {
    for (const form of $$("form[data-pms-submit]")) {
      form.addEventListener("submit", (e) => {
        if (form.dataset.sent) { e.preventDefault(); return; }
        form.dataset.sent = "1";
        // Disabled buttons aren't posted, so keep the one that was pressed (Keycloak reads "cancel-aia").
        const pressed = e.submitter;
        if (pressed && pressed.name) {
          const keep = document.createElement("input");
          keep.type = "hidden"; keep.name = pressed.name; keep.value = pressed.value || "";
          form.append(keep);
        }
        const primary = pressed && pressed.classList.contains("pms-btn") ? pressed : $(".pms-btn-primary", form);
        requestAnimationFrame(() => {
          for (const b of $$("button[type=submit]", form)) b.disabled = true;
          if (primary) {
            primary.setAttribute("aria-busy", "true");
            primary.textContent = form.dataset.pmsSubmit;
          }
        });
      });
    }
    // Coming back with the browser's Back button: make the form usable again.
    window.addEventListener("pageshow", (e) => { if (e.persisted) location.reload(); });
  }

  /* ---------------------------------------------------------------- new password: rules as you type */
  /** The passwords Keycloak blocks, built from pms-common.js exactly as scripts/build-password-blocklist.py builds them. */
  function commonPasswords() {
    const c = window.PMS_COMMON;
    if (!c) return null;
    const out = new Set(c.runs);
    const fits = (s) => s.length >= c.min && s.length <= c.max;
    for (const w of c.words) {
      for (const y of c.years) {
        for (const j of c.joins) {
          for (const t of c.tails) {
            const a = w + j + y + t;
            if (fits(a)) out.add(a.toLowerCase());
            if (j === "") {
              const b = y + w + t;
              if (fits(b)) out.add(b.toLowerCase());
            }
          }
        }
      }
      for (const t of c.suffixes) {
        const a = w + t;
        if (fits(a)) out.add(a.toLowerCase());
      }
    }
    for (const a of c.allowed) out.delete(a);
    return out;
  }

  function passwordRules() {
    const form = $("form[data-pms-policy]");
    if (!form) return;
    const d = form.dataset;
    const num = (v) => Number(v || -1);
    const pw = $("#password-new"), again = $("#password-confirm");
    const match = $("[data-pms-match]"), meter = $("[data-pms-meter]");
    const count = (re, v) => (v.match(re) || []).length;
    // The blocked list, rebuilt once from the same recipe as Keycloak's (pms-common.js), on first use.
    let common;
    const isCommon = (v) => {
      if (common === undefined) common = commonPasswords();
      return !!common && common.has(v.toLowerCase());
    };
    const rules = {
      length: (v) => v.length >= num(d.length),
      upper: (v) => count(/\p{Lu}/gu, v) >= num(d.upper),
      lower: (v) => count(/\p{Ll}/gu, v) >= num(d.lower),
      digits: (v) => count(/\p{Nd}/gu, v) >= num(d.digits),
      special: (v) => count(/[^\p{L}\p{Nd}]/gu, v) >= num(d.special),
      username: (v) => v.length > 0 && !(d.username && v.toLowerCase().includes(d.username.toLowerCase())),
      common: (v) => !isCommon(v),
    };
    const items = $$("[data-rule]", form);
    const tooLong = $("[data-pms-too-long]", form);
    const check = () => {
      const v = pw.value;
      let met = 0;
      // "Not a common password" is judged once the other rules are met: a half-typed password isn't worth judging.
      const others = items.filter((li) => li.dataset.rule !== "common").every((li) => v.length > 0 && rules[li.dataset.rule](v));
      for (const li of items) {
        const rule = li.dataset.rule;
        const ok = v.length > 0 && (rule === "common" ? others && rules.common(v) : rules[rule](v));
        li.classList.toggle("is-met", ok);
        li.classList.toggle("is-over", rule === "common" && others && !ok);
        if (ok) met++;
      }
      const over = num(d.maxLength) > 0 && v.length > num(d.maxLength);
      if (tooLong) tooLong.hidden = !over;
      const share = items.length ? (over ? Math.min(met, items.length - 1) : met) / items.length : 0;
      meter.style.width = `${Math.round(share * 100)}%`;
      meter.style.backgroundColor = share === 1 ? "var(--accent)" : share >= 0.6 ? "var(--warn)" : "var(--bad)";
      if (again.value) {
        const same = again.value === v;
        match.textContent = same ? match.dataset.yes : match.dataset.no;
        match.classList.toggle("is-good", same);
        match.classList.toggle("is-bad", !same);
      } else {
        match.textContent = "";
        match.classList.remove("is-good", "is-bad");
      }
    };
    pw.addEventListener("input", check);
    again.addEventListener("input", check);
  }

  /* ------------------------------------------------------------ register link */
  // The link names the app's configured address. Reached through another one (a forwarded port), it should open
  // the app where the person came from: the return address this sign-in already accepted (redirect_uri, or the
  // "ru" in client_data on the pages after a first attempt).
  function registerLink() {
    const link = $('a.pms-link[href$="/register"]');
    if (!link) return;
    const params = new URLSearchParams(location.search);
    let back = params.get("redirect_uri");
    if (!back && params.get("client_data")) {
      try { back = JSON.parse(atob(params.get("client_data").replace(/-/g, "+").replace(/_/g, "/"))).ru; } catch { back = null; }
    }
    if (!back) return;
    try {
      const configured = new URL(link.href);
      const origin = new URL(back).origin;
      if (origin !== configured.origin) link.href = origin + configured.pathname;
    } catch { /* keep the configured link */ }
  }

  function start() {
    registerLink();
    initials();
    toggles();
    capsLock();
    submits();
    passwordRules();
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", start, { once: true });
  else start();
})();

// Required enrollment uses Keycloak's own form and validation inside a native accessible modal.
(() => {
  const dialog = document.getElementById("pms-enrollment-dialog");
  if (!dialog) return;
  dialog.removeAttribute("open");
  dialog.showModal();
  dialog.addEventListener("cancel", (event) => event.preventDefault());
  const connect = dialog.querySelector("[data-pms-connect]");
  const verify = dialog.querySelector("[data-pms-verify]");
  const next = dialog.querySelector("[data-pms-next]");
  const back = dialog.querySelector("[data-pms-back]");
  const show = (verification) => {
    connect.hidden = verification;
    verify.hidden = !verification;
    dialog.querySelector("[data-pms-connect-label]").classList.toggle("is-active", !verification);
    dialog.querySelector("[data-pms-verify-label]").classList.toggle("is-active", verification);
    if (verification) dialog.querySelector("#totp").focus();
    else next.focus();
  };
  next.hidden = false;
  back.hidden = false;
  next.addEventListener("click", () => show(true));
  back.addEventListener("click", () => show(false));
  dialog.querySelector("[data-pms-copy-key]").addEventListener("click", async (event) => {
    try {
      await navigator.clipboard.writeText(dialog.querySelector("#pms-setup-key").textContent.trim());
      event.target.textContent = "Copied";
    } catch {
      const selection = window.getSelection();
      const range = document.createRange();
      range.selectNodeContents(dialog.querySelector("#pms-setup-key"));
      selection.removeAllRanges(); selection.addRange(range);
    }
  });
  dialog.querySelector("#totp").addEventListener("input", (event) => { event.target.value = event.target.value.replace(/\D/g, ""); });
  show(!!dialog.querySelector('[aria-invalid="true"], [role="alert"]'));
})();
