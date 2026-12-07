"use client";

import * as React from "react";

/** "4450.5" → "4,450.5"; keeps what is being typed ("12." stays "12.") so the field never fights the typist. */
export function groupDigits(raw: string): string {
  if (!raw) return raw;
  const [whole = "", fraction] = raw.split(".");
  const grouped = whole.replace(/^0+(?=\d)/, "").replace(/\B(?=(\d{3})+(?!\d))/g, ",");
  return fraction === undefined ? grouped : `${grouped || "0"}.${fraction}`;
}

/** Digits and one point only, to at most `decimals` places (none for whole numbers). */
export function plainDigits(typed: string, decimals: number): string {
  const kept = typed.replace(/[^\d.]/g, "");
  if (!decimals) return kept.replace(/\..*$/, "");
  const [whole = "", ...rest] = kept.split(".");
  return rest.length ? `${whole}.${rest.join("").slice(0, decimals)}` : whole;
}

/**
 * Props for a text field that shows thousands separators while you type and hands back plain digits
 * ("4,450.00" on screen, "4450.00" to the form). The caret stays after the digit it followed.
 */
export function useGroupedField(value: string, onChange: (plain: string) => void, decimals = 2) {
  const ref = React.useRef<HTMLInputElement>(null);
  const caret = React.useRef<number | null>(null);
  React.useLayoutEffect(() => {
    const el = ref.current;
    const want = caret.current;
    if (!el || want === null || document.activeElement !== el) return;
    caret.current = null;
    let seen = 0, at = 0;
    while (at < el.value.length && seen < want) { if (el.value[at] !== ",") seen++; at++; }
    el.setSelectionRange(at, at);
  });
  return {
    ref,
    value: groupDigits(value),
    inputMode: (decimals ? "decimal" : "numeric") as React.HTMLAttributes<HTMLInputElement>["inputMode"],
    onChange: (e: React.ChangeEvent<HTMLInputElement>) => {
      const before = e.target.value.slice(0, e.target.selectionStart ?? e.target.value.length);
      caret.current = before.replace(/[^\d.]/g, "").length;
      onChange(plainDigits(e.target.value, decimals));
    },
  };
}
