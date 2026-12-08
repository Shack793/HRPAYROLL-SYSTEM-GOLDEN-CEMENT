"use client";

import { Button, cn, toast } from "@pms/ui";
import { Check, Copy, Eye, EyeOff, Sparkles } from "lucide-react";
import * as React from "react";

/** The sign-in service's password rules, as people read them. The server checks them again. */
const RULES: { label: string; ok: (p: string) => boolean }[] = [
  { label: "12 or more characters", ok: (p) => p.length >= 12 && p.length <= 64 },
  { label: "Capital and small letters", ok: (p) => /\p{Lu}/u.test(p) && /\p{Ll}/u.test(p) },
  { label: "A number", ok: (p) => /\p{Nd}/u.test(p) },
  { label: "A symbol like ! @ # ?", ok: (p) => /[^\p{L}\p{Nd}]/u.test(p) },
];

export function passwordOk(password: string, email: string) {
  return RULES.every((r) => r.ok(password)) && password.toLowerCase() !== email.trim().toLowerCase();
}

// No 0/O/o, 1/l/I: these get read out over the phone or copied from a screen.
const UPPER = "ABCDEFGHJKMNPQRSTUVWXYZ";
const LOWER = "abcdefghjkmnpqrstuvwxyz";
const DIGITS = "23456789";
const SYMBOLS = "!@#$%*?+=";

/** A strong password that meets every rule, from the browser's secure random source. */
export function suggestPassword(length = 14) {
  const pick = (from: string) => from[crypto.getRandomValues(new Uint32Array(1))[0] % from.length];
  const all = UPPER + LOWER + DIGITS + SYMBOLS;
  const chars = [pick(UPPER), pick(LOWER), pick(DIGITS), pick(SYMBOLS)];
  while (chars.length < length) chars.push(pick(all));
  for (let i = chars.length - 1; i > 0; i--) {
    const j = crypto.getRandomValues(new Uint32Array(1))[0] % (i + 1);
    [chars[i], chars[j]] = [chars[j], chars[i]];
  }
  return chars.join("");
}

/**
 * A password the owner sets for someone on their team: show or hide it, copy it, or let us suggest a strong
 * one. The rules tick as they're met, so the Add button never fails on a weak password.
 */
export function PasswordField({ value, onChange, email, label = "Password", hint }: {
  value: string; onChange: (v: string) => void; email: string; label?: string; hint?: React.ReactNode;
}) {
  const id = React.useId();
  const [show, setShow] = React.useState(false);
  const sameAsEmail = !!value && value.toLowerCase() === email.trim().toLowerCase();
  return (
    <div className="grid gap-1.5">
      <div className="flex items-center justify-between gap-3">
        <label htmlFor={id} className="text-[13px] font-medium text-fg">{label}</label>
        <button type="button" onClick={() => { onChange(suggestPassword()); setShow(true); }}
          className="inline-flex items-center gap-1 rounded text-[12.5px] font-semibold text-accent hover:underline focus-visible:outline-2 focus-visible:outline-accent">
          <Sparkles className="size-3.5" />Suggest one
        </button>
      </div>
      <div className="relative">
        <input id={id} type={show ? "text" : "password"} value={value} onChange={(e) => onChange(e.target.value)} maxLength={64}
          autoComplete="new-password" autoCapitalize="off" autoCorrect="off" spellCheck={false} aria-describedby={`${id}-rules`}
          className={cn("h-9 w-full rounded-lg border border-border-strong bg-surface pl-3 pr-[72px] text-sm text-fg outline-none transition-[border,box-shadow]",
            "placeholder:text-faint focus:border-accent focus:ring-3 focus:ring-[var(--glow)]", show && value && "font-mono tracking-wide")} />
        <span className="absolute inset-y-0 right-0.5 flex items-center">
          <Button type="button" size="icon-sm" variant="ghost" aria-label={show ? "Hide password" : "Show password"} onClick={() => setShow((s) => !s)}>
            {show ? <EyeOff /> : <Eye />}
          </Button>
          <Button type="button" size="icon-sm" variant="ghost" aria-label="Copy password" disabled={!value}
            onClick={() => navigator.clipboard?.writeText(value).then(() => toast.success("Password copied"), () => toast.error("Couldn't copy; select it instead"))}>
            <Copy />
          </Button>
        </span>
      </div>
      <ul id={`${id}-rules`} className="grid grid-cols-2 gap-x-3 gap-y-1 pt-0.5 text-[12px]" aria-label="Password rules">
        {RULES.map((r) => {
          const ok = r.ok(value);
          return (
            <li key={r.label} className={cn("flex items-center gap-1.5 transition-colors", ok ? "text-good" : "text-muted")}>
              <span className={cn("grid size-3.5 shrink-0 place-items-center rounded-full border transition-colors",
                ok ? "border-good bg-good text-white" : "border-border-strong")}>{ok ? <Check className="size-2.5" strokeWidth={3} /> : null}</span>
              {r.label}<span className="sr-only">{ok ? " (met)" : " (not yet)"}</span>
            </li>
          );
        })}
      </ul>
      {sameAsEmail ? <p className="text-[12.5px] text-bad">It can't be the same as their email address.</p> : hint ? <p className="text-[12.5px] text-muted">{hint}</p> : null}
    </div>
  );
}
