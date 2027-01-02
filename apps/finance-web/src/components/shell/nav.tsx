import { BadgeCheck, BadgePercent, TrendingUp, BellRing, BookCheck, BookOpen, Boxes, Briefcase, Building, CalendarCheck, ChartColumn, ChartSpline, ClipboardCheck, ClipboardList, Coins, DoorOpen, EyeOff, Factory, FileCheck2, FileInput, FilePen, FileText, FlaskConical, Fuel, Gauge, HandCoins, Handshake, HardHat, Inbox, Landmark, LayoutDashboard, Leaf, ListChecks, MapPinned, MessageSquareWarning, Navigation, NotebookPen, PackageCheck, PackageOpen, PackageSearch, PencilLine, PiggyBank, Receipt, ReceiptText, Recycle, Route, Scale, ScrollText, Settings, ShieldCheck, Ship, Siren, Store, Sun, Tags, Target, TestTubes, TriangleAlert, Truck, Undo2, UserCog, UserPlus, Users, Video, Wallet, Warehouse, Weight } from "lucide-react";
import type * as React from "react";

export type NavItem = {
  href: string; label: string; icon: React.ReactNode;
  badge?: "approvals" | "unbilled" | "bank" | "orders" | "held" | "claims" | "complaints" | "applications" | "notices" | "needs" | "retailerOrders" | "stockLow"
    | "fleet" | "supply" | "hse" | "lab" | "corporate" | "planning" | "procurement" | "mail" | "meet"
    | "correspondence" | "correspondenceReview" | "correspondenceApproval";
  /** Shown in the menu only to people with one of these permissions (the page itself may admit more). */
  menuFor?: string[];
  /** Hidden from the menu for people with one of these permissions. */
  menuHiddenFor?: string[];
};
export type NavGroup = { label: string; items: NavItem[] };

