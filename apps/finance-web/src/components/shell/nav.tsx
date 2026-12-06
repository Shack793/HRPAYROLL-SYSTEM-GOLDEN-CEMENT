import {
  BellRing, BookCheck, BookOpen, Building, CalendarCheck, ChartColumn, ClipboardCheck, Coins, DoorOpen, Factory, FileText, Fuel, Gauge, HandCoins, Inbox,
  Landmark, LayoutDashboard, ListChecks, MapPinned, MessageSquareWarning, Navigation, PackageCheck, PackageSearch, PencilLine, PiggyBank, Receipt, Route,
  Scale, ScrollText, Settings, ShieldCheck, Ship, Store, Sun, Tags, Target, Truck, Undo2, UserCog, UserPlus, Users, Wallet, Warehouse,
} from "lucide-react";
import type * as React from "react";

export type NavItem = {
  href: string; label: string; icon: React.ReactNode;
  badge?: "approvals" | "unbilled" | "bank" | "orders" | "held" | "claims" | "applications" | "notices" | "needs" | "fleet" | "supply";
  /** Shown in the menu only to people with one of these permissions (the page itself may admit more). */
  menuFor?: string[];
  /** Hidden from the menu for people with one of these permissions. */
  menuHiddenFor?: string[];
};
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
    label: "Sales",
    items: [
      { href: "/sales/intelligence", label: "Sales intelligence", icon: <Target /> },
      { href: "/sales/approvals", label: "Order approvals", icon: <ClipboardCheck />, badge: "orders", menuFor: ["SALES_APPROVE"] },
      { href: "/sales/day", label: "My day", icon: <Sun />, menuHiddenFor: ["SALES_APPROVE"] },
      { href: "/sales", label: "Sales overview", icon: <Gauge /> },
      { href: "/sales/orders", label: "Orders", icon: <PackageSearch /> },
      { href: "/sales/plan", label: "Loading plan", icon: <Warehouse />, badge: "held" },
      { href: "/sales/distributors", label: "Distributors", icon: <Store /> },
      { href: "/sales/claims", label: "Claims", icon: <MessageSquareWarning />, badge: "claims" },
      { href: "/sales/applications", label: "New distributors", icon: <UserPlus />, badge: "applications" },
      { href: "/sales/team", label: "Team and targets", icon: <Target /> },
    ],
  },
  {
    label: "Plant operations",
    items: [
      // In the order trucks move: booked, in at the gate, weighed, loaded or offloaded, weighed again, out.
      { href: "/plant/dashboard", label: "Dashboard", icon: <LayoutDashboard />, menuFor: ["WEIGHBRIDGE_RECORD"] },
      { href: "/plant", label: "Operations overview", icon: <Gauge /> },
      { href: "/plant/approvals", label: "Operations approvals", icon: <ClipboardCheck /> },
      { href: "/plant/appointments", label: "Truck appointments", icon: <CalendarCheck /> },
      { href: "/plant/gate", label: "Gate", icon: <DoorOpen /> },
      { href: "/plant/weighbridge", label: "Weighbridge", icon: <Scale /> },
      { href: "/plant/manual-entry", label: "Manual entry", icon: <PencilLine /> },
      { href: "/plant/manual-records", label: "Manual records", icon: <ListChecks /> },
      { href: "/plant/loading", label: "Loading bay", icon: <PackageCheck /> },
      { href: "/plant/register", label: "Weighbridge register", icon: <BookCheck /> },
      { href: "/plant/warehouse", label: "Warehouse", icon: <Warehouse /> },
      { href: "/plant/production", label: "Production", icon: <Factory /> },
    ],
  },
  {
    label: "Fleet",
    items: [
      { href: "/plant/tracking", label: "Live tracking", icon: <Navigation /> },
      { href: "/plant/fleet-approvals", label: "Route and fuel approvals", icon: <ClipboardCheck />, badge: "fleet" },
      { href: "/plant/routes", label: "Routes and places", icon: <Route /> },
      { href: "/plant/fuel", label: "Fuel", icon: <Fuel /> },
      { href: "/plant/fleet", label: "Fleet register", icon: <Truck /> },
    ],
  },
  {
    label: "Supply",
    items: [
      { href: "/supply", label: "Bulk discharges", icon: <Ship />, badge: "supply" },
    ],
  },
  {
    label: "Driver",
    items: [
      { href: "/driver", label: "My trips", icon: <MapPinned /> },
      { href: "/driver/fuel", label: "Fuel", icon: <Fuel /> },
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
      { href: "/customers", label: "Distributor accounts", icon: <Users /> },
      { href: "/receivables/notices", label: "Payment notices", icon: <BellRing />, badge: "notices" },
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
