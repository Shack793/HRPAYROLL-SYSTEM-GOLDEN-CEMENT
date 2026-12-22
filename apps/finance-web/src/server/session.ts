import "server-only";

import { randomBytes } from "node:crypto";
import Redis from "ioredis";
import { cookies } from "next/headers";
import { env } from "./env";

/**
 * Server-side sessions. The browser only holds an opaque, httpOnly cookie; the Keycloak tokens stay
 * here. Redis when REDIS_URL is set; memory only in development (production refuses to run without
 * Redis unless ALLOW_MEMORY_SESSIONS=true, because a restart would sign everyone out and two
 * instances would not share sessions). A session ends after 30 minutes without a request, like
 * Keycloak's own idle limit, and after 10 hours in any case.
 */
export type Session = {
  id: string;
  sub: string;
  sid?: string;
  name: string;
  email?: string;
  roles: string[];
  customerId?: string;
  accessToken: string;
  /** Signed Keycloak wallet confirmation; never exposed to browser JavaScript. */
  walletConfirmation?: string;
  refreshToken?: string;
  idToken?: string;
  expiresAt: number;
  createdAt: number;
  /** Last request made with this session (for the idle limit). */
  lastSeen?: number;
};

/** Over HTTPS the __Host- prefix makes the browser insist on Secure, path=/ and no Domain. */
export const SESSION_COOKIE = env.secureCookies ? "__Host-pms_session" : "pms_session";
/** Set by signing out: the next sign-in goes to the person's home page, not back to the page they left. */
export const SIGNED_OUT_COOKIE = "pms_signed_out";
export const MAX_AGE_SECONDS = 10 * 60 * 60;
export const IDLE_SECONDS = 30 * 60;

interface Store {
  get(id: string): Promise<Session | null>;
  set(s: Session): Promise<void>;
  delete(id: string): Promise<void>;
  deleteBySid(sid: string): Promise<number>;
}

class MemoryStore implements Store {
  private sessions = new Map<string, Session>();
  async get(id: string) {
    const s = this.sessions.get(id) ?? null;
    if (s && Date.now() - s.createdAt > MAX_AGE_SECONDS * 1000) {
      this.sessions.delete(id);
      return null;
    }
    return s;
  }
  async set(s: Session) {
    this.sessions.set(s.id, s);
  }
  async delete(id: string) {
    this.sessions.delete(id);
  }
  async deleteBySid(sid: string) {
    let n = 0;
    for (const [id, s] of this.sessions) {
      if (s.sid === sid) {
        this.sessions.delete(id);
        n++;
      }
    }
    return n;
  }
}

class RedisStore implements Store {
  constructor(private redis: Redis) {}
  async get(id: string) {
    const v = await this.redis.get(`pms:session:${id}`);
    return v ? (JSON.parse(v) as Session) : null;
  }
  async set(s: Session) {
    await this.redis.set(`pms:session:${s.id}`, JSON.stringify(s), "EX", MAX_AGE_SECONDS);
    if (s.sid) await this.redis.sadd(`pms:sid:${s.sid}`, s.id);
  }
  async delete(id: string) {
    await this.redis.del(`pms:session:${id}`);
  }
  async deleteBySid(sid: string) {
    const ids = await this.redis.smembers(`pms:sid:${sid}`);
    if (ids.length) await this.redis.del(...ids.map((i) => `pms:session:${i}`));
    await this.redis.del(`pms:sid:${sid}`);
    return ids.length;
  }
}

const globalStore = globalThis as unknown as { __pmsSessions?: Store };

function createStore(): Store {
  if (env.redisUrl) return new RedisStore(new Redis(env.redisUrl));
  if (process.env.NODE_ENV === "production" && process.env.ALLOW_MEMORY_SESSIONS !== "true") {
    throw new Error("REDIS_URL is required in production: sessions must survive restarts and be shared between instances.");
  }
  return new MemoryStore();
}

export const store: Store = new Proxy({} as Store, {
  get: (_t, prop: keyof Store) => {
    const s = (globalStore.__pmsSessions ??= createStore());
    return s[prop].bind(s);
  },
});

export function newSessionId() {
  return randomBytes(32).toString("hex");
}

export async function getSession(): Promise<Session | null> {
  const id = (await cookies()).get(SESSION_COOKIE)?.value;
  if (!id) return null;
  const s = await store.get(id);
  if (!s) return null;
  const now = Date.now();
  const last = s.lastSeen ?? s.createdAt;
  if (now - last > IDLE_SECONDS * 1000 || now - s.createdAt > MAX_AGE_SECONDS * 1000) {
    await store.delete(id);
    return null;
  }
  if (now - last > 60_000) await store.set({ ...s, lastSeen: now });
  return s;
}

export function sessionCookie(id: string) {
  return {
    name: SESSION_COOKIE,
    value: id,
    httpOnly: true,
    secure: env.secureCookies,
    sameSite: "lax" as const,
    path: "/",
    maxAge: MAX_AGE_SECONDS,
  };
}
