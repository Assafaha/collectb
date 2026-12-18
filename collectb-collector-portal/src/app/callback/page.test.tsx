import { cleanup, render, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { rememberPacksPage } from "@/lib/returnTo";
import Callback from "./page";

const { router, me } = vi.hoisted(() => ({ router: { replace: vi.fn() }, me: vi.fn() }));

vi.mock("next/navigation", () => ({ useRouter: () => router }));
vi.mock("@/lib/api", () => ({ getMe: me }));
vi.mock("@/lib/auth", () => ({
  getUserManager: () => ({ signinRedirectCallback: async () => ({ access_token: "t" }) }),
}));

describe("Callback", () => {
  afterEach(() => {
    cleanup();
    vi.resetAllMocks();
    sessionStorage.clear();
  });

  it.each([
    [["COLLECTOR"], 2, "/packs?page=2"],
    [["COLLECTOR"], 0, "/profile"],
    [["BRAND_ADMIN"], 2, "/brand-account"],
  ])("routes %j with remembered page %i to %s", async (roles, page, target) => {
    if (page) rememberPacksPage(page);
    me.mockResolvedValue({ roles });
    render(<Callback />);

    await waitFor(() => expect(router.replace).toHaveBeenCalledWith(target));
  });
});
