"use client";

import { date, Field, Input } from "@pms/ui";
import * as React from "react";

/** A vessel's details on a discharge, each optional. Dates are yyyy-mm-dd. */
export type VesselInput = { vesselName: string; voyageNo: string; billOfLading: string; portBerth: string; vesselArrivedOn: string };

export const NO_VESSEL: VesselInput = { vesselName: "", voyageNo: "", billOfLading: "", portBerth: "", vesselArrivedOn: "" };

/** What the API takes: empty fields as null. */
export function vesselBody(v: VesselInput) {
  return { vesselName: v.vesselName.trim() || null, voyageNo: v.voyageNo.trim() || null, billOfLading: v.billOfLading.trim() || null,
    portBerth: v.portBerth.trim() || null, vesselArrivedOn: v.vesselArrivedOn || null };
}

/** The vessel's fields, laid out in the two-column grid they sit in. */
export function VesselFields({ value, onChange }: { value: VesselInput; onChange: (v: Partial<VesselInput>) => void }) {
  const set = (k: keyof VesselInput) => (e: React.ChangeEvent<HTMLInputElement>) => onChange({ [k]: e.target.value });
  return (
    <>
      <p className="text-[12px] font-semibold uppercase tracking-[0.08em] text-muted sm:col-span-2">The vessel (if it comes by sea)</p>
      <Field label="Vessel"><Input value={value.vesselName} onChange={set("vesselName")} maxLength={120} placeholder="MV Atlantic Star" /></Field>
      <Field label="Voyage no."><Input value={value.voyageNo} onChange={set("voyageNo")} maxLength={40} /></Field>
      <Field label="Bill of lading"><Input value={value.billOfLading} onChange={set("billOfLading")} maxLength={60} /></Field>
      <Field label="Port and berth"><Input value={value.portBerth} onChange={set("portBerth")} maxLength={120} placeholder="Tema Port, berth 4" /></Field>
      <Field label="Arrived on"><Input type="date" value={value.vesselArrivedOn} onChange={set("vesselArrivedOn")} /></Field>
    </>
  );
}

/** "MV Atlantic Star · voyage 12 · BL 4471 · Tema Port, berth 4 · arrived 3 Dec 2026", or null with no vessel. */
export function vesselLine(v: { vesselName: string | null; voyageNo: string | null; billOfLading: string | null; portBerth: string | null;
  vesselArrivedOn: string | null }): string | null {
  if (!v.vesselName && !v.billOfLading) return null;
  return [v.vesselName, v.voyageNo ? `voyage ${v.voyageNo}` : null, v.billOfLading ? `BL ${v.billOfLading}` : null, v.portBerth,
    v.vesselArrivedOn ? `arrived ${date(v.vesselArrivedOn)}` : null].filter(Boolean).join(" · ");
}
