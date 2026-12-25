// The customer registration form (resellers, contractors, institutions and factories), public or filled in by sales, and the emailed confirmation step.
"use client";

import { Button, Field, Input, NativeSelect, toast } from "@pms/ui";
import { Building2, CircleCheck, FileText, Info, Landmark, MailCheck, MapPin, Paperclip, Store, Factory, HardHat, UserRound, Users } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import * as React from "react";
import { api, ApiError } from "@/lib/api";
import { FileDrop } from "@/components/file-drop";
import { Steps } from "@/components/public-shell";
import { MB, PROOF_RULES } from "@/lib/files";

const REGIONS = ["Greater Accra", "Ashanti", "Central", "Eastern", "Western", "Western North", "Volta", "Oti", "Bono", "Bono East", "Ahafo", "Northern", "Savannah", "North East", "Upper East", "Upper West"];
const GROUPS = [
  { key: "RESELLER", label: "Reseller", hint: "Distributor, wholesaler or retailer", icon: Store, types: [["DISTRIBUTOR", "Distributor"], ["WHOLESALER", "Wholesaler"], ["RETAILER", "Retailer"]] },
  { key: "CONTRACTOR", label: "Contractor", hint: "Construction firm or real estate developer", icon: HardHat, types: [["CONSTRUCTION", "Construction firm"], ["REAL_ESTATE", "Real estate developer"]] },
  { key: "INSTITUTION", label: "Institution", hint: "Government agency or NGO", icon: Landmark, types: [["GOVERNMENT", "Government agency"], ["NGO", "NGO"]] },
  { key: "FACTORY", label: "Factory", hint: "Makes products with cement", icon: Factory, types: [["FACTORY", "Factory"]] },
] as const;
type Group = (typeof GROUPS)[number];
const WITHHOLDS = new Set(["CONSTRUCTION", "REAL_ESTATE", "FACTORY", "NGO", "GOVERNMENT"]);
const INSTITUTIONS = new Set(["GOVERNMENT", "NGO"]);
const ALL_DOCUMENTS = 18 * MB;
const REQUIRED: Record<string, string> = {
  businessName: "Enter the name as registered.", tin: "Enter the TIN.", contactFirst: "Enter the first name.", contactLast: "Enter the last name.",
  email: "Enter the email address.", phone: "Enter a phone number.", region: "Choose the region.", address: "Enter the address.",
};
const FIELD_OF: Record<string, string> = {
  EMAIL_INVALID: "email", BAD_PHONE: "phone", BAD_TIN: "tin", TIN_REQUIRED: "tin", TIN_TAKEN: "tin", BAD_REGION: "region", BAD_GPS: "digitalAddress",
  DOCUMENTS_REQUIRED: "documents", BAD_DOCUMENT: "documents", FILE_TYPE: "documents", FILE_TOO_LARGE: "documents", FILE_EMPTY: "documents",
  EMAIL_TAKEN: "email", BAD_TYPE: "accountType", BAD_CATEGORY: "category", BAD_TAX_CLASS: "taxClass",
};

export type StaffApplication = {
  id: string; appNo: string; businessName: string; tradeName?: string | null; tin: string | null; category?: string | null; taxClass?: string | null;
  accountType: string; contactFirst: string; contactLast: string; email: string; phone: string; region: string | null; address: string | null;
  digitalAddress: string | null; note: string | null; documents: { kind: string; filename: string }[];
};

type Errors = Record<string, string>;
type Doc = { name: string; kind: string; label: string; required: boolean; hint?: string; title: string };

function documentsFor(category: string): Doc[] {
  const institution = INSTITUTIONS.has(category);
  return [
    institution
      ? { name: "authorityLetter", kind: "AUTHORITY_LETTER", label: "Authority letter", required: true, hint: "On the institution's letterhead, naming the contact person", title: "Add the authority letter" }
      : { name: "registration", kind: "REGISTRATION", label: "Business registration certificate", required: true, hint: "Every page, if it has more than one", title: "Add the registration certificate" },
    { name: "ghanaCard", kind: "GHANA_CARD", label: institution ? "Contact person's Ghana Card" : "Owner's Ghana Card", required: true, hint: "Front and back", title: "Add photos of the Ghana Card" },
    { name: "tinCertificate", kind: "TIN", label: "TIN certificate", required: false, title: "Add the TIN certificate" },
  ];
}

