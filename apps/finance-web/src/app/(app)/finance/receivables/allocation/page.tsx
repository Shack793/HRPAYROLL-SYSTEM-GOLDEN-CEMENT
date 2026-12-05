import { requirePageAccess } from "@/server/access";
import View from "./view";

export default async function Page() {
  await requirePageAccess("/finance/receivables/allocation");
  return <View />;
}
