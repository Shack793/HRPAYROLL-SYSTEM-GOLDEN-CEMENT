/**
 * The cash allocation desk's arithmetic, kept apart from the screen so it can be tested: the ways to split credit
 * across invoices, which receipt pays which invoice, and what the account looks like afterwards. Amounts are in
 * pesewas (whole numbers) so nothing drifts by a fraction of a cedi.
 */

export type Source = {
  receiptId: string | null; receiptNo: string | null; receivedAt: string | null; method: string | null;
  reference: string | null; amount: string; ageDays: number | null;
};

export type Invoice = {
  id: string; invoiceNo: string; invoiceDate: string; dueDate: string; total: string; settled: string; balance: string;
  status: string; daysOverdue: number; orders: string[]; claimNo: string | null; referencedBy: string[];
};

export type HeldOrder = { id: string; orderNo: string; total: string; prepayment: boolean };

export type Position = {
  limit: string; exposure: string; available: string; overdue: string; oldestOverdueDays: number; onHold: boolean;
  holdReasons: string[]; active: boolean; maxOverdueDays: number;
};

export type Batch = {
  id: string; batch_no: string; customer_id: string; customer_code: string; customer_name: string; amount: string; invoices: number;
  strategy: string | null; auto: boolean; created_at: string; created_name: string | null; undone_at: string | null; undone_name: string | null;
  undo_reason: string | null; document_id: string | null; undo_request_no: string | null; today: boolean;
  lines: { invoice_id: string; invoice_no: string; invoice_date: string; amount: string; source_receipt_no: string | null; reversed: boolean }[];
};

export type Workbench = {
  customer: { id: string; code: string; name: string; accountType: string; status: string; termsDays: number; whtAgent: boolean; vatWithholdingAgent: boolean; hasEmail: boolean; hasPhone: boolean };
  credit: string; held: string; available: string;
  sources: Source[]; invoices: Invoice[]; openTotal: string; position: Position; heldOrders: HeldOrder[];
  autoApply: boolean; tolerance: string; whtRate: string; vatWithholdingRate: string; recent: Batch[];
};

/** What the user has chosen: pesewas per invoice, and the receipt to pay it from when one was named. */
export type Line = { cents: number; source: string | null };
export type Split = Record<string, Line>;

export type Strategy = "OLDEST" | "OVERDUE" | "EXACT" | "REFERENCE" | "MOST" | "MANUAL";

export const STRATEGIES: { key: Strategy; label: string; hint: string }[] = [
  { key: "OLDEST", label: "Oldest first", hint: "Pays invoices in the order they fell due" },
  { key: "OVERDUE", label: "Overdue first", hint: "The most overdue first, then the rest" },
  { key: "EXACT", label: "Exact match", hint: "Invoices whose balances add up exactly to a receipt" },
  { key: "REFERENCE", label: "By reference", hint: "Invoices named in a receipt's reference or note" },
  { key: "MOST", label: "Clear the most", hint: "As many invoices paid in full as the credit allows" },
  { key: "MANUAL", label: "Manual", hint: "Choose the invoices yourself" },
];

export const OTHER = "other";

export function cents(v: string | number | null | undefined): number {
  const n = typeof v === "number" ? v : Number(String(v ?? "0").replace(/,/g, ""));
  return Number.isFinite(n) ? Math.round(n * 100) : 0;
}

export function cedis(c: number): string {
  return (c / 100).toFixed(2);
}

export const sourceKey = (s: Source) => s.receiptId ?? OTHER;

const payable = (i: Invoice) => !i.claimNo;

function fill(order: Invoice[], available: number, onlyFull = false): Split {
  const out: Split = {};
  let left = available;
  for (const i of order) {
    if (left <= 0) break;
    const bal = cents(i.balance);
    if (onlyFull && bal > left) continue;
    const take = Math.min(bal, left);
    if (take > 0) {
      out[i.id] = { cents: take, source: null };
      left -= take;
    }
  }
  return out;
}

