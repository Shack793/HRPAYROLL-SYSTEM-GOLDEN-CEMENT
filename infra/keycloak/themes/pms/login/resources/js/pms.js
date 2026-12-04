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
  function passwordRules() {
    const form = $("form[data-pms-policy]");
    if (!form) return;
    const d = form.dataset;
    const num = (v) => Number(v || -1);
    const pw = $("#password-new"), again = $("#password-confirm");
    const match = $("[data-pms-match]"), meter = $("[data-pms-meter]");
    const count = (re, v) => (v.match(re) || []).length;
    const rules = {
      length: (v) => v.length >= num(d.length),
      max: (v) => num(d.maxLength) < 0 || v.length <= num(d.maxLength),
      upper: (v) => count(/\p{Lu}/gu, v) >= num(d.upper),
      lower: (v) => count(/\p{Ll}/gu, v) >= num(d.lower),
      digits: (v) => count(/\p{Nd}/gu, v) >= num(d.digits),
      special: (v) => count(/[^\p{L}\p{Nd}]/gu, v) >= num(d.special),
      username: (v) => v.length > 0 && !(d.username && v.toLowerCase().includes(d.username.toLowerCase())),
    };
    const items = $$("[data-rule]", form);
    const check = () => {
      const v = pw.value;
      let met = 0;
      for (const li of items) {
        const ok = v.length > 0 && rules[li.dataset.rule](v);
        li.classList.toggle("is-met", ok && li.dataset.rule !== "max");
        if (li.dataset.rule === "max") li.classList.toggle("is-over", !ok);
        if (ok) met++;
      }
      const share = items.length ? met / items.length : 0;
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
