import type { Metadata } from "next";
import { PublicShell } from "@/components/public-shell";
import { RegisterForm } from "@/components/register-form";

export const metadata: Metadata = { title: "Register as a distributor", robots: { index: false, follow: false } };

/** Public: a business that wants to buy from Golden Cement registers here; the sales manager approves it. */
export default function RegisterPage() {
  return (
    <PublicShell product="Distributor registration">
      <RegisterForm />
    </PublicShell>
  );
}
