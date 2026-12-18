import { renderHook, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { useSession } from "./useSession";

const { router, me } = vi.hoisted(() => ({ router: { replace: vi.fn() }, me: vi.fn() }));

vi.mock("next/navigation", () => ({ useRouter: () => router }));
vi.mock("./api", () => ({ getMe: me }));
vi.mock("./auth", () => ({
  getCurrentUser: async () => ({ access_token: "t" }),
  getUserManager: () => ({ events: { addUserLoaded: () => () => {} } }),
}));

describe("useSession", () => {
  afterEach(() => vi.resetAllMocks());

  it("tells a brand-only account instead of sending it away", async () => {
    me.mockResolvedValue({ roles: ["BRAND_ADMIN"] });
    const { result } = renderHook(() => useSession());

    await waitFor(() => expect(router.replace).toHaveBeenCalledWith("/brand-account"));
    expect(result.current).toBeNull();
  });
});
