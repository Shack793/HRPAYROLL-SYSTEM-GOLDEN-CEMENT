export const FINANCE_BASE_PATH = "/finance";

export function financePath(path: string): string {
  const normalized = path.startsWith("/") ? path : `/${path}`;
  if (normalized === FINANCE_BASE_PATH || normalized.startsWith(`${FINANCE_BASE_PATH}/`)) {
    return normalized;
  }
  return `${FINANCE_BASE_PATH}${normalized}`;
}
