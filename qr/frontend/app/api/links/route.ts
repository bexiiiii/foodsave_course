import { NextResponse } from "next/server";

export const dynamic = "force-dynamic";

export async function GET() {
  const origin = process.env.QR_API_ORIGIN ?? "http://localhost:8098";
  const token = process.env.QR_ADMIN_TOKEN;
  if (!token) {
    return NextResponse.json({ error: "QR API is not configured" }, { status: 503 });
  }

  try {
    const response = await fetch(`${origin}/api/links`, {
      cache: "no-store",
      headers: { Authorization: `Bearer ${token}` }
    });
    return new NextResponse(await response.text(), {
      status: response.status,
      headers: { "Content-Type": response.headers.get("Content-Type") ?? "application/json" }
    });
  } catch {
    return NextResponse.json({ error: "QR API is unavailable" }, { status: 502 });
  }
}