/** Invoices whose balances add up exactly to {@code target}: one invoice, then two, then a run of oldest invoices. */
function exactSet(invoices: Invoice[], target: number, taken: Set<string>): Invoice[] | null {
  const free = invoices.filter((i) => payable(i) && !taken.has(i.id));
  const one = free.find((i) => cents(i.balance) === target);
  if (one) return [one];
  for (let a = 0; a < free.length; a++) {
    for (let b = a + 1; b < free.length; b++) {
      if (cents(free[a].balance) + cents(free[b].balance) === target) return [free[a], free[b]];
    }
  }
  for (let start = 0; start < free.length; start++) {
    let sum = 0;
    for (let end = start; end < free.length; end++) {
      sum += cents(free[end].balance);
      if (sum === target) return free.slice(start, end + 1);
      if (sum > target) break;
    }
  }
  return null;
}

/** The split each strategy suggests for {@code available} pesewas. Invoices under a claim are always skipped. */
export function suggest(strategy: Strategy, invoices: Invoice[], sources: Source[], available: number): Split {
  const open = invoices.filter(payable);
  switch (strategy) {
    case "OLDEST":
      return fill(open, available);
    case "OVERDUE": {
      const late = open.filter((i) => i.daysOverdue > 0).sort((a, b) => b.daysOverdue - a.daysOverdue);
      return fill([...late, ...open.filter((i) => i.daysOverdue <= 0)], available);
    }
    case "MOST":
      return fill([...open].sort((a, b) => cents(a.balance) - cents(b.balance)), available, true);
    case "EXACT": {
      const out: Split = {};
      const taken = new Set<string>();
      let left = available;
      for (const s of sources) {
        const amt = Math.min(cents(s.amount), left);
        if (amt <= 0) continue;
        const set = exactSet(invoices, amt, taken);
        if (!set) continue;
        for (const i of set) {
          out[i.id] = { cents: cents(i.balance), source: s.receiptId };
          taken.add(i.id);
        }
        left -= amt;
      }
      if (!Object.keys(out).length && available > 0) {
        const set = exactSet(invoices, available, taken);
        set?.forEach((i) => { out[i.id] = { cents: cents(i.balance), source: null }; });
      }
      return out;
    }
    case "REFERENCE": {
      const out: Split = {};
      const remaining = new Map(sources.filter((s) => s.receiptId).map((s) => [s.receiptId as string, cents(s.amount)]));
      let left = available;
      for (const i of open) {
        for (const r of i.referencedBy) {
          const has = Math.min(remaining.get(r) ?? 0, left);
          const already = out[i.id]?.cents ?? 0;
          const take = Math.min(has, cents(i.balance) - already);
          if (take > 0 && !out[i.id]) {
            out[i.id] = { cents: take, source: r };
            remaining.set(r, (remaining.get(r) ?? 0) - take);
            left -= take;
          }
        }
      }
      return out;
    }
    default:
      return {};
  }
}

export type Flow = { source: string; invoiceId: string; cents: number };

/**
 * Which receipt pays which invoice, the way the server will record it: a named receipt first, then the oldest
 * receipt with money left, then credit no receipt explains. {@code short} lists receipts asked for more than they have.
 */
