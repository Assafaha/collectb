import { beforeEach, describe, expect, it, vi } from "vitest";

const manager = vi.hoisted(() => ({
  getUser: vi.fn(),
  signinSilent: vi.fn(),
  removeUser: vi.fn(),
}));

vi.mock("oidc-client-ts", () => ({
  UserManager: vi.fn(function () {
    return manager;
  }),
  WebStorageStateStore: vi.fn(),
}));

import { getCurrentUser } from "./auth";

describe("getCurrentUser", () => {
  beforeEach(() => {
    vi.resetAllMocks();
  });

  it("returns a valid user without renewing", async () => {
    manager.getUser.mockResolvedValue({ expired: false, access_token: "current" });

    await expect(getCurrentUser()).resolves.toMatchObject({ access_token: "current" });
    expect(manager.signinSilent).not.toHaveBeenCalled();
  });

  it("renews silently when the token has expired", async () => {
    manager.getUser.mockResolvedValue({ expired: true, access_token: "old" });
    manager.signinSilent.mockResolvedValue({ expired: false, access_token: "new" });

    await expect(getCurrentUser()).resolves.toMatchObject({ access_token: "new" });
  });

  it("signs the user out locally when renewal is refused", async () => {
    manager.getUser.mockResolvedValue({ expired: true, access_token: "old" });
    manager.signinSilent.mockRejectedValue(new Error("login_required"));

    await expect(getCurrentUser()).resolves.toBeNull();
    expect(manager.removeUser).toHaveBeenCalled();
  });

  it("does not try to renew for a visitor who never signed in", async () => {
    manager.getUser.mockResolvedValue(null);

    await expect(getCurrentUser()).resolves.toBeNull();
    expect(manager.signinSilent).not.toHaveBeenCalled();
  });
});
