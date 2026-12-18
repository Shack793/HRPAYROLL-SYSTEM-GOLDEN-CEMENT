/** Plain-language labels and field comparisons for the audit trail. */
const LABELS: Record<string, string> = {
  id: "Internal reference", customerId: "Customer reference", entityId: "Record reference",
  creditLimit: "Credit limit", credit_limit: "Credit limit", reservation: "Credit reservation",
  requestId: "Request reference", invoiceNo: "Invoice number", orderNo: "Order number",
  receiptNo: "Receipt number", accountCode: "Account code", dueDate: "Due date",
  createdAt: "Created on", updatedAt: "Updated on", enabled: "Account enabled",
  requireTwoFactor: "Two-step sign-in required", ip: "Network address", roles: "Access roles",
};

export function auditLabel(value: string | null | undefined): string {
  if (!value) return "Not recorded";
  if (LABELS[value]) return LABELS[value];
  const words = value.replace(/([a-z0-9])([A-Z])/g, "$1 $2").replace(/[_.]+/g, " ").trim().toLowerCase();
  return words.charAt(0).toUpperCase() + words.slice(1);
}

export function auditAction(action: string | null | undefined): string {
  if (!action) return "Activity recorded";
  if (action === "credit.reservation_released") return "Credit reservation released";
  if (action === "credit.reservation_created") return "Credit reservation created";
  if (action === "security.alert") return "Security alert";
  return auditLabel(action);
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const NUMBER = new Intl.NumberFormat("en-GH", { maximumFractionDigits: 8 });

function display(value: unknown): string {
  if (value === undefined || value === null || value === "") return "Not recorded";
  if (typeof value === "boolean") return value ? "Yes" : "No";
  if (typeof value === "number") return NUMBER.format(value);
  if (Array.isArray(value)) return value.length ? value.map(display).join(", ") : "None";
  if (typeof value === "string") {
    if (/^\d{4}-\d{2}-\d{2}(?:T[\d:.]+(?:Z|[+-][\d:]+))?$/.test(value)) {
      const date = new Date(value);
      if (!Number.isNaN(date.getTime())) return new Intl.DateTimeFormat("en-GH", {
        day: "numeric", month: "short", year: "numeric", timeZone: "UTC",
        ...(value.includes("T") ? { hour: "2-digit", minute: "2-digit" } as const : {}),
      }).format(date);
    }
    if ((/^[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)*$/.test(value) && value.length > 3)
        || /^[a-z]+(?:_[a-z]+)+$/.test(value)) return auditLabel(value);
    return value;
  }
  return String(value);
}

type Field = { value: unknown; label: string; technical: boolean };
type Snapshot = { fields: Map<string, Field>; unavailable: boolean };

function snapshot(text: string | null | undefined): Snapshot {
  const fields = new Map<string, Field>();
  if (!text) return { fields, unavailable: false };
  let data: unknown;
  try { data = JSON.parse(text); } catch { return { fields, unavailable: true }; }
  function visit(value: unknown, path: string[], labels: string[]) {
    if (value && typeof value === "object" && !Array.isArray(value)) {
      const entries = Object.entries(value);
      if (entries.length) {
        for (const [key, child] of entries) visit(child, [...path, key], [...labels, auditLabel(key)]);
        return;
      }
      value = null;
    }
    if (Array.isArray(value) && value.some((item) => item && typeof item === "object")) {
      value.forEach((item, i) => visit(item, [...path, String(i)], [...labels, `Item ${i + 1}`]));
      return;
    }
    const key = path.join(".") || "value";
    const technical = [value].flat().some((v) => typeof v === "string" && (UUID.test(v) || /^[a-f0-9]{32,}$/i.test(v)));
    fields.set(key, { value, label: labels.join(" · ") || "Details", technical });
  }
  if (data !== null) visit(data, [], []);
  return { fields, unavailable: false };
}

export type AuditChange = { key: string; label: string; before: string; after: string; changed: boolean; technical: boolean };

export function auditChanges(beforeText?: string | null, afterText?: string | null) {
  const before = snapshot(beforeText);
  const after = snapshot(afterText);
  const fields: AuditChange[] = [];
  for (const key of new Set([...before.fields.keys(), ...after.fields.keys()])) {
    const a = before.fields.get(key);
    const b = after.fields.get(key);
    fields.push({ key, label: (b ?? a)!.label,
      before: before.unavailable ? "Details unavailable" : display(a?.value),
      after: after.unavailable ? "Details unavailable" : display(b?.value),
      changed: JSON.stringify(a?.value) !== JSON.stringify(b?.value),
      technical: !!(a?.technical || b?.technical),
    });
  }
  return { fields, unavailable: before.unavailable || after.unavailable };
}
