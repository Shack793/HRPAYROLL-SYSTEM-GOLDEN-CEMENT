import { requirePageAccess } from "@/server/access";
import View from "./view";
import { redirect } from "next/navigation";
import { env } from "@/server/env";

export default async function Page() {
  const me = await requirePageAccess("/finance");
  if (me.roles?.includes("executive") && me.permissions?.includes("EXECUTIVE_COCKPIT")) redirect(`${env.appUrl}/executive`);
  return <View />;
}
