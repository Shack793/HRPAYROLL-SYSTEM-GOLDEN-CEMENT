import { Crown, ShoppingCart, type LucideIcon } from "lucide-react";

/** BUYER is a retailer. OWNER runs the account. ACCOUNTS and VIEWER only appear in old history. */
export type Access = "OWNER" | "BUYER" | "ACCOUNTS" | "VIEWER";
export type Status = "ACTIVE" | "INVITED" | "SUSPENDED";
export type LimitUnit = "TONNES" | "GHS";

export type Person = {
  user_id: string; name: string; email: string; access: Access; active: boolean; primary_owner: boolean; created_at: string;
  last_seen_at: string | null; suspended_at: string | null; suspend_reason: string | null; suspended_by_name: string | null;
  invited_by_name: string | null; added_by_golden_cement: boolean;
  needs_approval: boolean; monthly_limit: string | number | null; limit_unit: LimitUnit | null;
  orders_month: number; tonnes_month: string | number; value_month: string | number; pending: number;
  orders_total: number; orders_30d: number; value_30d: string | number; last_order_at: string | null;
  notices_30d: number; last_notice_at: string | null;
  status: Status; last_seen: string | null; online: boolean; sessions: number | null; sign_in_known: boolean;
};

export type Team = {
  access: Access | "NONE"; me: string; mainOwner: boolean; seats: { used: number; limit: number }; people: Person[];
  showPrices: boolean; pending: number;
};

export type Detail = {
  person: Person;
  orders: { id: string; order_no: string; status: string; total: string; tonnes: string; review_status: string | null; created_at: string }[];
  notices: { id: string; order_id: string; order_no: string; amount: string; status: string; method: string; created_at: string }[];
  history: {
    at: string; actor_name: string | null; action: string; before_access: string | null; after_access: string | null; reason: string | null; name: string | null;
    needs_approval: string | null; monthly_limit: string | null; limit_unit: string | null;
  }[];
};

/** What a level is called, for badges and old history. */
export const ACCESS: Record<Access, { label: string; icon: LucideIcon }> = {
  OWNER: { label: "Owner", icon: Crown },
  BUYER: { label: "Retailer", icon: ShoppingCart },
  ACCOUNTS: { label: "Accounts", icon: ShoppingCart },
  VIEWER: { label: "Viewer", icon: ShoppingCart },
};

/** What a retailer can do, and what stays with the account's owners. Mirrors the server's rules. */
export const RETAILER_CAN = [
  "Order cement through your account",
  "Arrange their trucks and delivery sites",
  "Follow their own orders and deliveries",
  "Report problems with their deliveries",
];
export const OWNER_ONLY = [
  "Your balance, credit and statements",
  "Invoices, payments and expenses",
  "Other retailers' orders",
  "Adding, suspending and deleting retailers",
];

export const isRetailer = (p: Person) => p.access !== "OWNER";
export const firstName = (name: string) => name.trim().split(/\s+/)[0] ?? name;
export const initials = (name: string) => name.trim().split(/\s+/).map((x) => x[0]).slice(0, 2).join("").toUpperCase();

/** May the signed-in owner change this person? Not themselves, and never the main owner. */
export const changeable = (team: Team | undefined, p: Person) => team?.access === "OWNER" && p.user_id !== team.me && !p.primary_owner;

/** "40 t a month", "GH₵ 50k a month", or null when there's no limit. */
export function limitLabel(p: Pick<Person, "monthly_limit" | "limit_unit">, compact: (v: string | number) => string): string | null {
  if (p.monthly_limit == null || !p.limit_unit) return null;
  return p.limit_unit === "GHS" ? `${compact(p.monthly_limit)} a month` : `${trimNumber(p.monthly_limit)} t a month`;
}

/** How much of the monthly limit is used (0–100+), or null without one. */
export function limitUse(p: Person): number | null {
  const limit = Number(p.monthly_limit ?? 0);
  if (!limit || !p.limit_unit) return null;
  const used = p.limit_unit === "GHS" ? Number(p.value_month ?? 0) : Number(p.tonnes_month ?? 0);
  return Math.round((used / limit) * 100);
}

export const trimNumber = (v: string | number | null | undefined) => {
  const n = Number(v ?? 0);
  return Number.isInteger(n) ? n.toLocaleString("en-GH") : n.toLocaleString("en-GH", { maximumFractionDigits: 2 });
};

/** Avatar tints follow the person (never their place in the list). */
const TINTS = [
  "bg-[color-mix(in_oklab,var(--chart-1)_18%,transparent)] text-[var(--chart-1)]",
  "bg-[color-mix(in_oklab,var(--chart-4)_18%,transparent)] text-[var(--chart-4)]",
  "bg-[color-mix(in_oklab,var(--chart-5)_18%,transparent)] text-[var(--chart-5)]",
  "bg-[color-mix(in_oklab,var(--chart-3)_18%,transparent)] text-[var(--chart-3)]",
  "bg-accent-soft text-accent-ink",
];
export function tint(id: string) {
  let h = 0;
  for (let i = 0; i < id.length; i++) h = (h * 31 + id.charCodeAt(i)) >>> 0;
  return TINTS[h % TINTS.length];
}

/** Filters behind the figure cards and the chips. */
export const SHOW: Record<string, { label: string; test: (p: Person) => boolean }> = {
  waiting: { label: "with orders waiting for you", test: (p) => p.pending > 0 },
  approval: { label: "whose orders need your approval", test: (p) => p.active && p.needs_approval },
  direct: { label: "who order straight to Golden Cement", test: (p) => p.active && !p.needs_approval },
  limited: { label: "with a monthly limit", test: (p) => p.monthly_limit != null },
  invited: { label: "waiting for their first sign-in", test: (p) => p.status === "INVITED" },
  suspended: { label: "suspended", test: (p) => p.status === "SUSPENDED" },
  online: { label: "online now", test: (p) => p.online },
  ordered: { label: "who ordered this month", test: (p) => p.orders_month > 0 },
};

export const SORTS = {
  name: { label: "Name", cmp: (a: Person, b: Person) => a.name.localeCompare(b.name) },
  month: { label: "Most this month", cmp: (a: Person, b: Person) => Number(b.tonnes_month) - Number(a.tonnes_month) || b.orders_month - a.orders_month },
  recent: { label: "Last seen", cmp: (a: Person, b: Person) => (b.last_seen ?? "").localeCompare(a.last_seen ?? "") },
  newest: { label: "Newest", cmp: (a: Person, b: Person) => b.created_at.localeCompare(a.created_at) },
} as const;
export type SortKey = keyof typeof SORTS;
