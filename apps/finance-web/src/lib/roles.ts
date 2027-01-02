/**
 * What to call a person by their roles. Someone with several roles is named by the one that reaches furthest:
 * a system administrator who also supervises operations is a system administrator. Finance, sales and plant
 * roles come before HR's, and everyone's employee role comes last.
 */
const TITLES: [role: string, label: string][] = [
  ["system_admin", "System administrator"],
  ["executive", "Executive"],
  ["general_manager", "General manager"],
  ["finance_manager", "Finance manager"],
  ["finance_supervisor", "Finance supervisor"],
  ["sales_manager", "Sales manager"],
  ["operations_supervisor", "Operations supervisor"],
  ["quality_manager", "Quality manager"],
  ["hse_manager", "HSE manager"],
  ["corporate_affairs_head", "Head of corporate affairs"],
  ["weighbridge_supervisor", "Weighbridge supervisor"],
  ["auditor", "Auditor"],
  ["credit_controller", "Credit controller"],
  ["cashier", "Cashier"],
  ["finance_officer", "Finance officer"],
  ["sales_officer", "Sales officer"],
  ["appointment_officer", "Appointment officer"],
  ["weighbridge_operator", "Weighbridge operator"],
  ["raw_material_officer", "Raw-material officer"],
  ["finished_goods_officer", "Finished-goods officer"],
  ["warehouse_officer", "Warehouse officer"],
  ["control_room", "Control room operator"],
  ["lab_analyst", "Lab analyst"],
  ["hse_officer", "HSE officer"],
  ["procurement_officer", "Procurement officer"],
  ["corporate_affairs_officer", "Corporate affairs officer"],
  ["operations_viewer", "Operations viewer"],
  ["driver", "Driver"],
  ["distributor", "Distributor"],
  ["customer", "Distributor"],
  ["retailer", "Retailer"],
  ["hr_admin", "HR administrator"],
  ["hr_manager", "HR manager"],
  ["hr_officer", "HR officer"],
  ["secretary", "Secretary"],
  ["receptionist", "Receptionist"],
  ["employee", "Employee"],
];

const RANK = new Map(TITLES.map(([role], i) => [role, i]));
const LABEL = new Map(TITLES);

/** The name of one role, or the role itself in words when it is new to this list. */
export function roleLabel(role: string): string {
  const known = LABEL.get(role);
  if (known) return known;
  const words = role.replace(/_/g, " ").trim();
  return words.charAt(0).toUpperCase() + words.slice(1);
}

/** A person's roles, the one that reaches furthest first. Roles new to this list keep their order, after the known ones. */
export function rankRoles(roles: readonly string[] | null | undefined): string[] {
  const list = [...new Set(roles ?? [])].filter((r) => r && !r.startsWith("default-roles"));
  return list
    .map((role, i) => ({ role, i, rank: RANK.get(role) ?? TITLES.length }))
    .sort((a, b) => a.rank - b.rank || a.i - b.i)
    .map((x) => x.role);
}

/** What to call the person: their furthest-reaching role, or nothing when they have none. */
export function roleTitle(roles: readonly string[] | null | undefined): string {
  const top = rankRoles(roles)[0];
  return top ? roleLabel(top) : "";
}
