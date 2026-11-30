import { CircleX, Eye } from "lucide-react";
import type { Metadata } from "next";
import { type AccountInvoice, type AccountStatement, type AccountSummary, AccountView } from "@/components/account-view";
import { Wordmark } from "@/components/brand";
import { headers } from "next/headers";
import { clientIp } from "@/server/client-ip";
import { env } from "@/server/env";

export const metadata: Metadata = { title: "Your account", robots: { index: false, follow: false } };
export const dynamic = "force-dynamic";

async function get<T>(token: string, path: string): Promise<T | null> {
  const res = await fetch(`${env.apiUrl}/api/v1/public/account/${token}${path}`, {
    cache: "no-store", headers: { "x-forwarded-for": clientIp(await headers()) },
  }).catch(() => null);
  return res?.ok ? ((await res.json()) as T) : null;
}

/** The read-only account link finance sends to a customer: no sign-in, expires, and can be revoked. */
export default async function AccountPage({ params }: { params: Promise<{ token: string }> }) {
  const { token } = await params;
  const valid = /^[A-Za-z0-9_-]{16,128}$/.test(token);
  const [summary, invoices, statement] = valid
    ? await Promise.all([get<AccountSummary>(token, "/summary"), get<AccountInvoice[]>(token, "/invoices"), get<AccountStatement>(token, "/statement")])
    : [null, null, null];

  if (!summary) {
    return (
      <main className="grid min-h-dvh place-items-center bg-bg px-4">
        <div className="grid max-w-sm justify-items-center gap-3 rounded-2xl border border-border bg-surface px-8 py-10 text-center shadow-pop">
          <Wordmark className="mb-3 w-[130px] text-ink" />
          <span className="grid size-12 place-items-center rounded-full bg-bad-soft text-bad"><CircleX className="size-6" /></span>
          <h1 className="text-[19px] font-semibold">This link has expired</h1>
          <p className="text-[13.5px] text-muted">Account links last a limited time and can be withdrawn. Ask our accounts office for a new one.</p>
        </div>
      </main>
    );
  }
  return (
    <main className="min-h-dvh bg-bg">
      <header className="border-b border-border bg-surface/80 backdrop-blur">
        <div className="mx-auto flex max-w-5xl items-center justify-between gap-4 px-5 py-4">
          <div className="flex min-w-0 items-center gap-4"><Wordmark className="w-[104px] shrink-0 text-ink" /><span className="h-9 w-px shrink-0 bg-border" aria-hidden /><div className="min-w-0"><p className="text-[12px] text-faint">{summary.customer.code}</p><p className="truncate text-[17px] font-semibold text-ink">{summary.customer.name}</p></div></div>
          <span className="inline-flex items-center gap-1.5 rounded-full bg-surface-3 px-3 py-1 text-[12px] font-medium text-muted"><Eye className="size-3.5" />Read-only</span>
        </div>
      </header>
      <div className="mx-auto max-w-5xl px-5 py-8">
        <AccountView summary={summary} invoices={invoices ?? []} statement={statement} docBase={`/account/${token}/documents/`} />
        <p className="mt-8 text-center text-[12px] text-faint"><a href="/finance/privacy" className="hover:text-accent hover:underline">How we use personal data</a></p>
      </div>
    </main>
  );
}
