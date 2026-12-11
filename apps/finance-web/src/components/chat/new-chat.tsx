"use client";

import { Dialog, cn, Input, Skeleton } from "@pms/ui";
import { Building2, Search, Store, UserRound } from "lucide-react";
import * as React from "react";
import { useApi } from "@/lib/api";
import { CHAT, onlineLabel, type ChatContacts, type ChatTarget } from "@/lib/chat";
import { Avatar } from "./thread";

const PLANT = new Set(["WEIGHBRIDGE", "GATE", "LOADING_BAY", "APPOINTMENTS"]);

function useDebounced<T>(value: T, ms = 250): T {
  const [v, setV] = React.useState(value);
  React.useEffect(() => {
    const t = setTimeout(() => setV(value), ms);
    return () => clearTimeout(t);
  }, [value, ms]);
  return v;
}

/** Who to write to: a desk, a colleague, a distributor (staff at Sales or Accounts), or the distributor's retailers. */
export function NewChat({ open, onOpenChange, onPick }: { open: boolean; onOpenChange: (open: boolean) => void; onPick: (t: ChatTarget) => void }) {
  const [q, setQ] = React.useState("");
  const query = useDebounced(q.trim());
  const contacts = useApi<ChatContacts>(open ? `${CHAT}/contacts` : null, { q: query }, { keepPrevious: true, refetchInterval: 15_000 });
  const [as, setAs] = React.useState<string | undefined>();
  const data = contacts.data;
  const asDesk = as ?? data?.myDesks[0];
  React.useEffect(() => { if (!open) setQ(""); }, [open]);

  const pick = (t: ChatTarget) => {
    onPick({ ...t, asDesk: t.toType === "USER" ? undefined : asDesk });
    onOpenChange(false);
  };
  const text = query.toLowerCase();
  const desks = (data?.desks ?? []).filter((d) => d.code !== asDesk && (!text || d.label.toLowerCase().includes(text)));
  const canWriteDistributors = data?.staff && asDesk && !PLANT.has(asDesk);

  return (
    <Dialog open={open} onOpenChange={onOpenChange} title="New message">
      <div className="grid gap-4">
        {data && data.myDesks.length > 1 ? (
          <div className="flex flex-wrap items-center gap-2 text-[13px]">
            <span className="text-muted">Write as</span>
            {data.myDesks.map((d) => (
              <button key={d} type="button" onClick={() => setAs(d)} aria-pressed={asDesk === d}
                className={cn("rounded-full px-3 py-1 font-medium ring-1", asDesk === d ? "bg-accent-soft text-accent-ink ring-accent/30" : "text-muted ring-border hover:text-fg")}>
                {data.desks.find((x) => x.code === d)?.label ?? d}
              </button>
            ))}
          </div>
        ) : null}
        {!data?.retailer ? (
          <div className="relative">
            <Search className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-faint" />
            <Input autoFocus value={q} onChange={(e) => setQ(e.target.value)} placeholder={data?.staff ? "Desk, person or distributor" : "Search"} className="pl-9" aria-label="Search contacts" />
          </div>
        ) : null}

        {!data ? <div className="grid gap-2">{[0, 1, 2].map((i) => <Skeleton key={i} className="h-12" />)}</div> : (
          <div className="grid max-h-[55vh] gap-4 overflow-y-auto pr-1 scrollbar-thin">
            {data.retailer ? (
              <Section title="Your distributor">
                {data.distributors.map((d) => (
                  <Row key={d.id} label={d.name} detail={d.code} type="CUSTOMER" online={d.online > 0} onClick={() => pick({ toType: "CUSTOMER", toKey: d.id })} />
                ))}
              </Section>
            ) : null}
            {desks.length ? (
              <Section title="Desks">
                {desks.map((d) => (
                  <Row key={d.code} label={d.label} type="DESK" icon={<Building2 />} online={d.online > 0}
                    detail={d.needsSlip ? "Open it from one of your trucks" : d.online ? onlineLabel(d.onlineNames) : "Nobody online"}
                    disabled={d.needsSlip} onClick={() => pick({ toType: "DESK", toKey: d.code })} />
                ))}
              </Section>
            ) : null}
            {data.people.length ? (
              <Section title={data.staff ? "People" : "Your retailers"}>
                {data.people.map((p) => (
                  <Row key={p.id} label={p.name} detail={p.detail} type="USER" icon={<UserRound />} online={p.online}
                    onClick={() => pick({ toType: "USER", toKey: p.id })} />
                ))}
              </Section>
            ) : null}
            {canWriteDistributors ? (
              <Section title="Distributors">
                {data.distributors.length ? data.distributors.map((d) => (
                  <Row key={d.id} label={d.name} detail={d.code} type="CUSTOMER" icon={<Store />} online={d.online > 0}
                    onClick={() => pick({ toType: "CUSTOMER", toKey: d.id })} />
                )) : <p className="px-1 text-[13px] text-faint">{text ? "No distributor by that name." : "Type a distributor's name."}</p>}
              </Section>
            ) : null}
            {!desks.length && !data.people.length && !data.retailer && !canWriteDistributors ? <p className="text-[13px] text-muted">Nobody by that name.</p> : null}
          </div>
        )}
      </div>
    </Dialog>
  );
}

function Section({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <section>
      <h3 className="mb-1.5 px-1 text-[11px] font-semibold uppercase tracking-[.12em] text-faint">{title}</h3>
      <div className="grid gap-0.5">{children}</div>
    </section>
  );
}

function Row({ label, detail, type, online, disabled, onClick }: {
  label: string; detail?: string; type: string; icon?: React.ReactNode; online: boolean; disabled?: boolean; onClick: () => void;
}) {
  return (
    <button type="button" onClick={onClick} disabled={disabled}
      className="flex items-center gap-3 rounded-xl px-2 py-2 text-left transition-colors hover:bg-surface-3 disabled:cursor-not-allowed disabled:opacity-55 disabled:hover:bg-transparent">
      <span className="relative">
        <Avatar label={label} type={type} size="sm" />
        {online ? <span className="absolute -bottom-0.5 -right-0.5 size-3 rounded-full bg-good ring-2 ring-surface" aria-hidden /> : null}
      </span>
      <span className="min-w-0 flex-1">
        <span className="block truncate text-[14px] font-medium text-ink">{label}</span>
        {detail ? <span className="block truncate text-[12.5px] text-muted">{detail}</span> : null}
      </span>
    </button>
  );
}
