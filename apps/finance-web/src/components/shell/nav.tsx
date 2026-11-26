import {
  BookOpen, Building, CalendarCheck, ChartColumn, ClipboardCheck, Coins, Factory, FileText, Gauge, HandCoins, Inbox, Landmark,
  LayoutDashboard, ListChecks, PiggyBank, Receipt, Scale, ScrollText, Settings, ShieldCheck, Tags, Truck, Undo2, UserCog, Users, Wallet,
} from "lucide-react";
import type * as React from "react";

export type NavItem = { href: string; label: string; icon: React.ReactNode; badge?: "approvals" | "unbilled" | "bank" };
export type NavGroup = { label: string; items: NavItem[] };

export const NAV: NavGroup[] = [
  {
    label: "Overview",
    items: [
      { href: "/", label: "Command centre", icon: <LayoutDashboard /> },
      { href: "/executive", label: "Executive cockpit", icon: <Gauge /> },
      { href: "/approvals", label: "Approvals", icon: <Inbox />, badge: "approvals" },
      { href: "/reports", label: "Reports", icon: <ChartColumn /> },
    ],
  },
  {
    label: "Billing",
    items: [
      { href: "/billing/unbilled", label: "Unbilled deliveries", icon: <Truck />, badge: "unbilled" },
      { href: "/billing/runs", label: "Billing runs", icon: <ListChecks /> },
      { href: "/billing/invoices", label: "Invoices", icon: <FileText /> },
      { href: "/billing/corrections", label: "Corrections", icon: <Undo2 /> },
    ],
  },
  {
    label: "Receivables",
    items: [
      { href: "/receivables/receipts", label: "Receipts", icon: <Receipt /> },
      { href: "/receivables/allocation", label: "Cash allocation", icon: <HandCoins /> },
      { href: "/customers", label: "Customers", icon: <Users /> },
      { href: "/credit", label: "Credit control", icon: <ShieldCheck /> },
      { href: "/wallets", label: "Prepaid wallets", icon: <Wallet /> },
      { href: "/collections", label: "Collections", icon: <Coins /> },
      { href: "/banking", label: "Banking", icon: <Landmark />, badge: "bank" },
    ],
  },
  {
    label: "Payables",
    items: [
      { href: "/payables/suppliers", label: "Suppliers", icon: <Building /> },
      { href: "/payables/bills", label: "Supplier bills", icon: <ScrollText /> },
      { href: "/payables/runs", label: "Payment runs", icon: <ClipboardCheck /> },
    ],
  },
  {
    label: "Accounting",
    items: [
      { href: "/ledger/journals", label: "Journals", icon: <BookOpen /> },
      { href: "/ledger/trial-balance", label: "Trial balance", icon: <Scale /> },
      { href: "/ledger/close", label: "Month close", icon: <CalendarCheck /> },
      { href: "/costing", label: "Production costing", icon: <Factory /> },
      { href: "/budgets", label: "Budgets", icon: <PiggyBank /> },
    ],
  },
  {
    label: "Administration",
    items: [
      { href: "/staff", label: "Manage Staff", icon: <UserCog /> },
      { href: "/pricing", label: "Prices and tax", icon: <Tags /> },
      { href: "/ledger/accounts", label: "Chart of accounts", icon: <Gauge /> },
      { href: "/settings", label: "Settings", icon: <Settings /> },
      { href: "/audit", label: "Audit trail", icon: <ShieldCheck /> },
    ],
  },
];
