// The system administrator's materials list: raw materials (add one such as clay), paper bags and other packaging, and cement.
"use client";

import { PageHeader } from "@pms/ui";
import { Materials } from "@/components/operations/materials";

export default function MaterialsView() {
  return (
    <>
      <PageHeader eyebrow="Administration" title="Materials"
        description="Raw materials, paper bags and other packaging, and cement. A raw material added here can be received, collected, tested, planned, bought and dumped." />
      <Materials />
    </>
  );
}
