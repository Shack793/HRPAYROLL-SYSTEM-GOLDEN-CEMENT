"use client";

import { Badge, Button, Card, date, dateTime, EmptyState, PageHeader, Segmented, Skeleton } from "@pms/ui";
import * as React from "react";
import { Section } from "@/components/toolbar";
import { type Paged, useApi } from "@/lib/api";
import { ACTION_REQUIRED, CORR, type InboxItem, type LetterView, ROUTE_KIND, type RouteView } from "@/lib/correspondence";
import { useCan } from "@/lib/me";
import { ActionBadge, LetterDetailSheet, LetterStatusBadge, PriorityBadge, RouteStatusBadge } from "../parts";

type Tab = "todo" | "responded" | "done" | "all";
const TABS: { value: Tab; label: string }[] = [
  { value: "todo", label: "To do" }, { value: "responded", label: "Responded" }, { value: "done", label: "Completed" }, { value: "all", label: "All" },
];

function inTab(route: RouteView, tab: Tab): boolean {
  if (route.kind === "CC") return tab === "all" || (tab === "done" && route.status === "ACTION_COMPLETED");
  if (tab === "todo") return ["PENDING", "UNDER_REVIEW"].includes(route.status);
  if (tab === "responded") return route.status === "RESPONSE_SUBMITTED";
  if (tab === "done") return route.status === "ACTION_COMPLETED";
  return true;
}

function QueueRow({ l, onOpen }: { l: LetterView; onOpen: () => void }) {
  return (
    <Card className="flex flex-wrap items-center gap-3 p-3.5">
      <div className="min-w-0 flex-1">
        <div className="flex flex-wrap items-center gap-2">
          <LetterStatusBadge status={l.status} />
          <PriorityBadge priority={l.priority} />
          <span className="text-[12px] text-faint">{l.referenceNo}</span>
        </div>
        <p className="mt-1 truncate text-[14px] font-semibold text-ink">{l.subject}</p>
        <p className="text-[12.5px] text-muted">{l.direction === "IN" ? `From ${l.correspondent}` : `To ${l.correspondent}`} · submitted {dateTime(l.submittedToGmAt ?? l.submittedApprovalAt ?? l.createdAt)}</p>
      </div>
      <Button size="sm" variant="primary" onClick={onOpen}>Open</Button>
    </Card>
  );
}

export default function LetterInbox() {
  const can = useCan();
  const review = can("CORRESPONDENCE_MINUTE");
  const inbox = useApi<InboxItem[]>(`${CORR}/inbox`);
  const pendingReview = useApi<Paged<LetterView>>(`${CORR}/letters`, { direction: "IN", status: "PENDING_GM_REVIEW", size: 50 }, { enabled: review });
  const pendingApproval = useApi<Paged<LetterView>>(`${CORR}/letters`, { direction: "OUT", status: "PENDING_APPROVAL", size: 50 }, { enabled: review });
  const [tab, setTab] = React.useState<Tab>("todo");
  const [openId, setOpenId] = React.useState<string | null>(null);
  const all = inbox.data ?? [];
  const items = all.filter((i) => inTab(i.route, tab));
  const todoCount = all.filter((i) => inTab(i.route, "todo")).length;
  const toMinute = pendingReview.data?.items ?? [];
  const toApprove = pendingApproval.data?.items ?? [];
  return (
    <>
      <PageHeader eyebrow="Correspondence" title="My letter inbox" description={review
        ? "Incoming letters waiting for your minute, outgoing letters waiting for approval, and letters routed to you."
        : "Letters the general manager routed to you. Open one to read it, respond with what you did, and mark your action complete."} />
      {review && (toMinute.length > 0 || toApprove.length > 0) ? (
        <div className="mb-7 grid gap-5">
          {toMinute.length ? (
            <Section title={`Waiting for your minute (${toMinute.length})`}>
              <div className="grid gap-2">{toMinute.map((l) => <QueueRow key={l.id} l={l} onOpen={() => setOpenId(l.id)} />)}</div>
            </Section>
          ) : null}
          {toApprove.length ? (
            <Section title={`Waiting for your approval (${toApprove.length})`}>
              <div className="grid gap-2">{toApprove.map((l) => <QueueRow key={l.id} l={l} onOpen={() => setOpenId(l.id)} />)}</div>
            </Section>
          ) : null}
        </div>
      ) : null}
      <div className="mb-4">
        <Segmented value={tab} onChange={setTab} options={TABS} />
      </div>
      {inbox.isLoading ? <Skeleton className="h-48" /> : !items.length ? (
        <EmptyState title={tab === "todo" && todoCount === 0 ? "Nothing waiting on you" : "No letters here"}
          description={tab === "todo" ? "New letters routed to you will appear here." : "Try another tab."} />
      ) : (
        <div className="grid gap-3">
          {items.map((i) => (
            <Card key={i.route.id} className="grid gap-2 p-4">
              <div className="flex flex-wrap items-center gap-2">
                <RouteStatusBadge status={i.route.status} />
                <ActionBadge action={i.route.actionRequired} />
                {i.route.kind === "CC" ? <Badge tone="neutral">{ROUTE_KIND.CC[0]}</Badge> : null}
                <PriorityBadge priority={i.letter.priority} />
                {i.route.overdue && i.route.status !== "ACTION_COMPLETED" ? <Badge tone="bad">Overdue</Badge> : null}
                <span className="ml-auto text-[12px] text-faint">{i.letter.referenceNo}</span>
              </div>
              <button type="button" onClick={() => setOpenId(i.letter.id)} className="text-left text-[15px] font-semibold text-ink hover:text-accent">
                {i.letter.subject}
              </button>
              <p className="text-[13px] text-muted">From {i.letter.correspondent} · {i.letter.category} · letter dated {date(i.letter.letterDate)}</p>
              {i.route.kind === "CC" ? <p className="text-[12px] text-muted">You were copied for information: view the letter and instructions; the primary recipient responds.</p> : null}
              {i.route.instructions ? (
                <p className="whitespace-pre-line rounded-lg bg-surface-2 px-3 py-2 text-[13px] text-ink">{i.route.instructions}</p>
              ) : null}
              <div className="flex flex-wrap items-center gap-3 text-[12px] text-faint">
                <span>{i.route.kind === "CC" ? "Copy for information" : `Needs: ${ACTION_REQUIRED[i.route.actionRequired]?.[0] ?? i.route.actionRequired}`}</span>
                {i.route.dueOn && i.route.kind !== "CC" ? <span className={i.route.overdue && i.route.status !== "ACTION_COMPLETED" ? "font-medium text-bad" : undefined}>Due {date(i.route.dueOn)}</span> : null}
                <span>Assigned {dateTime(i.route.assignedAt)} by {i.route.assignedName}</span>
                <Button size="sm" variant="primary" className="ml-auto" onClick={() => setOpenId(i.letter.id)}>Open</Button>
              </div>
            </Card>
          ))}
        </div>
      )}
      <LetterDetailSheet id={openId} onClose={() => setOpenId(null)} />
    </>
  );
}
