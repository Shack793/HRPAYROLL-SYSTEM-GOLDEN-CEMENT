// Public page where a business or institution that wants to buy from Golden Cement registers; the sales manager approves it.
import type { Metadata } from "next";
import { PublicShell } from "@/components/public-shell";
import { RegisterForm } from "@/components/register-form";

export const metadata: Metadata = { title: "Open a customer account", robots: { index: false, follow: false } };

export default function RegisterPage() {
  return (
    <PublicShell product="Customer registration">
      <RegisterForm />
    </PublicShell>
  );
}
