import { requirePageAccess } from "@/server/access";
import { Intelligence } from "@/components/sales/intelligence";
export default async function Page(){await requirePageAccess('/sales/intelligence');return <Intelligence />;}
