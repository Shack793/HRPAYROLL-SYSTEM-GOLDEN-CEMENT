/**
 * How the app introduces itself when its address is shared (WhatsApp, Teams, Slack, LinkedIn, X) and in
 * browser tabs. SITE_LABEL (for example "Team test environment") marks a non-production server.
 */
export const SITE = {
  name: "Golden Cement Ghana Ltd.",
  product: "Finance, Billing & Sales",
  title: "Golden Cement SmartProSys",
  description:
    "Golden Cement Ghana Ltd.'s one system for plant operations, sales, finance and HR: trucks are booked, weighed and loaded, distributors order and pay, and invoices and payroll follow.",
  shareDescription:
    "Plant operations, sales, finance and HR & payroll in one system. Distributors order and pay online, every truck is booked, weighed and loaded with a waybill, and finance invoices and reconciles.",
  image: { url: "/share/golden-cement-preview.jpg?v=20261204", width: 1200, height: 630, alt: "Golden Cement SmartProSys: plant operations, sales and distributors, finance and billing, HR and payroll." },
  label: process.env.SITE_LABEL?.trim() || null,
};
