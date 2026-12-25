// The materials list (raw materials, paper bags and other packaging, cement): add one such as clay, or change one; used by the warehouse and the system administrator.
"use client";

import { Badge, Button, Card, type ColumnDef, DataTable, Dialog, Field, Input, NativeSelect, toNumber } from "@pms/ui";
import { Pencil, Plus } from "lucide-react";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { decimalInput, type Item, ITEM_KIND, type ItemKind, OPS, qty, UNIT } from "@/lib/operations";

const invalidate = ["/api/v1/operations"];

export function Materials() {
  const can = useCan();
  const edit = can("OPERATIONS_APPROVE") || can("MATERIALS_MANAGE");
  const items = useApi<Item[]>(`${OPS}/inventory/items`);
  const [open, setOpen] = React.useState<Item | "new" | null>(null);
  const cols = React.useMemo<ColumnDef<Item, unknown>[]>(() => [
    { accessorKey: "name", header: "Material", cell: ({ row: { original: i } }) => <div><p className="font-medium text-ink">{i.name}</p><p className="font-mono text-[11.5px] text-faint">{i.code}</p></div> },
    { accessorKey: "kind", header: "Kind", cell: ({ row: { original: i } }) => <span className="text-muted">{ITEM_KIND[i.kind]}</span> },
    { accessorKey: "uom", header: "Unit", cell: ({ row: { original: i } }) => <span className="text-muted">{i.uom === "BAG" ? `Bags of ${toNumber(i.kgPerUnit)} kg` : UNIT[i.uom]}</span> },
    { accessorKey: "sku", header: "Sold as", cell: ({ row: { original: i } }) => <span className="font-mono text-[12px] text-muted">{i.sku ?? "—"}</span> },
    { accessorKey: "reorderLevel", header: "Reorder level", meta: { align: "right" }, cell: ({ row: { original: i } }) => <span className="tabular">{i.reorderLevel ? qty(i.reorderLevel, i.uom) : "—"}</span> },
    { accessorKey: "active", header: "", cell: ({ row: { original: i } }) => <div className="flex items-center justify-end gap-2">{i.active ? null : <Badge>Not in use</Badge>}
      {edit ? <Button size="icon-sm" variant="ghost" aria-label={`Edit ${i.name}`} onClick={(e) => { e.stopPropagation(); setOpen(i); }}><Pencil /></Button> : null}</div> },
  ], [edit]);
  return (
    <>
      {edit ? <div className="mb-4 flex justify-end"><Button onClick={() => setOpen("new")}><Plus />Add a material</Button></div> : null}
      <Card><DataTable columns={cols} data={items.data?.filter((i) => i.kind !== "SPARE")} loading={items.isLoading} getRowId={(i) => i.id} paginate={false} /></Card>
      <ItemDialog value={open} onClose={() => setOpen(null)} />
    </>
  );
}

function ItemDialog({ value, onClose }: { value: Item | "new" | null; onClose: () => void }) {
  const editing = value && value !== "new" ? value : null;
  const blank = { code: "", name: "", kind: "RAW_MATERIAL" as ItemKind, uom: "BAG", sku: "", kgPerUnit: "50", reorderLevel: "", active: true };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => {
    if (!value) return;
    setF(editing ? { code: editing.code, name: editing.name, kind: editing.kind, uom: editing.uom, sku: editing.sku ?? "", kgPerUnit: editing.kgPerUnit ? String(toNumber(editing.kgPerUnit)) : "50",
      reorderLevel: editing.reorderLevel ? String(toNumber(editing.reorderLevel)) : "", active: editing.active } : blank);
  }, [value]);
  const fg = f.kind === "FINISHED_GOOD";
  const save = useAction(() => api(editing ? `${OPS}/inventory/items/${editing.id}` : `${OPS}/inventory/items`, {
    method: editing ? "PATCH" : "POST",
    body: { code: f.code, name: f.name, kind: f.kind, uom: fg ? f.uom : null, sku: fg ? f.sku : null, kgPerUnit: fg && f.uom === "BAG" ? f.kgPerUnit : null,
      reorderLevel: f.reorderLevel || null, active: f.active },
  }), { success: editing ? "Material saved" : "Material added", invalidate, onSuccess: onClose });
  return (
    <Dialog open={!!value} onOpenChange={(o) => !o && onClose()} title={editing ? `Edit ${editing.name}` : "Add a material"}
      description="A new raw material, such as clay, can then be received, collected, tested, planned, bought and dumped. Code, kind and unit can't change once it has stock movements."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={save.isPending} disabled={!f.code.trim() || !f.name.trim() || (fg && !f.sku.trim())} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Code" hint="Capital letters, digits, dots or dashes"><Input value={f.code} onChange={(e) => setF({ ...f, code: e.target.value.toUpperCase() })} maxLength={40} className="font-mono" placeholder="CLAY" /></Field>
        <Field label="Name"><Input value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} maxLength={120} placeholder={f.kind === "PACKAGING" ? "Paper bag, 42.5R" : "Clay"} /></Field>
        <Field label="Kind">
          <NativeSelect value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value as ItemKind })}>
            {Object.entries(ITEM_KIND).filter(([k]) => k !== "SPARE").map(([k, v]) => <option key={k} value={k}>{v}</option>)}
          </NativeSelect>
        </Field>
        <Field label="Reorder level" hint={fg ? "In bags or tonnes" : f.kind === "PACKAGING" ? "In pieces" : "In tonnes"}><Input inputMode="decimal" value={f.reorderLevel} onChange={(e) => setF({ ...f, reorderLevel: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
        {fg ? <>
          <Field label="Product code it is sold as"><Input value={f.sku} onChange={(e) => setF({ ...f, sku: e.target.value.toUpperCase() })} maxLength={40} className="font-mono" /></Field>
          <Field label="Sold in">
            <NativeSelect value={f.uom} onChange={(e) => setF({ ...f, uom: e.target.value })}><option value="BAG">Bags</option><option value="TONNE">Tonnes (bulk)</option></NativeSelect>
          </Field>
          {f.uom === "BAG" ? <Field label="Bag weight (kg)"><Input inputMode="decimal" value={f.kgPerUnit} onChange={(e) => setF({ ...f, kgPerUnit: decimalInput(e.target.value) })} className="text-right tabular" /></Field> : null}
        </> : null}
        <Field label="In use">
          <NativeSelect value={f.active ? "yes" : "no"} onChange={(e) => setF({ ...f, active: e.target.value === "yes" })}><option value="yes">Yes</option><option value="no">No</option></NativeSelect>
        </Field>
      </div>
    </Dialog>
  );
}
