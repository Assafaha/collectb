import { describe, expect, it } from "vitest";
import { checkBuildAddresses } from "./buildAddresses";

const GOOD = {
  NEXT_PUBLIC_ISSUER: "https://api.collectb.com",
  NEXT_PUBLIC_BRAND_PORTAL_URL: "https://brands.collectb.com",
  PLATFORM_API_URL: "http://platform-api:8080",
};

describe("checkBuildAddresses", () => {
  it("accepts public https addresses and an internal API address", () => {
    expect(() => checkBuildAddresses(GOOD)).not.toThrow();
  });

  it.each(["NEXT_PUBLIC_ISSUER", "NEXT_PUBLIC_BRAND_PORTAL_URL"])("needs a public https %s", (name) => {
    for (const value of [undefined, "", "http://api.collectb.com", "http://localhost:8080", "https://localhost",
      "https://api.localhost", "https://127.0.0.1", "https://[::1]", "api.collectb.com"]) {
      expect(() => checkBuildAddresses({ ...GOOD, [name]: value }), String(value)).toThrow(name);
    }
  });

  it("needs the API's address", () => {
    expect(() => checkBuildAddresses({ ...GOOD, PLATFORM_API_URL: undefined })).toThrow("PLATFORM_API_URL");
  });
});