function groupOf(category: string): Group {
  return GROUPS.find((g) => g.types.some(([value]) => value === category)) ?? GROUPS[0];
}

export function RegisterForm({ staff = false, value = null }: { staff?: boolean; value?: StaffApplication | null } = {}) {
  const router = useRouter();
  const [busy, setBusy] = React.useState(false);
  const [errors, setErrors] = React.useState<Errors>({});
  const [sentTo, setSentTo] = React.useState<string | null>(null);
  const [files, setFiles] = React.useState<Record<string, File[]>>({});
  const [category, setCategory] = React.useState<string>(value?.category ?? "DISTRIBUTOR");
  const group = groupOf(category);
  const documents = documentsFor(category);
  const institution = INSTITUTIONS.has(category);
  const you = staff ? "their" : "your";

  async function submit(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const form = new FormData(e.currentTarget);
    const found: Errors = {};
    for (const [name, message] of Object.entries(REQUIRED)) if (!String(form.get(name) ?? "").trim()) found[name] = message;
    for (const d of documents) {
      const kept = value?.documents.some((x) => x.kind === d.kind);
      if (d.required && !files[d.name]?.length && !kept) found.documents ??= `Attach the ${d.label.charAt(0).toLowerCase()}${d.label.slice(1)}.`;
    }
    setErrors(found);
    if (Object.keys(found).length) return;
    for (const d of ["registration", "authorityLetter", "ghanaCard", "tinCertificate"]) form.delete(d);
    for (const d of documents) for (const f of files[d.name] ?? []) form.append(d.name, f, f.name);
    setBusy(true);
    if (staff) {
      form.delete("website");
      if (value) form.set("id", value.id);
      try {
        const saved = await api<{ id: string; app_no?: string }>("/api/v1/sales/applications/register", { body: form });
        toast.success(`${String(form.get("businessName") ?? "").trim()} sent to the sales manager`);
        router.push(`/sales/applications?status=SUBMITTED&open=${saved.id}`);
      } catch (err) {
        const p = err instanceof ApiError ? err.problem as { detail?: string; code?: string } : null;
        const field = p?.code ? FIELD_OF[p.code] : undefined;
        setErrors({ [field ?? "form"]: p?.detail ?? "The registration could not be sent. Check your connection and try again." });
        setBusy(false);
      }
      return;
    }
    try {
      const res = await fetch("/api/register", { method: "POST", body: form, headers: { "x-pms-csrf": "1" } });
      const body = (await res.json().catch(() => ({}))) as { detail?: string; code?: string };
      if (res.ok) {
        setSentTo(String(form.get("email") ?? "").trim().toLowerCase());
        return;
      }
      const field = body.code ? FIELD_OF[body.code] : undefined;
      setErrors({ [field ?? "form"]: body.detail ?? "The registration could not be sent. Try again." });
    } catch {
      setErrors({ form: "The registration could not be sent. Check your connection and try again." });
    } finally {
      setBusy(false);
    }
  }

  if (sentTo !== null) {
    return (
      <>
        <Steps at={2} />
        <div className="grid justify-items-center gap-3 py-4 text-center">
          <span className="grid size-12 place-items-center rounded-full bg-good-soft text-good"><MailCheck className="size-6" /></span>
          <h1 className="text-[22px] font-semibold text-ink">Check your email</h1>
          <p className="max-w-sm text-[13.5px] text-muted">
            We sent a link to <span className="font-medium text-fg">{sentTo}</span>. Open it within 24 hours and press Confirm to send your registration to our sales team.
          </p>
          <p className="text-[12.5px] text-faint">Not there after a few minutes? Look in spam or junk.</p>
          <Link href="/api/auth/login" className="mt-3 inline-flex items-center rounded-lg bg-accent px-4 py-2.5 text-[13.5px] font-semibold text-accent-fg hover:bg-accent-hover">Back to sign in</Link>
        </div>
      </>
    );
  }

  return (
    <>
      {staff ? null : <>
        <Steps at={1} />
        <h1 className="text-[24px] font-semibold tracking-[-0.02em] text-ink">Open a customer account</h1>
        <p className="mt-1.5 text-[13.5px] text-muted">For businesses and institutions that buy cement from Golden Cement Ghana Ltd. Our sales team checks every application.</p>
      </>}
      {value?.note ? <p className="mt-4 rounded-lg bg-bad-soft px-3 py-2 text-[13px] text-bad">Declined: {value.note}</p> : null}
      <form onSubmit={submit} className={`${staff && !value?.note ? "" : "mt-6 "}grid gap-7`} noValidate>
        <Section icon={<Users />} title="Who is buying" hint={`Choose what best describes ${staff ? "the customer" : "you"}`} single>
          <input type="hidden" name="category" value={category} />
          <div role="radiogroup" aria-label="Kind of customer" className="grid gap-2.5 sm:grid-cols-2">
            {GROUPS.map((g) => {
              const on = g.key === group.key;
              const Icon = g.icon;
              return (
                <label key={g.key} className={`flex cursor-pointer items-start gap-3 rounded-xl border px-3.5 py-3 transition-colors ${on ? "border-accent bg-accent-soft" : "border-border bg-surface hover:border-border-strong"}`}>
                  <input type="radio" name="group" value={g.key} checked={on} onChange={() => setCategory(g.types[0][0])} className="sr-only" />
                  <span className={`mt-0.5 grid size-8 shrink-0 place-items-center rounded-lg ${on ? "bg-accent text-accent-fg" : "bg-surface-3 text-muted"}`}><Icon className="size-4" /></span>
                  <span className="min-w-0">
                    <span className="block text-[13.5px] font-semibold text-ink">{g.label}</span>
                    <span className="block text-[12px] text-muted">{g.hint}</span>
                  </span>
                </label>
              );
            })}
          </div>
          {group.types.length > 1 ? (
            <Field className="content-start sm:max-w-xs" label="Type" error={errors.category}>
              <NativeSelect value={category} onChange={(e) => setCategory(e.target.value)}>
                {group.types.map(([v, l]) => <option key={v} value={v}>{l}</option>)}
              </NativeSelect>
            </Field>
          ) : errors.category ? <p className="text-[12.5px] text-bad">{errors.category}</p> : null}
          {WITHHOLDS.has(category) ? (
            <p className="flex items-start gap-2 rounded-lg bg-surface-2 px-3 py-2.5 text-[12.5px] text-muted">
              <Info className="mt-0.5 size-4 shrink-0 text-accent-ink" />
              <span>{institution ? "Institutions" : category === "FACTORY" ? "Factories" : "Contractors"} withhold tax on payments to Golden Cement. Finance confirms this, the credit terms and the VAT treatment before the account opens.</span>
            </p>
          ) : null}
        </Section>

        <Section icon={institution ? <Landmark /> : <Building2 />} title={institution ? "Institution" : "Business"} hint={institution ? "As it appears on official letters" : "As registered with the Registrar-General's Department"}>
          <Field className="content-start sm:col-span-2" label={institution ? "Name of the institution" : "Legal name"} error={errors.businessName}>
            <Input name="businessName" maxLength={160} autoComplete={staff ? "off" : "organization"} defaultValue={value?.businessName} />
          </Field>
          <Field className="content-start" label="Trade name (optional)" hint={institution ? "A short name, if it has one" : "If it trades under another name"} error={errors.tradeName}>
            <Input name="tradeName" maxLength={160} autoComplete="off" defaultValue={value?.tradeName ?? undefined} />
          </Field>
          <Field className="content-start" label="TIN" hint={errors.tin ? undefined : institution ? "The institution's TIN" : `Or ${you} Ghana Card number`} error={errors.tin}>
            <Input name="tin" required maxLength={20} placeholder="C0012345678" autoCapitalize="characters" defaultValue={value?.tin ?? undefined} />
          </Field>
          <Field className="content-start" label="VAT treatment" hint={errors.taxClass ? undefined : "Finance confirms it"} error={errors.taxClass}>
            <NativeSelect name="taxClass" defaultValue={value?.taxClass ?? "STANDARD"}>
              <option value="STANDARD">Standard-rated (VAT applies)</option><option value="EXEMPT">Exempt</option><option value="ZERO_RATED">Zero-rated export</option>
            </NativeSelect>
          </Field>
          {staff ? (
            <Field className="content-start" label="Pays" error={errors.accountType}>
              <NativeSelect name="accountType" defaultValue={value?.accountType ?? "PREPAID"}>
                <option value="PREPAID">Prepaid (pays before loading)</option><option value="CASH">Cash</option><option value="ACCOUNT">Credit account (finance sets the limit)</option>
              </NativeSelect>
            </Field>
          ) : null}
        </Section>

        <Section icon={<UserRound />} title="Contact person" hint={staff ? "Who the account belongs to" : "Who the account belongs to: you"}>
          <Field className="content-start" label="First name" error={errors.contactFirst}><Input name="contactFirst" maxLength={80} autoComplete={staff ? "off" : "given-name"} defaultValue={value?.contactFirst} /></Field>
          <Field className="content-start" label="Last name" error={errors.contactLast}><Input name="contactLast" maxLength={80} autoComplete={staff ? "off" : "family-name"} defaultValue={value?.contactLast} /></Field>
          <Field className="content-start" label="Email" hint={errors.email ? undefined : `Becomes ${you} sign-in`} error={errors.email}><Input name="email" type="email" maxLength={254} autoComplete={staff ? "off" : "email"} defaultValue={value?.email} /></Field>
          <Field className="content-start" label="Phone" error={errors.phone}><Input name="phone" inputMode="tel" maxLength={20} autoComplete={staff ? "off" : "tel"} placeholder="024 412 3456" defaultValue={value?.phone} /></Field>
        </Section>

        <Section icon={<MapPin />} title="Location" hint={`${staff ? "Their" : "Your"} first delivery site`}>
          <Field className="content-start" label="Region" error={errors.region}>
            <NativeSelect name="region" defaultValue={value?.region ?? ""}><option value="" disabled>Choose…</option>{REGIONS.map((r) => <option key={r}>{r}</option>)}</NativeSelect>
          </Field>
          <Field className="content-start" label="GhanaPost digital address (optional)" error={errors.digitalAddress}><Input name="digitalAddress" maxLength={20} placeholder="GA-123-4567" autoCapitalize="characters" defaultValue={value?.digitalAddress ?? undefined} /></Field>
          <Field className="content-start sm:col-span-2" label="Address" error={errors.address}><Input name="address" maxLength={300} autoComplete={staff ? "off" : "street-address"} placeholder="Street, area and town" defaultValue={value?.address ?? undefined} /></Field>
        </Section>

        <Section icon={<FileText />} title="Documents" hint="PDFs or photos, up to 3 for each, 5 MB each" single>
          {documents.map((d) => {
            const others = documents.filter((o) => o.name !== d.name).flatMap((o) => files[o.name] ?? []).reduce((sum, f) => sum + f.size, 0);
            const kept = (value?.documents ?? []).filter((x) => x.kind === d.kind);
            return (
              <div key={d.name} className="grid gap-1.5">
                <FileDrop compact label={`${d.label}${d.required && !kept.length ? "" : " (optional)"}`} hint={kept.length ? "New files replace the ones attached" : d.hint} files={files[d.name] ?? []} busy={busy}
                  rules={{ ...PROOF_RULES, max: 3, totalBytes: Math.max(0, ALL_DOCUMENTS - others) }} title={d.title}
                  onChange={(next) => setFiles((all) => ({ ...all, [d.name]: next }))} />
                {kept.length && !files[d.name]?.length ? <p className="flex items-center gap-1.5 text-[12px] text-muted"><Paperclip className="size-3.5" />Attached: {kept.map((x) => x.filename).join(", ")}</p> : null}
              </div>
            );
          })}
          {errors.documents ? <p className="text-[12.5px] text-bad">{errors.documents}</p> : null}
        </Section>

        {staff ? null : <div aria-hidden="true" className="absolute -left-[9999px] h-px w-px overflow-hidden">
          <label>Website<input name="website" tabIndex={-1} autoComplete="off" /></label>
        </div>}

        <section className="rounded-xl border border-border bg-surface-2 p-4" aria-label="What happens next">
          <h2 className="text-[13.5px] font-semibold text-ink">What happens next</h2>
          <ol className="mt-2 grid gap-1.5 text-[12.5px] text-muted">
            {(staff
              ? ["The sales manager checks the application and its documents.", "Finance approves the account terms: credit, VAT and withholding tax.", "The customer gets an email to set their password, then orders from the portal."]
              : ["Confirm your email with the link we send you.", "Our sales manager checks your application and documents.", "Finance approves your account terms, then you get an email to set your password."]
            ).map((line, i) => (
              <li key={line} className="flex gap-2"><span className="grid size-5 shrink-0 place-items-center rounded-full bg-accent-soft text-[11px] font-semibold text-accent-ink">{i + 1}</span>{line}</li>
            ))}
          </ol>
        </section>

        {errors.form ? <p role="alert" className="rounded-lg bg-bad-soft px-3 py-2 text-[13px] text-bad">{errors.form}</p> : null}
        <Button type="submit" variant="primary" loading={busy} className="h-11 w-full text-[14px]">{staff ? "Send to the sales manager" : "Send registration"}</Button>
      </form>
    </>
  );
}

