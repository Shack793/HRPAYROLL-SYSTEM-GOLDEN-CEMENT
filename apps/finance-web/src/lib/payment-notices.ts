export type Notice = {
  /** No order on a wallet top-up: the money goes into the distributor's wallet. */
  id: string; order_id: string | null; order_no: string | null; top_up?: boolean; customer_id: string; customer_name: string; customer_code: string;
  amount: string; method: string; reference: string; paid_on: string; status: "NEW" | "CONFIRMED" | "NOT_FOUND" | "REVERSED";
  raised_name: string; has_slip: boolean; file_count?: number; created_at: string; receipt_id: string | null; receipt_no: string | null;
  verified_amount: string | null; checked_name: string | null; checked_at?: string | null; check_note: string | null;
  /** The order's loading point and whether it has bagged cement (bulk loads at the silo, with no point). */
  loading_point?: number | null; bagged?: boolean | null;
};
/** What the payment was for: the order, or the distributor's wallet. */
export const noticeFor = (n: Pick<Notice, "order_no">) => n.order_no ?? "Wallet top-up";
export type NoticeSort = "oldest" | "newest" | "amount";
export function filterNotices(notices:Notice[],filters:{search:string;method:string;evidenceOnly:boolean;sort:NoticeSort}) {
  const search = filters.search.trim().toLowerCase();
  return notices.filter(n => (!filters.evidenceOnly || n.has_slip) && (filters.method === "ALL" || n.method === filters.method) &&
    [n.reference,n.receipt_no,noticeFor(n),n.customer_name,n.customer_code].some(v => v?.toLowerCase().includes(search)))
    .sort((a,b) => (filters.sort === "amount" ? Number(b.amount)-Number(a.amount) : filters.sort === "oldest" ? Date.parse(a.created_at)-Date.parse(b.created_at) : Date.parse(b.created_at)-Date.parse(a.created_at)) || a.id.localeCompare(b.id));
}
export function validVerification(v:{found:boolean;amount:string;method:string;note:string;checked:boolean;reported:string;mobile:boolean}) {
  if (!v.found) return !!v.note.trim();
  const methods = v.mobile ? ["MTN_MOMO","TELECEL_CASH","AT_MONEY"] : ["BANK_TRANSFER"];
  return v.checked && /^\d+(\.\d{1,2})?$/.test(v.amount) && Number(v.amount) > 0 && Number.isFinite(Number(v.amount)) && methods.includes(v.method)
    && (Number(v.amount) === Number(v.reported) || !!v.note.trim());
}
