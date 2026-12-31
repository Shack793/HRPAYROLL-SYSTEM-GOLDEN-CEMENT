"use client";

import * as React from "react";
import { Check, Search, X } from "lucide-react";
import { cn } from "@pms/ui";
import { useApi } from "@/lib/api";
import { faceTone, initialsOf, MEET, type Person } from "@/lib/meet";

/** Colleagues to invite: type a name or a job, pick with a click or Enter, remove with the cross or Backspace. */
export function PeoplePicker({ value, onChange, exclude = [], autoFocus = false }: {
  value: Person[]; onChange: (people: Person[]) => void; exclude?: string[]; autoFocus?: boolean;
}) {
  const directory = useApi<Person[]>(`${MEET}/directory`, undefined, { refetchInterval: 60_000 });
  const [q, setQ] = React.useState("");
  const [open, setOpen] = React.useState(false);
  const [active, setActive] = React.useState(0);
  const input = React.useRef<HTMLInputElement>(null);
  const chosen = new Set(value.map((p) => p.id));
  const hidden = new Set(exclude);
  const needle = q.trim().toLowerCase();
  const matches = (directory.data ?? [])
    .filter((p) => !hidden.has(p.id))
    .filter((p) => !needle || p.name.toLowerCase().includes(needle) || p.detail.toLowerCase().includes(needle))
    .sort((a, b) => Number(b.online) - Number(a.online) || a.name.localeCompare(b.name))
    .slice(0, 8);

  React.useEffect(() => { setActive(0); }, [needle]);

  const toggle = (p: Person) => {
    onChange(chosen.has(p.id) ? value.filter((v) => v.id !== p.id) : [...value, p]);
    setQ("");
    input.current?.focus();
  };

  const onKey = (e: React.KeyboardEvent<HTMLInputElement>) => {
    if (e.key === "ArrowDown") { e.preventDefault(); setOpen(true); setActive((i) => Math.min(i + 1, matches.length - 1)); }
    else if (e.key === "ArrowUp") { e.preventDefault(); setActive((i) => Math.max(i - 1, 0)); }
    else if (e.key === "Enter" && open && matches[active]) { e.preventDefault(); toggle(matches[active]); }
    else if (e.key === "Escape" && open) { e.stopPropagation(); setOpen(false); }
    else if (e.key === "Backspace" && !q && value.length) onChange(value.slice(0, -1));
  };

  return (
    <div className="emeet-picker" data-open={open && matches.length > 0 ? "" : undefined}>
      <div className="emeet-picker-box" onClick={() => input.current?.focus()}>
        <Search className="emeet-picker-search" aria-hidden />
        {value.map((p) => (
          <span key={p.id} className="emeet-chip" data-tone={faceTone(p.id)}>
            <span className="emeet-chip-face" aria-hidden>{initialsOf(p.name)}</span>
            <span className="truncate">{p.name}</span>
            <button type="button" aria-label={`Remove ${p.name}`} onClick={(e) => { e.stopPropagation(); toggle(p); }}><X /></button>
          </span>
        ))}
        <input
          ref={input}
          value={q}
          autoFocus={autoFocus}
          onChange={(e) => { setQ(e.target.value); setOpen(true); }}
          onFocus={() => setOpen(true)}
          onBlur={() => window.setTimeout(() => setOpen(false), 120)}
          onKeyDown={onKey}
          placeholder={value.length ? "Add more people" : "Search colleagues by name or job"}
          aria-label="Invite colleagues"
          role="combobox"
          aria-expanded={open && matches.length > 0}
          aria-controls="emeet-picker-list"
          aria-autocomplete="list"
        />
      </div>
      {open && matches.length > 0 ? (
        <ul id="emeet-picker-list" className="emeet-picker-list scrollbar-thin" role="listbox" aria-label="Colleagues">
          {matches.map((p, i) => (
            <li key={p.id} role="option" aria-selected={chosen.has(p.id)} data-active={i === active || undefined}
              onMouseDown={(e) => e.preventDefault()} onMouseEnter={() => setActive(i)} onClick={() => toggle(p)}>
              <span className="emeet-face" data-tone={faceTone(p.id)} aria-hidden>
                {initialsOf(p.name)}
                {p.online ? <i className="emeet-face-online" /> : null}
              </span>
              <span className="min-w-0 flex-1">
                <strong className="block truncate">{p.name}</strong>
                <small className="block truncate">{p.detail}{p.online ? " · online" : ""}</small>
              </span>
              <span className={cn("emeet-picker-tick", chosen.has(p.id) && "is-on")} aria-hidden><Check /></span>
            </li>
          ))}
        </ul>
      ) : null}
      {open && directory.data && matches.length === 0 && needle ? (
        <p className="emeet-picker-none">No colleague matches “{q.trim()}”.</p>
      ) : null}
    </div>
  );
}
