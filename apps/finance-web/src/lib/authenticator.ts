export type AuthenticatorStatus = { enabled: boolean; digits?: number; devices: { id: string; name: string }[] };
export type Enrollment = { id: string; secret: string; qr: string; digits: number; period: number; expiresIn: number };
export class EnrollmentError extends Error {
  constructor(public code: string, message: string) { super(message); }
}

/** Secrets live only in component memory and Keycloak's short-lived enrollment cache. */
export async function authenticatorRequest<T>(operation = "", method = "GET", body?: unknown, signal?: AbortSignal): Promise<T> {
  const response = await fetch(`/api/account/authenticator${operation ? `/${operation}` : ""}`, {
    method, cache: "no-store", signal,
    headers: { "x-pms-csrf": "1", "content-type": "application/json" },
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
  const result = await response.json().catch(() => ({ code: "UNAVAILABLE", detail: "The sign-in service is unavailable. Try again shortly." }));
  if (!response.ok) throw new EnrollmentError(result.code ?? "UNAVAILABLE", result.detail ?? "Setup could not be completed. Try again.");
  return result as T;
}
