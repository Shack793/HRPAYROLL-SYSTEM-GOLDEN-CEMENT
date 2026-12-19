/** Anonymous complaints: what the sender sees with their reference, and what management sees. */
export type ComplaintTopic = "SERVICE" | "DELIVERY" | "STAFF" | "QUALITY" | "BILLING" | "OTHER";
export type ComplaintStatus = "NEW" | "READ" | "CLOSED";

export type Followup = { reference: string; topic: ComplaintTopic; receivedOn: string; status: ComplaintStatus; reply: string | null };

export type ComplaintView = {
  id: string; reference: string; topic: ComplaintTopic; message: string; receivedOn: string; status: ComplaintStatus;
  reply: string | null; handledName: string | null; handledAt: string | null;
};

export const TOPICS: Record<ComplaintTopic, string> = {
  SERVICE: "Service at the plant",
  DELIVERY: "Loading or delivery",
  STAFF: "A member of staff",
  QUALITY: "Cement quality",
  BILLING: "Invoices or payments",
  OTHER: "Something else",
};

export const STATUS_TEXT: Record<ComplaintStatus, string> = { NEW: "Received", READ: "Being looked at", CLOSED: "Closed" };

/** C-XXXX-XXXX, however it was typed. */
export function normaliseReference(raw: string): string {
  const s = raw.toUpperCase().replace(/[^A-Z0-9]/g, "");
  const body = s.startsWith("C") ? s.slice(1) : s;
  return body.length === 8 ? `C-${body.slice(0, 4)}-${body.slice(4)}` : raw.trim().toUpperCase();
}
