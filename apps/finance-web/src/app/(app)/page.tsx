import { requirePageAccess } from "@/server/access";
import View from "./view";
import { redirect } from "next/navigation";

export default async function Page() {
  const me = await requirePageAccess("/");
  if (me.roles?.includes("executive") && me.permissions?.includes("EXECUTIVE_VIEW")) redirect("/executive");
  return <View />;
}
