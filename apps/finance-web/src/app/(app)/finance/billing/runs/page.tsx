import { requirePageAccess } from "@/server/access";
import View from "./view";

export default async function Page() {
  await requirePageAccess("/finance/billing/runs");
  return <View />;
}
