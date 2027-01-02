/** Shapes of API responses that are plain maps on the server (not in the generated client). */

export type Supplier = {
  checks?: { code: string; level: string; message: string }[];
  id: string; code: string; name: string; tin: string | null; category: string; currency: string; terms_days: number; wht_type: string;
  resident: boolean; vat_registered: boolean; email: string | null; phone: string | null; address: string | null; bank_name: string | null;
  bank_account: string | null; momo_number: string | null; default_expense_account: string | null; status: string; balance?: string; overdue?: string;
  wht_exempt?: boolean; wht_exempt_cert_no?: string | null; wht_exempt_expires_on?: string | null; wht_exemption_expired?: boolean;
  wht_rate_now?: string; wht_rate_override?: string | null; advances?: string; advances_open?: string;
  wht_certificate?: { id: string; file_name: string; content_type: string; uploaded_name: string; uploaded_at: string } | null;
  bank_checked_name?: string | null; bank_checked_at?: string | null;
  /** A change to where payments go, waiting for the finance manager or general manager (never the person who asked). */
  pendingBankChange?: { id: string; new_bank_name: string | null; new_bank_account: string | null; new_momo_number: string | null; reason: string; requested_name: string; requested_at: string; approval_request_id: string | null } | null;
};
