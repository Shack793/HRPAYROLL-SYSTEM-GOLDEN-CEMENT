/** Shapes of API responses that are plain maps on the server (not in the generated client). */

export type Supplier = {
  id: string; code: string; name: string; tin: string | null; category: string; currency: string; terms_days: number; wht_type: string;
  resident: boolean; vat_registered: boolean; email: string | null; phone: string | null; address: string | null; bank_name: string | null;
  bank_account: string | null; momo_number: string | null; default_expense_account: string | null; status: string; balance?: string; overdue?: string;
};
