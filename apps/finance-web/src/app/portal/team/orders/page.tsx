import { redirect } from "next/navigation";

/** Retailers order from the distributor's stock now: their orders live on Retailer orders. Old links land there. */
export default async function TeamOrders({ searchParams }: { searchParams: Promise<Record<string, string | string[] | undefined>> }) {
  const p = await searchParams;
  const who = typeof p.creator === "string" && p.creator ? p.creator : null;
  redirect(`/portal/retailer-orders?mode=list${who ? `&retailer=${encodeURIComponent(who)}` : ""}`);
}
