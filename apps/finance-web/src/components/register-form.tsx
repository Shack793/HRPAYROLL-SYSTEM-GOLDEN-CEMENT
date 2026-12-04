"use client";

import { Button, Field, Input, NativeSelect } from "@pms/ui";
import { Building2, CircleCheck, FileCheck2, FileText, FileUp, MailCheck, MapPin, UserRound, X } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { Steps } from "@/components/public-shell";
import { financePath } from "@/lib/paths";

const REGIONS = ["Greater Accra", "Ashanti", "Central", "Eastern", "Western", "Western North", "Volta", "Oti", "Bono", "Bono East", "Ahafo", "Northern", "Savannah", "North East", "Upper East", "Upper West"];
const TYPES = "image/jpeg,image/png,image/webp,image/heic,application/pdf";
const MAX = 5 * 1024 * 1024;
const DOCUMENTS = [
  { name: "registration", label: "Business registration certificate", required: true },
  { name: "ghanaCard", label: "Owner's Ghana Card", required: true },
  { name: "tinCertificate", label: "TIN certificate", required: false },
] as const;
const REQUIRED: Record<string, string> = {
  businessName: "Enter the business name.", contactFirst: "Enter your first name.", contactLast: "Enter your last name.",
  email: "Enter your email address.", phone: "Enter a phone number.", region: "Choose your region.", address: "Enter the business address.",
};
/** Which field an answer from the server is about. */
const FIELD_OF: Record<string, string> = {
  EMAIL_INVALID: "email", BAD_PHONE: "phone", BAD_TIN: "tin", BAD_REGION: "region", BAD_GPS: "digitalAddress",
  DOCUMENTS_REQUIRED: "documents", BAD_DOCUMENT: "documents", FILE_TYPE: "documents", FILE_TOO_LARGE: "documents", FILE_EMPTY: "documents",
};

type Errors = Record<string, string>;

