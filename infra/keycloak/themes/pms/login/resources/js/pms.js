/*
 * Cement PMS sign-in behaviour. Everything here is an enhancement: with scripts off, every form still
 * posts to Keycloak and works.
 */
(() => {
  "use strict";

  const $ = (s, r = document) => r.querySelector(s);
  const $$ = (s, r = document) => [...r.querySelectorAll(s)];

  /* ---------------------------------------------------------------- the plant scene (wide screens only) */
  // Loaded only from 1100px, after the form is ready, so tablets and phones never download it. The
  // frame is sandboxed without allow-same-origin: it can animate but can't reach this page or its cookies.
  function scene() {
    const host = $(".pms-scene");
    const src = document.body.dataset.scene;
    if (!host || !src) return;
    const wide = window.matchMedia("(min-width: 1100px)");
    const mount = () => {
      if (!wide.matches || $(".operations-frame", host)) return;
      const frame = document.createElement("iframe");
      frame.className = "operations-frame";
      frame.title = "Interactive cement operations illustration";
      frame.setAttribute("sandbox", "allow-scripts");
      frame.setAttribute("loading", "lazy");
      frame.setAttribute("referrerpolicy", "no-referrer");
      frame.addEventListener("load", () => frame.classList.add("is-ready"), { once: true });
      frame.src = src;
      host.append(frame);
    };
    const later = window.requestIdleCallback || ((fn) => setTimeout(fn, 150));
    later(mount);
    wide.addEventListener("change", mount);
  }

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
            primary.innerHTML = `<span class="pms-spin" aria-hidden="true"></span><span>${form.dataset.pmsSubmit}</span>`;
          }
        });
      });
    }
    // Coming back with the browser's Back button: make the form usable again.
    window.addEventListener("pageshow", (e) => { if (e.persisted) location.reload(); });
  }

  /* ---------------------------------------------------------------- remembered username: "Not you?" */
  function rememberedUser() {
    const chip = $("[data-pms-remembered]");
    if (!chip) return;
    $("[data-pms-not-you]", chip).addEventListener("click", () => {
      const field = $("[data-pms-username-field]");
      const input = $("#username");
      const remember = $("#rememberMe");
      chip.remove();
      field.hidden = false;
      input.value = "";
      if (remember) remember.checked = false;
      $("#password").value = "";
      input.focus();
    });
  }

  /* ---------------------------------------------------------------- six-digit code */
  function otp() {
    const group = $("[data-pms-otp]");
    if (!group) return;
    const target = document.getElementById(group.dataset.pmsOtp);
    const fallback = $("[data-pms-otp-fallback]");
    const boxes = $$("input", group);
    const form = target.form;
    group.hidden = false;
    fallback.hidden = true;
    target.removeAttribute("autofocus");
    const sync = () => {
      target.value = boxes.map((b) => b.value).join("");
      if (target.value.length === boxes.length && /^\d+$/.test(target.value)) form.requestSubmit();
    };
    const fill = (from, digits) => {
      digits.split("").forEach((d, j) => { if (boxes[from + j]) boxes[from + j].value = d; });
      boxes[Math.min(from + digits.length, boxes.length - 1)].focus();
      sync();
    };
    boxes.forEach((box, i) => {
      box.addEventListener("input", () => {
        const digits = box.value.replace(/\D/g, "");
        if (digits.length > 1) { fill(i, digits.slice(0, boxes.length - i)); return; }
        box.value = digits;
        if (digits && boxes[i + 1]) boxes[i + 1].focus();
        sync();
      });
      box.addEventListener("keydown", (e) => {
        if (e.key === "Backspace" && !box.value && boxes[i - 1]) { boxes[i - 1].focus(); boxes[i - 1].value = ""; e.preventDefault(); sync(); }
        else if (e.key === "ArrowLeft" && boxes[i - 1]) { boxes[i - 1].focus(); e.preventDefault(); }
        else if (e.key === "ArrowRight" && boxes[i + 1]) { boxes[i + 1].focus(); e.preventDefault(); }
      });
      box.addEventListener("focus", () => box.select());
      box.addEventListener("paste", (e) => {
        const digits = ((e.clipboardData && e.clipboardData.getData("text")) || "").replace(/\D/g, "");
        if (!digits) return;
        e.preventDefault();
        fill(0, digits.slice(0, boxes.length));
      });
    });
    if (boxes.some((b) => b.getAttribute("aria-invalid") === "true")) boxes.forEach((b) => { b.value = ""; });
    boxes[0].focus();
    for (const radio of $$("[data-pms-otp-device]")) {
      radio.addEventListener("change", () => { $("#selectedCredentialId").value = radio.value; });
    }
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

  function start() {
    scene();
    initials();
    toggles();
    capsLock();
    submits();
    rememberedUser();
    otp();
    passwordRules();
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", start, { once: true });
  else start();
})();
