// The suppliers page for the system administrator.
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata = { title: "Suppliers" };

export default async function Page() {
  await requirePageAccess("/finance/suppliers");
  return <View />;
}
