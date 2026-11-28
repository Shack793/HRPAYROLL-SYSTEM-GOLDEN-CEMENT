/**
 * How the app introduces itself when its address is shared (WhatsApp, Teams, Slack, LinkedIn, X) and in
 * browser tabs. SITE_LABEL (for example "Team test environment") marks a non-production server.
 */
export const SITE = {
  name: "Golden Cement Ghana Ltd.",
  product: "Finance, Billing & Sales",
  title: "Finance, Billing & Sales · Golden Cement Ghana Ltd.",
  description:
    "Golden Cement Ghana Ltd.'s Finance, Billing & Sales system: distributors order cement by the truckload, sales approves, trucks load and invoices follow.",
  shareDescription:
    "Distributor portal, sales manager and sales officer workspaces, and finance in one system: order by the truckload, approve with credit and capacity checks, a QR loading slip for every truck, then invoices and payments.",
  image: { url: "/share/golden-cement-preview.jpg?v=20261128", width: 1200, height: 630, alt: "Golden Cement: Finance, Billing & Sales. Distributor portal, sales manager and officers, finance and credit control." },
  label: process.env.SITE_LABEL?.trim() || null,
};
