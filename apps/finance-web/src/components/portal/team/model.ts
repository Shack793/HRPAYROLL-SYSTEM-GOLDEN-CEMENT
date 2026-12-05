import { Crown, Eye, Receipt, ShoppingCart, type LucideIcon } from "lucide-react";

export type Access = "OWNER" | "BUYER" | "ACCOUNTS" | "VIEWER";
export type Status = "ACTIVE" | "INVITED" | "SUSPENDED";

export type Person = {
  user_id: string; name: string; email: string; access: Access; active: boolean; primary_owner: boolean; created_at: string;
  last_seen_at: string | null; suspended_at: string | null; suspend_reason: string | null; suspended_by_name: string | null;
  invited_by_name: string | null; added_by_golden_cement: boolean;
  orders_total: number; orders_30d: number; value_30d: string | number; last_order_at: string | null;
  notices_30d: number; last_notice_at: string | null;
  status: Status; last_seen: string | null; online: boolean; sessions: number | null; sign_in_known: boolean;
};

export type Team = { access: Access | "NONE"; me: string; mainOwner: boolean; seats: { used: number; limit: number }; people: Person[] };

export type Detail = {
  person: Person;
  orders: { id: string; order_no: string; status: string; total: string; created_at: string }[];
  notices: { id: string; order_id: string; order_no: string; amount: string; status: string; method: string; created_at: string }[];
  history: { at: string; actor_name: string | null; action: string; before_access: string | null; after_access: string | null; reason: string | null; name: string | null }[];
};

/** What each level is called and may do. "Retailer" is stored as BUYER. */
export const ACCESS: Record<Access, { label: string; plural: string; what: string; icon: LucideIcon; tone: "violet" | "accent" | "good" | "neutral" }> = {
  OWNER: { label: "Owner", plural: "Owners", what: "Everything, including adding, suspending and deleting people", icon: Crown, tone: "violet" },
  BUYER: { label: "Retailer", plural: "Retailers", what: "Places and changes orders, arranges trucks, reports problems", icon: ShoppingCart, tone: "accent" },
  ACCOUNTS: { label: "Accounts", plural: "Accounts", what: "Tells us about payments and records expenses", icon: Receipt, tone: "good" },
  VIEWER: { label: "Viewer", plural: "Viewers", what: "Follows orders and deliveries; changes nothing", icon: Eye, tone: "neutral" },
};
export const LEVELS = Object.keys(ACCESS) as Access[];

/** The server's rules, as the access table shows them. */
export const CAN: { what: string; who: Access[] }[] = [
  { what: "See orders and deliveries", who: ["OWNER", "BUYER", "ACCOUNTS", "VIEWER"] },
  { what: "Place, change and cancel orders", who: ["OWNER", "BUYER"] },
  { what: "Arrange trucks and delivery sites", who: ["OWNER", "BUYER"] },
  { what: "Report delivery problems", who: ["OWNER", "BUYER"] },
  { what: "Tell us about payments", who: ["OWNER", "ACCOUNTS"] },
  { what: "Record expenses", who: ["OWNER", "ACCOUNTS"] },
  { what: "Add, suspend and delete people", who: ["OWNER"] },
];

export const firstName = (name: string) => name.trim().split(/\s+/)[0] ?? name;
export const initials = (name: string) => name.trim().split(/\s+/).map((x) => x[0]).slice(0, 2).join("").toUpperCase();

/** May the signed-in owner change this person? Not themselves, and never the main owner. */
export const changeable = (team: Team | undefined, p: Person) => team?.access === "OWNER" && p.user_id !== team.me && !p.primary_owner;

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

/** Filters behind the figure cards. */
export const SHOW: Record<string, { label: string; test: (p: Person) => boolean }> = {
  ordering: { label: "who can place orders", test: (p) => p.active && (p.access === "OWNER" || p.access === "BUYER") },
  invited: { label: "waiting for their first sign-in", test: (p) => p.status === "INVITED" },
  suspended: { label: "suspended", test: (p) => p.status === "SUSPENDED" },
  online: { label: "online now", test: (p) => p.online },
  ordered: { label: "who placed orders in the last 30 days", test: (p) => p.orders_30d > 0 },
};

export const SORTS = {
  name: { label: "Name", cmp: (a: Person, b: Person) => a.name.localeCompare(b.name) },
  recent: { label: "Last seen", cmp: (a: Person, b: Person) => (b.last_seen ?? "").localeCompare(a.last_seen ?? "") },
  orders: { label: "Most orders", cmp: (a: Person, b: Person) => b.orders_30d - a.orders_30d || Number(b.value_30d) - Number(a.value_30d) },
  newest: { label: "Newest", cmp: (a: Person, b: Person) => b.created_at.localeCompare(a.created_at) },
} as const;
export type SortKey = keyof typeof SORTS;
