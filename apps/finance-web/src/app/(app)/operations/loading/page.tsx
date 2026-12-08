import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Loading bay" };

export default async function Page() {
  await requirePageAccess("/operations/loading");
  return <View />;
}
