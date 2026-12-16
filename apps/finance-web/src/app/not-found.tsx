// The page for an address that does not exist; an address that keeps guessing is told to wait.
import { headers } from "next/headers";
import { AuthLanding } from "@/components/auth-landing";
import { clientIp } from "@/server/client-ip";
import { rateLimit } from "@/server/rate-limit";

export default async function NotFound() {
  const limit = await rateLimit("unknown-path", clientIp(await headers()), 30);
  return limit.allowed
    ? <AuthLanding title="Page not found" body="The address may be mistyped, or the page has moved." cta="Go to your home page" ctaHref="/" />
    : <AuthLanding title="Too many requests" body={`Too many unknown addresses from your connection. Try again in ${limit.retryAfter} seconds.`} cta="Go to your home page" ctaHref="/" />;
}
