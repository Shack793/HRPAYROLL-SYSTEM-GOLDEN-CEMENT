import type { Metadata } from "next";
import { Suspense } from "react";
import { Messenger } from "@/components/chat/messenger";
import { requirePageAccess } from "@/server/access";

export const metadata: Metadata = { title: "Live Chat" };

export default async function Page() {
  await requirePageAccess("/messages");
  return <Suspense><Messenger /></Suspense>;
}
