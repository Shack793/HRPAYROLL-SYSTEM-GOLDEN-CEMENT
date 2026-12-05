import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { connection } from "next/server";
import { BrandLockup } from "@/components/brand";
import { financePath } from "@/lib/paths";
import { SITE } from "@/lib/site";

export const metadata: Metadata = { title: "Staff test sign-ins", robots: { index: false, follow: false } };

type Account = [username: string, role: string, what: string, path: string];

const GROUPS: [string, Account[]][] = [
  ["Sales and distributors", [
    ["portal", "Distributor", "Order, pay, name trucks and pickup times, see the collection deadline", "/portal"],
    ["salesofficer", "Sales officer", "Amend truck plates, schedule pickup and release loading", "/sales/day"],
    ["salesmanager", "Sales manager", "Approve orders and review held loads", "/sales/approvals"],
    ["cashier", "Cashier", "Verify payments and review receipts", "/receivables/notices"],
  ]],
  ["Plant operations", [
    ["appointments", "Appointment officer", "Book a date and time for each truck, print gate passes", "/plant/appointments"],
    ["gate", "Gate officer", "Check trucks and use the incoming and outgoing passes", "/plant/gate"],
    ["weighbridge", "Weighbridge operator", "Weigh trucks and print waybills", "/plant/dashboard"],
    ["finishedgoods", "Finished goods officer", "Confirm the bags loaded", "/plant/loading"],
    ["rawmaterials", "Raw-material officer", "Receive materials into the store", "/"],
    ["opsupervisor", "Operations supervisor", "Approve typed weights and exceptions", "/plant/manual-records"],
    ["opsviewer", "Operations viewer", "See the plant without changing anything", "/"],
  ]],
  ["Finance", [
    ["officer", "Finance officer", "Invoices, receipts and billing runs", "/"],
    ["manager", "Finance manager", "Approvals, ledger close and pricing", "/"],
    ["credit", "Credit controller", "Credit limits and holds", "/"],
    ["supervisor", "Finance supervisor", "Review and approve finance work", "/"],
    ["executive", "Executive", "Dashboards and settings", "/"],
    ["auditor", "Auditor", "Read-only access with the audit trail", "/"],
  ]],
];

/**
 * Who to sign in as, by job, for people testing the system: on a developer machine, and on the shared test server where
 * STAFF_TEST_SITE is set. Choosing a card opens the sign-in with the username filled in. Never shown in production.
 */
export default async function StaffTestSite() {
  await connection(); // read the setting when the page is asked for, not when the app is built
  const dev = process.env.NODE_ENV === "development";
  if (!dev && process.env.STAFF_TEST_SITE !== "true") notFound();
  return (
    <main className="mx-auto max-w-6xl px-5 py-10">
      <BrandLockup product="Staff test sign-ins" />
      <p className="mt-8 text-xs font-semibold uppercase tracking-widest text-accent">{dev ? "Local development" : SITE.label ?? "Test server"}</p>
      <h1 className="mt-2 text-3xl font-semibold text-ink">Sign in as a member of staff</h1>
      <p className="mt-3 max-w-2xl text-sm leading-6 text-muted">Choose your job. The sign-in opens with the username filled in; use the test password you were given.</p>
      {GROUPS.map(([group, accounts]) => (
        <section key={group} className="mt-9">
          <h2 className="text-[13px] font-semibold uppercase tracking-[0.08em] text-faint">{group}</h2>
          <div className="mt-3 grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
            {accounts.map(([username, role, what, path]) => (
              <a key={username} href={financePath(`/api/auth/login?retry=1&login_hint=${username}&returnTo=${encodeURIComponent(path)}`)}
                className="rounded-2xl border border-border bg-surface p-5 shadow-card transition hover:border-accent">
                <h3 className="font-semibold text-ink">{role}</h3>
                <p className="mt-2 text-sm text-muted">{what}</p>
                <p className="mt-4 text-xs text-muted">Username: <code className="font-mono text-accent-ink">{username}</code></p>
              </a>
            ))}
          </div>
        </section>
      ))}
      <a className="mt-10 inline-block text-sm text-accent-ink hover:underline" href={financePath("/welcome")}>Back to sign in</a>
    </main>
  );
}
