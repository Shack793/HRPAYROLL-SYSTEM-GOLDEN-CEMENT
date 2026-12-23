import { requirePageAccess } from "@/server/access";
import { ProfitabilityView } from "@/components/costing/profitability";

export default async function Page() {
  await requirePageAccess("/finance/profitability");
  return <ProfitabilityView />;
}
