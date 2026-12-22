import { requirePageAccess } from "@/server/access";
import { RebatesView } from "@/components/receivables/rebates";

export default async function Page() {
  await requirePageAccess("/finance/receivables/rebates");
  return <RebatesView />;
}
