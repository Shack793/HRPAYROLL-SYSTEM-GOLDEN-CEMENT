import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Routes and places" };

export default async function Page() {
  await requirePageAccess("/operations/routes");
  return <View />;
}
