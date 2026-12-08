import { requirePageAccess } from "@/server/access";

/** The distributor's own retailers and their orders: the owner's, never a retailer's. */
export default async function Layout({ children }: { children: React.ReactNode }) {
  await requirePageAccess("/portal/team");
  return children;
}
