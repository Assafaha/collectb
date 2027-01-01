import { afterEach, describe, expect, it, vi } from "vitest";
import { PHASE_DEVELOPMENT_SERVER, PHASE_PRODUCTION_BUILD, PHASE_PRODUCTION_SERVER } from "next/constants";
import config from "../../next.config";
import { checkBuildAddresses } from "./buildAddresses";

const GOOD = {
  NEXT_PUBLIC_ISSUER: "https://api.collectb.com",
  NEXT_PUBLIC_BRAND_PORTAL_URL: "https://brands.collectb.com",
  PLATFORM_API_URL: "http://platform-api:8080",
};

describe("checkBuildAddresses", () => {
  afterEach(() => vi.unstubAllEnvs());

  it("runs in a production build only", () => {
    for (const name of Object.keys(GOOD)) {
      vi.stubEnv(name, undefined);
    }
    expect(() => config(PHASE_PRODUCTION_BUILD)).toThrow("NEXT_PUBLIC_ISSUER");
    expect(() => config(PHASE_DEVELOPMENT_SERVER)).not.toThrow();
    expect(() => config(PHASE_PRODUCTION_SERVER)).not.toThrow();
  });

  it("accepts public https addresses and an internal API address", () => {
    expect(() => checkBuildAddresses(GOOD)).not.toThrow();
  });

  it.each(["NEXT_PUBLIC_ISSUER", "NEXT_PUBLIC_BRAND_PORTAL_URL"])("needs a public https %s", (name) => {
    for (const value of [undefined, "", "http://api.collectb.com", "http://localhost:8080", "https://localhost",
      "https://api.localhost", "https://api.internal", "https://127.0.0.1", "https://[::1]", "api.collectb.com"]) {
      expect(() => checkBuildAddresses({ ...GOOD, [name]: value }), String(value)).toThrow(name);
    }
  });

  it("needs the API's address", () => {
    expect(() => checkBuildAddresses({ ...GOOD, PLATFORM_API_URL: undefined })).toThrow("PLATFORM_API_URL");
  });
});
