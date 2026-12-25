// A sales officer registers a new customer (reseller, contractor, institution or factory) on the online registration form; it goes straight to the sales manager.
"use client";

import { Card, EmptyState, PageHeader, Skeleton } from "@pms/ui";
import { ArrowLeft } from "lucide-react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { RegisterForm, type StaffApplication } from "@/components/register-form";
import { useApi } from "@/lib/api";

type Row = {
  id: string; app_no: string; business_name: string; trade_name: string | null; tin: string | null; category: string | null; tax_class: string | null;
  account_type: string; contact_first: string; contact_last: string;
  email: string; phone: string; region: string | null; address: string | null; digital_address: string | null; note: string | null;
  source: "OFFICER" | "SELF"; status: "DRAFT" | "SUBMITTED" | "APPROVED" | "REJECTED"; documents?: { kind: string; filename: string }[];
};

export default function RegisterDistributor() {
  const id = useSearchParams().get("id");
  const app = useApi<Row>(id ? `/api/v1/sales/applications/${id}` : null);
  const a = app.data;
  const editable = !!a && a.source === "OFFICER" && (a.status === "DRAFT" || a.status === "REJECTED");
  const value: StaffApplication | null = a && editable ? {
    id: a.id, appNo: a.app_no, businessName: a.business_name, tradeName: a.trade_name, tin: a.tin, category: a.category, taxClass: a.tax_class,
    accountType: a.account_type, contactFirst: a.contact_first,
    contactLast: a.contact_last, email: a.email, phone: a.phone, region: a.region, address: a.address, digitalAddress: a.digital_address,
    note: a.status === "REJECTED" ? a.note : null, documents: a.documents ?? [],
  } : null;
  return (
    <div className="mx-auto w-full max-w-3xl">
      <Link href="/sales/applications" className="mb-3 inline-flex items-center gap-1.5 text-[13px] text-muted hover:text-fg"><ArrowLeft className="size-4" />New customers</Link>
      <PageHeader eyebrow="Sales" title={id ? (a ? `Change ${a.business_name}` : "Change application") : "Register a customer"} />
      {id && app.error ? <Card><EmptyState title="Not available" /></Card>
        : id && !a ? <Skeleton className="h-[720px]" />
        : id && !editable ? <Card><EmptyState title="This application can't be changed here" description="Only drafts and declined applications taken by sales staff can be changed." /></Card>
        : <Card className="p-6 sm:p-8"><RegisterForm key={a?.id ?? "new"} staff value={value} /></Card>}
    </div>
  );
}
