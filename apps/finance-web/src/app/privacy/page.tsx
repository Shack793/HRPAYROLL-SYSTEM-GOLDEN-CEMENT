import type { Metadata } from "next";
import Link from "next/link";
import { Wordmark } from "@/components/brand";

export const metadata: Metadata = { title: "Privacy notice" };

/**
 * How Golden Cement Ghana Ltd.'s finance system uses personal data, for customers' contacts and staff, as the
 * Data Protection Act, 2012 (Act 843) expects. Public: linked from the portal, account links, the
 * document check and the sign-in page. Review with the data protection supervisor before go-live
 * (docs/security/data-protection.md).
 */
const SECTIONS: { title: string; body: React.ReactNode }[] = [
  {
    title: "Who we are",
    body: <p>Golden Cement Ghana Ltd. keeps this finance system to bill deliveries, collect payments and keep its accounts. We are the data controller for the personal data in it, registered with the Data Protection Commission of Ghana.</p>,
  },
  {
    title: "What we keep",
    body: (
      <ul>
        <li><b>Distributors&apos; contacts:</b> names, phone numbers, e-mail addresses and the people allowed to act for a distributor account.</li>
        <li><b>Account records:</b> deliveries, invoices, payments, credit decisions, statements and the messages we send about them.</li>
        <li><b>Sign-ins:</b> for staff and distributor portal users, the username, name, e-mail, role, and when and from which address each sign-in happened.</li>
        <li><b>A record of changes:</b> who changed what in the books and when, kept so the accounts can be audited.</li>
      </ul>
    ),
  },
  {
    title: "Why we use it",
    body: <p>To supply and bill cement under our contracts with distributors, to collect what is owed, to meet tax and accounting law (including VAT invoicing through the Ghana Revenue Authority), and to keep the system secure. We don&apos;t sell personal data or use it for advertising.</p>,
  },
  {
    title: "Who sees it",
    body: <p>Golden Cement Ghana Ltd. staff whose job needs it, each limited by their role; our auditors; the Ghana Revenue Authority for tax invoices; and the banks and mobile-money providers that process payments. Each sees only what their part requires.</p>,
  },
  {
    title: "How long we keep it",
    body: <p>Invoices, receipts, statements and the accounts are kept for as long as tax and company law require us to keep financial records, then removed. Sign-in records are kept for 90 days. Distributor portal access ends when a distributor account is closed.</p>,
  },
  {
    title: "How we protect it",
    body: <p>Access needs a personal sign-in, and staff use a second factor. Data travels encrypted, issued documents can&apos;t be altered without detection, every change is recorded, and backups are encrypted and tested.</p>,
  },
  {
    title: "Your rights",
    body: <p>You can ask what personal data we hold about you, ask us to correct it, and object to how we use it. Ask our accounts office; we answer within the time the law allows. If you aren&apos;t satisfied, you can complain to the Data Protection Commission of Ghana.</p>,
  },
];

export default function PrivacyPage() {
  return (
    <main className="min-h-dvh bg-bg px-5 py-10">
      <article className="mx-auto grid max-w-2xl gap-8">
        <header className="grid gap-5">
          <Wordmark className="w-[140px] text-ink" />
          <div>
            <p className="text-[11px] font-semibold uppercase tracking-[0.16em] text-faint">Finance &amp; Billing</p>
            <h1 className="mt-2 text-[clamp(28px,4vw,38px)] font-semibold leading-tight tracking-[-0.03em] text-ink">Privacy notice</h1>
            <p className="mt-3 text-[15px] leading-7 text-muted">How Golden Cement Ghana Ltd. uses personal data in its finance system, under the Data Protection Act, 2012 (Act 843).</p>
          </div>
        </header>
        {SECTIONS.map((s) => (
          <section key={s.title} className="grid gap-2 text-[14.5px] leading-7 text-fg [&_li]:ml-5 [&_li]:list-disc [&_ul]:grid [&_ul]:gap-1.5">
            <h2 className="text-[17px] font-semibold text-ink">{s.title}</h2>
            {s.body}
          </section>
        ))}
        <footer className="border-t border-border pt-5 text-[12.5px] text-faint">
          <Link href="/" className="text-accent hover:underline">Back to the Golden Cement Ghana Ltd. finance system</Link>
        </footer>
      </article>
    </main>
  );
}