export function attribute(split: Split, sources: Source[]): { flows: Flow[]; used: Record<string, number>; short: string[] } {
  const left = new Map(sources.map((s) => [sourceKey(s), cents(s.amount)]));
  const used: Record<string, number> = {};
  const flows: Flow[] = [];
  const short: string[] = [];
  const add = (source: string, invoiceId: string, c: number) => {
    if (c <= 0) return;
    const last = flows.find((f) => f.source === source && f.invoiceId === invoiceId);
    if (last) last.cents += c; else flows.push({ source, invoiceId, cents: c });
    used[source] = (used[source] ?? 0) + c;
    left.set(source, (left.get(source) ?? 0) - c);
  };
  const entries = Object.entries(split).filter(([, l]) => l.cents > 0);
  for (const [id, l] of entries) {
    if (!l.source) continue;
    const has = Math.max(0, left.get(l.source) ?? 0);
    if (l.cents > has) short.push(l.source);
    add(l.source, id, Math.min(l.cents, has));
    if (l.cents > has) add(OTHER + ":short", id, l.cents - has);
  }
  const order = [...sources.filter((s) => s.receiptId).map(sourceKey), ...sources.filter((s) => !s.receiptId).map(sourceKey)];
  for (const [id, l] of entries) {
    if (l.source) continue;
    let need = l.cents;
    for (const k of order) {
      if (need <= 0) break;
      const take = Math.min(need, Math.max(0, left.get(k) ?? 0));
      add(k, id, take);
      need -= take;
    }
    if (need > 0) add(OTHER + ":short", id, need);
  }
  return { flows, used, short };
}

export type Bucket = { key: string; label: string; before: number; after: number };

/** What applying the split does to the account: owed, overdue, ageing, the oldest overdue and the orders it frees. */
export function outcome(wb: Workbench, split: Split) {
  const applying = Object.values(split).reduce((s, l) => s + l.cents, 0);
  let overdueBefore = 0;
  let overdueAfter = 0;
  let oldestAfter = 0;
  let closes = 0;
  let count = 0;
  const buckets: Bucket[] = [
    { key: "current", label: "Not yet due", before: 0, after: 0 },
    { key: "d30", label: "1–30 days", before: 0, after: 0 },
    { key: "d60", label: "31–60 days", before: 0, after: 0 },
    { key: "d61", label: "Over 60 days", before: 0, after: 0 },
  ];
  for (const i of wb.invoices) {
    const bal = cents(i.balance);
    const pay = Math.min(split[i.id]?.cents ?? 0, bal);
    const rest = bal - pay;
    if (pay > 0) count++;
    if (pay > 0 && rest === 0) closes++;
    const b = i.daysOverdue <= 0 ? 0 : i.daysOverdue <= 30 ? 1 : i.daysOverdue <= 60 ? 2 : 3;
    buckets[b].before += bal;
    buckets[b].after += rest;
    if (i.daysOverdue > 0) {
      overdueBefore += bal;
      overdueAfter += rest;
      if (rest > 0) oldestAfter = Math.max(oldestAfter, i.daysOverdue);
    }
  }
  const p = wb.position;
  const limit = cents(p.limit);
  const exposure = cents(p.exposure);
  const account = wb.customer.accountType === "ACCOUNT";
  // Mirrors the server: held credit orders that would pass the credit check once the credit is applied.
  const releases: HeldOrder[] = [];
  if (account && p.active && !p.holdReasons.length && !(p.maxOverdueDays > 0 && oldestAfter > p.maxOverdueDays)) {
    let room = limit - (exposure - applying);
    for (const h of wb.heldOrders) {
      if (!h.prepayment && cents(h.total) <= room) {
        releases.push(h);
        room -= cents(h.total);
      }
    }
  }
  return {
    applying, count, closes, buckets, releases, account,
    owedBefore: cents(wb.openTotal), owedAfter: cents(wb.openTotal) - applying,
    overdueBefore, overdueAfter, overdueCleared: overdueBefore - overdueAfter,
    oldestBefore: p.oldestOverdueDays, oldestAfter,
    limit, exposureBefore: exposure, exposureAfter: exposure - applying,
  };
}

/** A strategy's effect in one line, for the chips: "3 invoices · 2 paid in full". */
export function preview(wb: Workbench, split: Split): { applying: number; count: number; closes: number; overdueCleared: number } {
  const o = outcome(wb, split);
  return { applying: o.applying, count: o.count, closes: o.closes, overdueCleared: o.overdueCleared };
}