export const NAV: NavGroup[] = [
  {
    label: "Communication",
    items: [
      { href: "/webmail", label: "My MailBox", icon: <Inbox />, badge: "mail" },
      { href: "/emeet", label: "eMeet", icon: <Video />, badge: "meet" },
    ],
  },
  {
    label: "Overview",
    items: [
      { href: "/finance", label: "Command centre", icon: <LayoutDashboard /> },
      { href: "/executive", label: "Executive cockpit", icon: <Gauge /> },
      { href: "/finance/approvals", label: "Approvals", icon: <Inbox />, badge: "approvals", menuHiddenFor: ["CREDIT_APPROVE"] },
      { href: "/finance/reports", label: "Reports", icon: <ChartColumn /> },
    ],
  },
  {
    label: "Correspondence",
    items: [
      { href: "/correspondence/inbox", label: "My letter inbox", icon: <Inbox />, badge: "correspondence" },
      { href: "/correspondence/incoming", label: "Incoming letters", icon: <FileInput />, badge: "correspondenceReview" },
      { href: "/correspondence/outgoing", label: "Outgoing letters", icon: <FileText />, badge: "correspondenceApproval" },
      { href: "/correspondence/reports", label: "Correspondence reports", icon: <ChartColumn /> },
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
      { href: "/sales/stock", label: "Stock", icon: <Boxes />, menuFor: ["SALES_APPROVE"] },
      { href: "/sales/plan", label: "Loading plan", icon: <Warehouse />, badge: "held" },
      { href: "/sales/distributors", label: "Distributors", icon: <Store /> },
      { href: "/sales/claims", label: "Claims", icon: <MessageSquareWarning />, badge: "claims" },
      { href: "/sales/complaints", label: "Complaints", icon: <EyeOff />, badge: "complaints" },
      { href: "/sales/applications", label: "New customers", icon: <UserPlus />, badge: "applications" },
      { href: "/sales/team", label: "Team and targets", icon: <Target /> },
      { href: "/sales/rebates", label: "Volume rebates", icon: <BadgePercent />, menuFor: ["SALES_APPROVE"] },
      { href: "/sales/profitability", label: "Profitability", icon: <TrendingUp />, menuFor: ["SALES_APPROVE"] },
    ],
  },
  {
    label: "Plant operations",
    items: [
      // In the order trucks move: booked, in at the gate, weighed, loaded or offloaded, weighed again, out.
      { href: "/operations/dashboard", label: "Dashboard", icon: <LayoutDashboard />, menuFor: ["WEIGHBRIDGE_RECORD"] },
      { href: "/operations", label: "Operations overview", icon: <Gauge />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/approvals", label: "Operations approvals", icon: <ClipboardCheck /> },
      { href: "/operations/appointments", label: "Truck appointments", icon: <CalendarCheck />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/bulk", label: "Bulk bookings", icon: <Boxes />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/gate", label: "Gate", icon: <DoorOpen />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/weighbridge", label: "Weighbridge", icon: <Scale />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/manual-entry", label: "Manual entry", icon: <PencilLine /> },
      { href: "/operations/manual-records", label: "Manual records", icon: <ListChecks />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      // Packing loads from the warehouse (Warehouse, Loading); the bay board stays for the weighbridge and oversight.
      { href: "/operations/loading", label: "Loading bay", icon: <PackageCheck />, menuHiddenFor: ["FINISHED_GOODS_MANAGE", "MANAGEMENT_VIEW"] },
      { href: "/operations/register", label: "Weighbridge register", icon: <BookCheck />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/warehouse", label: "Warehouse", icon: <Warehouse /> },
      { href: "/operations/production", label: "Production", icon: <Factory />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/mill-log", label: "Mill log", icon: <NotebookPen /> },
      { href: "/operations/planning", label: "Stock planning", icon: <ChartSpline />, badge: "planning", menuHiddenFor: ["MANAGEMENT_VIEW"] },
    ],
  },
  {
    label: "Fleet",
    items: [
      { href: "/operations/tracking", label: "Live tracking", icon: <Navigation />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/fleet-approvals", label: "Route and fuel approvals", icon: <ClipboardCheck />, badge: "fleet" },
      { href: "/operations/routes", label: "Routes and places", icon: <Route />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/fuel", label: "Fuel", icon: <Fuel />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/fleet", label: "Fleet register", icon: <Truck />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
    ],
  },
  {
    label: "Supply",
    items: [
      { href: "/operations/supply", label: "Bulk discharges", icon: <Ship />, badge: "supply", menuHiddenFor: ["MANAGEMENT_VIEW"] },
    ],
  },
  {
    label: "Health and safety",
    items: [
      { href: "/operations/hse", label: "Safety dashboard", icon: <HardHat />, badge: "hse" },
      { href: "/operations/hse/incidents", label: "Incidents", icon: <Siren />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/hse/permits", label: "Permits to work", icon: <FileCheck2 />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/hse/risks", label: "Risks and inspections", icon: <TriangleAlert />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/hse/environment", label: "Environment", icon: <Leaf />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/hse/waste", label: "Waste weighing", icon: <Recycle />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/hse/standards", label: "Training and standards", icon: <BookCheck />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/hse/documents", label: "Document register", icon: <FileText />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/hse/report", label: "Report a safety concern", icon: <MessageSquareWarning />, menuHiddenFor: ["HSE_MANAGE"] },
    ],
  },
  {
    label: "Laboratory",
    items: [
      { href: "/operations/lab", label: "Lab dashboard", icon: <FlaskConical />, badge: "lab" },
      { href: "/operations/lab/samples", label: "Samples and results", icon: <TestTubes />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/lab/bags", label: "Bag weights", icon: <Weight />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/operations/lab/specifications", label: "Specifications", icon: <ListChecks />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
    ],
  },
  {
    label: "Corporate affairs",
    items: [
      { href: "/corporate", label: "CA&C dashboard", icon: <BadgeCheck />, badge: "corporate", menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/corporate/requests", label: "Requests and approvals", icon: <ClipboardList />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/corporate/licences", label: "Licences and permits", icon: <ScrollText /> },
    ],
  },
  {
    label: "Procurement",
    items: [
      { href: "/procurement", label: "Procurement dashboard", icon: <Briefcase /> },
      { href: "/procurement/requisitions", label: "Requisitions", icon: <FilePen />, badge: "procurement" },
      { href: "/procurement/quotes", label: "Quotes", icon: <FileInput />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/procurement/orders", label: "Purchase orders", icon: <ClipboardList /> },
      { href: "/procurement/delivery-appointments", label: "Supplier deliveries", icon: <Truck />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/procurement/receiving", label: "Receiving", icon: <PackageOpen />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/procurement/invoices", label: "Invoices", icon: <ReceiptText />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/procurement/stock", label: "Stock and production", icon: <Boxes />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
      { href: "/procurement/suppliers", label: "Suppliers", icon: <Building />, menuHiddenFor: ["MANAGEMENT_VIEW"] },
    ],
  },
  {
    label: "General manager",
    items: [
      { href: "/management", label: "Plant overview", icon: <Gauge /> },
      { href: "/management/profitability", label: "Profitability", icon: <TrendingUp />, menuFor: ["MANAGEMENT_VIEW"] },
      { href: "/finance/approvals", label: "Approvals", icon: <Inbox />, badge: "approvals", menuFor: ["CREDIT_APPROVE"] },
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
      { href: "/finance/billing/unbilled", label: "Unbilled deliveries", icon: <Truck />, badge: "unbilled" },
      { href: "/finance/billing/runs", label: "Billing runs", icon: <ListChecks /> },
      { href: "/finance/billing/invoices", label: "Invoices", icon: <FileText /> },
      { href: "/finance/billing/corrections", label: "Corrections", icon: <Undo2 /> },
    ],
  },
  {
    label: "Receivables",
    items: [
      { href: "/finance/receivables/receipts", label: "Receipts", icon: <Receipt /> },
      { href: "/finance/receivables/allocation", label: "Cash allocation", icon: <HandCoins /> },
      { href: "/finance/receivables/rebates", label: "Volume rebates", icon: <BadgePercent />, menuHiddenFor: ["SALES_APPROVE"] },
      { href: "/finance/customers", label: "Customers", icon: <Users /> },
      { href: "/finance/receivables/notices", label: "Payment notices", icon: <BellRing />, badge: "notices" },
      { href: "/finance/credit", label: "Credit control", icon: <ShieldCheck /> },
      { href: "/finance/wallets", label: "Distributor wallets", icon: <Wallet /> },
      { href: "/finance/collections", label: "Collections", icon: <Coins /> },
      { href: "/finance/banking", label: "Banking", icon: <Landmark />, badge: "bank" },
    ],
  },
  {
    label: "Payables",
    items: [
      { href: "/finance/payables/suppliers", label: "Suppliers", icon: <Building /> },
      { href: "/finance/payables/purchase-invoices", label: "Purchase invoices", icon: <FileCheck2 /> },
      { href: "/finance/payables/bills", label: "Supplier bills", icon: <ScrollText /> },
      { href: "/finance/payables/received", label: "Goods received", icon: <PackageCheck /> },
      { href: "/finance/payables/advances", label: "Advances and credits", icon: <HandCoins /> },
      { href: "/finance/payables/runs", label: "Payment runs", icon: <ClipboardCheck /> },
      { href: "/finance/payables/vouchers", label: "Payment vouchers", icon: <ReceiptText /> },
    ],
  },
  {
    label: "Accounting",
    items: [
      { href: "/finance/ledger/journals", label: "Journals", icon: <BookOpen /> },
      { href: "/finance/ledger/trial-balance", label: "Trial balance", icon: <Scale /> },
      { href: "/finance/ledger/close", label: "Month close", icon: <CalendarCheck /> },
      { href: "/finance/profitability", label: "Profitability", icon: <TrendingUp />, menuFor: ["COMMAND_CENTRE"] },
      { href: "/finance/costing", label: "Production costing", icon: <Factory /> },
      { href: "/finance/budgets", label: "Budgets", icon: <PiggyBank /> },
    ],
  },
  {
    label: "Administration",
    items: [
      { href: "/finance/staff", label: "Manage Staff", icon: <UserCog /> },
      { href: "/finance/suppliers", label: "Suppliers", icon: <Handshake /> },
      { href: "/finance/materials", label: "Materials", icon: <Boxes /> },
      { href: "/finance/pricing", label: "Prices and tax", icon: <Tags /> },
      { href: "/finance/ledger/accounts", label: "Chart of accounts", icon: <Gauge /> },
      { href: "/finance/settings", label: "Settings", icon: <Settings /> },
      { href: "/finance/audit", label: "Audit trail", icon: <ShieldCheck /> },
    ],
  },
];