function Section({ icon, title, hint, single, children }: { icon: React.ReactNode; title: string; hint: string; single?: boolean; children: React.ReactNode }) {
  return (
    <div className="border-t border-border pt-6 first:border-t-0 first:pt-0">
      <fieldset className="grid min-w-0 gap-3.5">
        <legend className="mb-3.5 flex items-center gap-2.5">
          <span className="grid size-8 place-items-center rounded-lg bg-accent-soft text-accent-ink [&_svg]:size-4">{icon}</span>
          <span><span className="block text-[14px] font-semibold text-ink">{title}</span><span className="block text-[12px] text-muted">{hint}</span></span>
        </legend>
        <div className={single ? "grid gap-3" : "grid gap-4 sm:grid-cols-2"}>{children}</div>
      </fieldset>
    </div>
  );
}

export function ConfirmRegistration({ token }: { token: string }) {
  const [busy, setBusy] = React.useState(false);
  const [error, setError] = React.useState<string | null>(null);
  const [appNo, setAppNo] = React.useState<string | null>(null);

  async function confirm() {
    setBusy(true);
    setError(null);
    try {
      const res = await fetch("/api/register/confirm", {
        method: "POST", headers: { "content-type": "application/json", "x-pms-csrf": "1" }, body: JSON.stringify({ token }),
      });
      const body = (await res.json().catch(() => ({}))) as { appNo?: string; detail?: string };
      if (res.ok) setAppNo(body.appNo ?? "");
      else setError(body.detail ?? "The registration could not be confirmed. Try again.");
    } catch {
      setError("The registration could not be confirmed. Check your connection and try again.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <>
      <Steps at={appNo !== null ? 3 : 2} />
      <div className="grid justify-items-center gap-3 py-4 text-center">
        {appNo !== null ? (
          <>
            <span className="grid size-12 place-items-center rounded-full bg-good-soft text-good"><CircleCheck className="size-6" /></span>
            <h1 className="text-[22px] font-semibold text-ink">Registration sent</h1>
            <p className="max-w-sm text-[13.5px] text-muted">
              Application <span className="font-mono text-fg">{appNo}</span> is with our sales manager. You will get an email when your account is open.
            </p>
            <Link href="/api/auth/login" className="mt-3 inline-flex items-center rounded-lg border border-border bg-surface px-4 py-2.5 text-[13.5px] font-medium text-fg hover:border-border-strong">Back to sign in</Link>
          </>
        ) : (
          <>
            <span className="grid size-12 place-items-center rounded-full bg-accent-soft text-accent-ink"><MailCheck className="size-6" /></span>
            <h1 className="text-[22px] font-semibold text-ink">Confirm your registration</h1>
            <p className="max-w-sm text-[13.5px] text-muted">Press Confirm to send your registration and documents to our sales team.</p>
            {error ? <p role="alert" className="max-w-sm rounded-lg bg-bad-soft px-3 py-2 text-[13px] text-bad">{error}</p> : null}
            <Button variant="primary" loading={busy} onClick={confirm} className="mt-2 h-11 min-w-48">Confirm</Button>
          </>
        )}
      </div>
    </>
  );
}
