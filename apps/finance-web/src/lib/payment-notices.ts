export type Notice = {
  id: string; order_id: string; order_no: string; customer_id: string; customer_name: string; customer_code: string;
  amount: string; method: string; reference: string; paid_on: string; status: "NEW" | "CONFIRMED" | "NOT_FOUND" | "REVERSED";
  raised_name: string; has_slip: boolean; created_at: string; receipt_id: string | null; receipt_no: string | null;
  verified_amount: string | null; checked_name: string | null; checked_at?: string | null; check_note: string | null;
};
export type NoticeSort = "oldest" | "newest" | "amount";
export function filterNotices(notices:Notice[],filters:{search:string;method:string;evidenceOnly:boolean;sort:NoticeSort}) {
  const search = filters.search.trim().toLowerCase();
  return notices.filter(n => (!filters.evidenceOnly || n.has_slip) && (filters.method === "ALL" || n.method === filters.method) &&
    [n.reference,n.receipt_no,n.order_no,n.customer_name,n.customer_code].some(v => v?.toLowerCase().includes(search)))
    .sort((a,b) => (filters.sort === "amount" ? Number(b.amount)-Number(a.amount) : filters.sort === "oldest" ? Date.parse(a.created_at)-Date.parse(b.created_at) : Date.parse(b.created_at)-Date.parse(a.created_at)) || a.id.localeCompare(b.id));
}
export function validVerification(v:{found:boolean;amount:string;method:string;note:string;checked:boolean;reported:string;mobile:boolean}) {
  if (!v.found) return !!v.note.trim();
  const methods = v.mobile ? ["MTN_MOMO","TELECEL_CASH","AT_MONEY"] : ["BANK_TRANSFER"];
  return v.checked && /^\d+(\.\d{1,2})?$/.test(v.amount) && Number(v.amount) > 0 && Number.isFinite(Number(v.amount)) && methods.includes(v.method)
    && (Number(v.amount) === Number(v.reported) || !!v.note.trim());
}
