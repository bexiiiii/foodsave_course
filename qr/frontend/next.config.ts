import type { NextConfig } from "next";

const apiOrigin = process.env.QR_API_ORIGIN ?? "http://localhost:8098";

const nextConfig: NextConfig = {
  output: "standalone",
  poweredByHeader: false,
  async rewrites() {
    return [
      { source: "/go/:path*", destination: `${apiOrigin}/go/:path*` },
      { source: "/healthz", destination: `${apiOrigin}/healthz` }
    ];
  }
};

export default nextConfig;
