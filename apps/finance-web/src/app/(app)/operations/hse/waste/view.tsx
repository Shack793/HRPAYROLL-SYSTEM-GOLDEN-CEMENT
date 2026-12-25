// Waste weighing: logistics book trucks for industrial and office waste, the weighbridge weighs them in and out, and HSE sees every load.
"use client";

import { PageHeader } from "@pms/ui";
import * as React from "react";
import { WasteActions, WasteBoard, type WasteMode } from "./board";

export default function WasteWeighing() {
  const [adding, setAdding] = React.useState<WasteMode | null>(null);
  return (
    <>
      <PageHeader eyebrow="Health, safety and environment" title="Waste weighing"
        description="Trucks taking industrial and office waste off site: booked by logistics, weighed in empty and out loaded at the weighbridge."
        actions={<WasteActions onAdd={setAdding} />} />
      <WasteBoard adding={adding} onAdding={setAdding} />
    </>
  );
}
