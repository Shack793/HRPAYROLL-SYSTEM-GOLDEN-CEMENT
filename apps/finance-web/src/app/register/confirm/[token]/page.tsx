import type { Metadata } from "next";
import Link from "next/link";
import { PublicShell, Steps } from "@/components/public-shell";
import { ConfirmRegistration } from "@/components/register-form";

export const metadata: Metadata = { title: "Confirm your registration", robots: { index: false, follow: false }, referrer: "no-referrer" };

/** Public: the link e-mailed after registering. Nothing happens on opening it; the person presses Confirm. */
export default async function ConfirmPage({ params }: { params: Promise<{ token: string }> }) {
  const { token } = await params;
  return (
    <PublicShell product="Distributor registration">
      {/^[0-9a-f]{64}$/.test(token) ? <ConfirmRegistration token={token} /> : (
        <>
          <Steps at={2} />
          <div className="grid justify-items-center gap-3 py-4 text-center">
            <h1 className="font-semibold text-ink" style={{ fontSize: 22 }}>This link is not valid</h1>
            <p className="max-w-xs text-[13.5px] text-muted">Open the link exactly as it is in the email, or register again.</p>
            <Link href="/register" className="mt-3 inline-flex items-center rounded-lg bg-accent px-4 py-2.5 text-[13.5px] font-semibold text-accent-fg hover:bg-accent-hover">Register again</Link>
          </div>
        </>
      )}
    </PublicShell>
  );
}
