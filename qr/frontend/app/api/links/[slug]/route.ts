import { NextResponse } from "next/server";

type RouteContext = { params: Promise<{ slug: string }> };

export async function PUT(request: Request, context: RouteContext) {
  const origin = process.env.QR_API_ORIGIN ?? "http://localhost:8098";
  const token = process.env.QR_ADMIN_TOKEN;
  if (!token) {
    return NextResponse.json({ error: "QR API is not configured" }, { status: 503 });
  }

  const { slug } = await context.params;
  try {
    const response = await fetch(`${origin}/api/links/${encodeURIComponent(slug)}`, {
      method: "PUT",
      cache: "no-store",
      headers: {
        Authorization: `Bearer ${token}`,
        "Content-Type": "application/json"
      },
      body: await request.text()
    });
    return new NextResponse(await response.text(), {
      status: response.status,
      headers: { "Content-Type": response.headers.get("Content-Type") ?? "application/json" }
    });
  } catch {
    return NextResponse.json({ error: "QR API is unavailable" }, { status: 502 });
  }
}
