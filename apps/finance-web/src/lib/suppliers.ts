// Supplier types, labels, filtering and the checks made before saving.
import type { Tone } from "@pms/ui";

export type Category = "RAW_MATERIAL" | "PACKAGING" | "LOGISTICS";
export type SupplierStatus = "ACTIVE" | "BLOCKED" | "CLOSED";
export type SupplierView = {
  id: string; code: string; name: string; category: Category; tin: string | null; phone: string | null; email: string | null;
  address: string | null; status: SupplierStatus; createdAt: string; discharges: number; receiptsYear: number;
};
export type SupplierForm = { name: string; category: Category; tin: string; phone: string; email: string; address: string };
export type Tab = "ACTIVE" | "BLOCKED" | "ALL";

export const CATEGORY: Record<Category, string> = { RAW_MATERIAL: "Raw material", PACKAGING: "Packaging", LOGISTICS: "Logistics" };
export const STATUS: Record<SupplierStatus, [string, Tone]> = { ACTIVE: ["Active", "good"], BLOCKED: ["Blocked", "bad"], CLOSED: ["Closed", "neutral"] };

export const EMPTY_FORM: SupplierForm = { name: "", category: "RAW_MATERIAL", tin: "", phone: "", email: "", address: "" };

export function formOf(s: SupplierView): SupplierForm {
  return { name: s.name, category: s.category, tin: s.tin ?? "", phone: s.phone ?? "", email: s.email ?? "", address: s.address ?? "" };
}

export function tabCounts(rows: SupplierView[]): Record<Tab, number> {
  return { ACTIVE: rows.filter((s) => s.status === "ACTIVE").length, BLOCKED: rows.filter((s) => s.status === "BLOCKED").length, ALL: rows.length };
}

export function filterSuppliers(rows: SupplierView[], tab: Tab, search: string, category: Category | ""): SupplierView[] {
  const needle = search.trim().toLowerCase();
  return rows.filter((s) => (tab === "ALL" || s.status === tab) && (!category || s.category === category)
    && (!needle || [s.name, s.code, s.tin, s.phone].some((v) => (v ?? "").toLowerCase().includes(needle))));
}

export function validateSupplier(f: SupplierForm, taken: string[] = []): Partial<Record<keyof SupplierForm, string>> {
  const errors: Partial<Record<keyof SupplierForm, string>> = {};
  const name = f.name.trim().replace(/\s+/g, " ");
  if (name.length < 2 || name.length > 160) errors.name = "Use 2 to 160 characters for the name.";
  else if (!/^[\p{L}\p{N}]/u.test(name)) errors.name = "Start the name with a letter or a number.";
  else if (!/^[\p{L}\p{N} .,&()'/-]+$/u.test(name)) errors.name = "Use only letters, numbers, spaces and . , & ( ) ' / - in the name.";
  else if (taken.includes(name.toLowerCase())) errors.name = "Already a supplier.";
  const tin = f.tin.trim().toUpperCase().replace(/\s/g, "");
  if (tin && !/^[A-Z0-9][A-Z0-9-]{6,19}$/.test(tin)) errors.tin = "The TIN is 7 to 20 letters, numbers or dashes, starting with a letter or a number, for example C0012345678.";
  const phone = f.phone.trim();
  if (phone && !/^\+?[0-9][0-9 ()-]{6,19}$/.test(phone)) errors.phone = "Use 7 to 20 digits, spaces, ( ) or -, with + only at the start.";
  const email = f.email.trim();
  if (email && !/^[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9.-]{1,180}\.[A-Za-z]{2,24}$/.test(email)) errors.email = "Enter a valid email address.";
  const address = f.address.trim().replace(/\s+/g, " ");
  if (address && !/^[\p{L}\p{N} .,&()'/#:-]{2,300}$/u.test(address)) errors.address = "Use letters, numbers and plain punctuation in the address.";
  return errors;
}

export function supplierBody(f: SupplierForm) {
  const optional = (v: string) => v.trim() || undefined;
  return {
    name: f.name.trim(), category: f.category, tin: optional(f.tin)?.toUpperCase(), phone: optional(f.phone), email: optional(f.email), address: optional(f.address),
  };
}

export function usage(s: SupplierView): string {
  const n = (count: number, one: string) => `${count} ${one}${count === 1 ? "" : "s"}`;
  return `${n(s.discharges, "discharge")} · ${n(s.receiptsYear, "delivery").replace("deliverys", "deliveries")} this year`;
}
