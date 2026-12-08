import { NextResponse } from "next/server";
import { clientIp } from "@/server/client-ip";
import { env } from "@/server/env";

/** PDFs for the read-only account link: the link's token is the only credential, checked by the API. */
export async function GET(req: Request, ctx: { params: Promise<{ token: string; documentId: string }> }) {
  const { token, documentId } = await ctx.params;
  if (!/^[A-Za-z0-9_-]{16,128}$/.test(token) || !/^[0-9a-f-]{36}$/i.test(documentId)) {
    return NextResponse.json({ title: "Not found" }, { status: 404 });
  }
  const res = await fetch(`${env.apiUrl}/api/v1/public/account/${token}/documents/${documentId}`, {
    cache: "no-store", headers: { "x-forwarded-for": clientIp(req.headers) },
  });
  if (!res.ok) return NextResponse.json({ title: "Not found" }, { status: 404 });
  return new NextResponse(res.body, {
    headers: {
      "content-type": res.headers.get("content-type") ?? "application/pdf",
      "content-disposition": res.headers.get("content-disposition") ?? "inline",
      "cache-control": "private, no-store",
    },
  });
}