/** The public sign-up for a new distributor: details and documents, then a link by email to confirm. */
export function RegisterForm() {
  const [busy, setBusy] = React.useState(false);
  const [errors, setErrors] = React.useState<Errors>({});
  const [sentTo, setSentTo] = React.useState<string | null>(null);
  const [files, setFiles] = React.useState<Record<string, File | null>>({});

  async function submit(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const form = new FormData(e.currentTarget);
    const found: Errors = {};
    for (const [name, message] of Object.entries(REQUIRED)) if (!String(form.get(name) ?? "").trim()) found[name] = message;
    for (const d of DOCUMENTS) {
      const f = files[d.name];
      if (d.required && !f) found.documents ??= `Attach the ${d.label.toLowerCase()}.`;
      if (f && f.size > MAX) found.documents = `The ${d.label.toLowerCase()} is larger than 5 MB.`;
    }
    setErrors(found);
    if (Object.keys(found).length) return;
    for (const d of DOCUMENTS) {
      form.delete(d.name);
      const f = files[d.name];
      if (f) form.append(d.name, f, f.name);
    }
    setBusy(true);
    try {
      const res = await fetch(financePath("/api/register"), { method: "POST", body: form, headers: { "x-pms-csrf": "1" } });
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
          <h1 className="text-[22px] font-semibold text-ink" style={{ fontSize: 22 }}>Check your email</h1>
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
      <Steps at={1} />
      <h1 className="font-semibold text-ink" style={{ fontSize: 24, letterSpacing: "-0.02em" }}>Register as a distributor</h1>
      <p className="mt-1.5 text-[13.5px] text-muted">For businesses that want to buy cement from Golden Cement Ghana Ltd. New accounts start on prepaid terms.</p>
      <section className="mt-6 rounded-xl border border-border p-4" aria-label="Distributor qualifications"><h2 className="font-semibold">Distributor application requirements</h2><ul className="mt-2 list-disc pl-5 text-sm text-muted"><li>A registered business and its registration certificate.</li><li>The owner's Ghana Card and complete contact and business address details.</li><li>An email address you can verify using the confirmation link.</li><li>Sales management review and approval before the distributor account is activated.</li></ul><p className="mt-2 text-sm text-muted">A TIN certificate can be supplied where available. Credit terms require separate approval. Contact sales for commercial terms and any minimum purchase requirements.</p></section>
      <form onSubmit={submit} className="mt-6 grid gap-6" noValidate>
        <Section icon={<Building2 />} title="Business" hint="As registered with the Registrar-General's Department">
          <Field className="content-start sm:col-span-2" label="Business name" error={errors.businessName}><Input name="businessName" maxLength={160} autoComplete="organization" /></Field>
          <Field className="content-start" label="TIN (optional)" error={errors.tin}><Input name="tin" maxLength={20} placeholder="C0012345678" /></Field>
        </Section>
        <Section icon={<UserRound />} title="Contact person" hint="The account owner">
          <Field className="content-start" label="First name" error={errors.contactFirst}><Input name="contactFirst" maxLength={80} autoComplete="given-name" /></Field>
          <Field className="content-start" label="Last name" error={errors.contactLast}><Input name="contactLast" maxLength={80} autoComplete="family-name" /></Field>
          <Field className="content-start" label="Email" hint="Becomes your portal sign-in" error={errors.email}><Input name="email" type="email" maxLength={254} autoComplete="email" /></Field>
          <Field className="content-start" label="Phone" error={errors.phone}><Input name="phone" inputMode="tel" maxLength={20} autoComplete="tel" placeholder="024 412 3456" /></Field>
        </Section>
        <Section icon={<MapPin />} title="Location" hint="Your first delivery site">
          <Field className="content-start" label="Region" error={errors.region}>
            <NativeSelect name="region" defaultValue=""><option value="" disabled>Choose…</option>{REGIONS.map((r) => <option key={r}>{r}</option>)}</NativeSelect>
          </Field>
          <Field className="content-start" label="GhanaPost digital address (optional)" error={errors.digitalAddress}><Input name="digitalAddress" maxLength={20} placeholder="GA-123-4567" /></Field>
          <Field className="content-start sm:col-span-2" label="Business address" error={errors.address}><Input name="address" maxLength={300} autoComplete="street-address" placeholder="Street, area and town" /></Field>
        </Section>
        <Section icon={<FileText />} title="Documents" hint="PDF or photo, up to 5 MB each" single>
          {DOCUMENTS.map((d) => (
            <DocumentTile key={d.name} name={d.name} label={d.label} required={d.required} file={files[d.name] ?? null}
              onChange={(f) => setFiles((all) => ({ ...all, [d.name]: f }))} />
          ))}
          {errors.documents ? <p className="text-[12.5px] text-bad">{errors.documents}</p> : null}
        </Section>
        {/* Left empty by people; robots that fill every field are ignored. */}
        <div aria-hidden="true" className="absolute -left-[9999px] h-px w-px overflow-hidden">
          <label>Website<input name="website" tabIndex={-1} autoComplete="off" /></label>
        </div>
        {errors.form ? <p role="alert" className="rounded-lg bg-bad-soft px-3 py-2 text-[13px] text-bad">{errors.form}</p> : null}
        <div className="grid gap-3 border-t border-border pt-5">
          <Button type="submit" variant="primary" loading={busy} className="h-11 w-full text-[14px]">Send registration</Button>
          <p className="text-center text-[12px] text-faint">Our sales manager checks every registration. Once approved, you get an email to set your password.</p>
        </div>
      </form>
    </>
  );
}

function Section({ icon, title, hint, single, children }: { icon: React.ReactNode; title: string; hint: string; single?: boolean; children: React.ReactNode }) {
  return (
    <fieldset className="grid gap-3.5">
      <legend className="mb-3.5 flex items-center gap-2.5">
        <span className="grid size-8 place-items-center rounded-lg bg-accent-soft text-accent-ink [&_svg]:size-4">{icon}</span>
        <span><span className="block text-[14px] font-semibold text-ink">{title}</span><span className="block text-[12px] text-muted">{hint}</span></span>
      </legend>
      <div className={single ? "grid gap-2.5" : "grid gap-4 sm:grid-cols-2"}>{children}</div>
    </fieldset>
  );
}

function DocumentTile({ name, label, required, file, onChange }: { name: string; label: string; required: boolean; file: File | null; onChange: (f: File | null) => void }) {
  const input = React.useRef<HTMLInputElement>(null);
  const size = file ? (file.size >= 1024 * 1024 ? `${(file.size / 1024 / 1024).toFixed(1)} MB` : `${Math.max(1, Math.round(file.size / 1024))} KB`) : "";
  return (
    <div className={`relative flex items-center gap-3 rounded-xl border px-3.5 py-3 transition-colors ${file ? "border-border bg-surface" : "border-dashed border-border-strong bg-surface-2"}`}>
      <span className={`grid size-9 shrink-0 place-items-center rounded-lg ${file ? "bg-good-soft text-good" : "bg-surface-3 text-faint"}`}>
        {file ? <FileCheck2 className="size-4" /> : <FileUp className="size-4" />}
      </span>
      <span className="min-w-0 flex-1">
        <span className="block text-[13px] font-medium text-fg">{label}{required ? "" : " (optional)"}</span>
        <span className="block truncate text-[12px] text-muted">{file ? `${file.name} · ${size}` : "No file chosen"}</span>
      </span>
      {file ? (
        <button type="button" aria-label={`Remove ${label}`} onClick={() => { onChange(null); if (input.current) input.current.value = ""; }}
          className="grid size-8 place-items-center rounded-lg text-faint hover:bg-surface-3 hover:text-ink"><X className="size-4" /></button>
      ) : null}
      <Button type="button" size="sm" onClick={() => input.current?.click()}>{file ? "Change" : "Choose file"}</Button>
      <input ref={input} type="file" name={name} accept={TYPES} className="sr-only" tabIndex={-1} aria-label={label}
        onChange={(e) => onChange(e.target.files?.[0] ?? null)} />
    </div>
  );
}

/** The button on the e-mailed link's page: pressing it sends the registration to the sales manager. */
export function ConfirmRegistration({ token }: { token: string }) {
  const [busy, setBusy] = React.useState(false);
  const [error, setError] = React.useState<string | null>(null);
  const [appNo, setAppNo] = React.useState<string | null>(null);

  async function confirm() {
    setBusy(true);
    setError(null);
    try {
      const res = await fetch(financePath("/api/register/confirm"), {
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
            <h1 className="font-semibold text-ink" style={{ fontSize: 22 }}>Registration sent</h1>
            <p className="max-w-sm text-[13.5px] text-muted">
              Application <span className="font-mono text-fg">{appNo}</span> is with our sales manager. You will get an email when your account is open.
            </p>
            <Link href="/api/auth/login" className="mt-3 inline-flex items-center rounded-lg border border-border bg-surface px-4 py-2.5 text-[13.5px] font-medium text-fg hover:border-border-strong">Back to sign in</Link>
          </>
        ) : (
          <>
            <span className="grid size-12 place-items-center rounded-full bg-accent-soft text-accent-ink"><MailCheck className="size-6" /></span>
            <h1 className="font-semibold text-ink" style={{ fontSize: 22 }}>Confirm your registration</h1>
            <p className="max-w-sm text-[13.5px] text-muted">Press Confirm to send your registration and documents to our sales team.</p>
            {error ? <p role="alert" className="max-w-sm rounded-lg bg-bad-soft px-3 py-2 text-[13px] text-bad">{error}</p> : null}
            <Button variant="primary" loading={busy} onClick={confirm} className="mt-2 h-11 min-w-48">Confirm</Button>
          </>
        )}
      </div>
    </>
  );
}
