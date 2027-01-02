import type { NextConfig } from "next";
import { PHASE_PRODUCTION_BUILD } from "next/constants";
import { checkBuildAddresses } from "./src/lib/buildAddresses";

const API = process.env.PLATFORM_API_URL ?? "http://localhost:8080";

const nextConfig: NextConfig = {
  // Same-origin proxy to the Platform API, mirroring the admin portal's proxy.conf.json. The browser
  // never talks to :8080 directly, so the authorization server needs no CORS configuration.
  async rewrites() {
    return [
      { source: "/api/:path*", destination: `${API}/api/:path*` },
      { source: "/oauth2/:path*", destination: `${API}/oauth2/:path*` },
      { source: "/login", destination: `${API}/login` },
      { source: "/mfa", destination: `${API}/mfa` },
      { source: "/logout", destination: `${API}/logout` },
      { source: "/.well-known/:path*", destination: `${API}/.well-known/:path*` },
    ];
  },
};

export default function config(phase: string): NextConfig {
  if (phase === PHASE_PRODUCTION_BUILD) {
    checkBuildAddresses(process.env);
  }
  return nextConfig;
}
