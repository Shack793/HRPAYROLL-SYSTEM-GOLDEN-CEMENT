/** The HR & Payroll roles. People and their roles are kept once, in Manage Staff, for every module. */
export const HR_ROLES = ["hr_admin", "hr_officer", "hr_manager", "receptionist", "employee"];

export function hasHrRole(roles?: string[] | null): boolean {
  return (roles ?? []).some((role) => HR_ROLES.includes(role));
}
