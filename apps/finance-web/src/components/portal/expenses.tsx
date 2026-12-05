"use client";
import * as React from "react";
import { Button, Card, Field, Input, NativeSelect, money, date } from "@pms/ui";
import { api, useAction, useApi } from "@/lib/api";

type Expense = { id: string; category: string; description: string; amount: string; expense_date: string; due_date: string | null; reference: string | null; vehicle_reg: string | null; paid: boolean };
export function DistributorExpenses() {
  const q = useApi<Expense[]>("/api/v1/portal/expenses");
  const team = useApi<{access: string}>("/api/v1/portal/team");
  const canWrite = ["OWNER", "ACCOUNTS"].includes(team.data?.access ?? "");
  const form = React.useRef<HTMLFormElement>(null);
  const save = useAction((body: Record<string, unknown>) => api("/api/v1/portal/expenses", {body}), {success: "Expense recorded", invalidate: ["/api/v1/portal/expenses"], onSuccess: () => form.current?.reset()});
  const paid = useAction((id: string) => api(`/api/v1/portal/expenses/${id}/paid`, {body: {}}), {success: "Marked paid", invalidate: ["/api/v1/portal/expenses"]});
  return <Card className="mb-6 p-5"><h2 className="font-semibold">Business utilities and truck expenses</h2><p className="mb-4 text-sm text-muted">Track your own costs in GHS. Recording a cost or marking it paid does not transfer money or change your cement account balance.</p>
    {canWrite ? <form ref={form} className="mb-5 grid gap-3 sm:grid-cols-3" onSubmit={e => {e.preventDefault(); const d = new FormData(e.currentTarget); save.mutate({category:d.get("category"), description:d.get("description"), amount:d.get("amount"), expenseDate:d.get("expenseDate"), dueDate:d.get("dueDate") || null, reference:d.get("reference"), vehicleReg:d.get("vehicleReg"), paid:d.get("paid") === "on"});}}>
      <Field label="Category"><NativeSelect name="category">{["BILL","TRUCK_FUNDING","FUEL","MAINTENANCE","OTHER"].map(k => <option key={k} value={k}>{k.replaceAll("_", " ")}</option>)}</NativeSelect></Field>
      <Field label="Description"><Input name="description" required maxLength={500}/></Field><Field label="Amount (GHS)"><Input name="amount" type="number" min="0.01" step="0.01" required/></Field>
      <Field label="Expense date"><Input name="expenseDate" type="date" required/></Field><Field label="Due date"><Input name="dueDate" type="date"/></Field><Field label="Payment / bill reference"><Input name="reference" maxLength={200}/></Field><Field label="Truck registration"><Input name="vehicleReg" maxLength={50}/></Field>
      <label className="flex items-center gap-2"><input name="paid" type="checkbox"/>Already paid</label><Button type="submit" loading={save.isPending}>Record expense</Button>
    </form> : null}
    {q.error ? <p role="alert">Expenses could not be loaded.</p> : q.isLoading ? <p>Loading expenses…</p> : <><p className="mb-3 text-sm">Outstanding in displayed records: {money((q.data ?? []).filter(x => !x.paid).reduce((n,x) => n + Number(x.amount),0))}</p><div className="grid gap-2">{(q.data ?? []).map(x => <div key={x.id} className="flex flex-wrap justify-between gap-3 border-t border-border py-3"><div><p className="font-medium">{x.description} · {money(x.amount)}</p><p className="text-xs text-muted">{x.category.replaceAll("_"," ")} · {date(x.expense_date)}{x.due_date ? ` · Due ${date(x.due_date)}` : ""}{x.vehicle_reg ? ` · ${x.vehicle_reg}` : ""}{x.reference ? ` · Ref ${x.reference}` : ""}</p></div>{x.paid ? <span>Paid</span> : canWrite ? <Button size="sm" disabled={paid.isPending} onClick={() => paid.mutate(x.id)}>Mark paid</Button> : <span>Unpaid</span>}</div>)}</div><p className="mt-2 text-xs text-muted">Showing up to 500 most recent expenses.</p></>}
  </Card>;
}
