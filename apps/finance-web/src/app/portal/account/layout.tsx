import { requirePageAccess } from "@/server/access";

/** The distributor's own account (invoices, payments, statement, expenses): the owner's, never a retailer's. */
export default async function Layout({ children }: { children: React.ReactNode }) {
  await requirePageAccess("/portal/account");
  return children;
}
