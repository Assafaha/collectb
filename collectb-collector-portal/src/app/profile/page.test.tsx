import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError, getMyCollectorProfile } from "@/lib/api";
import Profile from "./page";

const session = { accessToken: "test-token", me: { email: "ada@example.com" } };

vi.mock("next/navigation", () => ({ useRouter: () => ({ replace: vi.fn() }) }));
vi.mock("@/lib/useSession", () => ({ useSession: () => session }));
vi.mock("@/lib/api", async (original) => ({
  ...(await original<typeof import("@/lib/api")>()),
  getMyCollectorProfile: vi.fn(),
}));

describe("Profile", () => {
  beforeEach(() => {
    vi.mocked(getMyCollectorProfile).mockReset();
  });
  afterEach(cleanup);

  it("shows the collector's own profile", async () => {
    vi.mocked(getMyCollectorProfile).mockResolvedValue({
      collectorId: "c1",
      displayName: "Ada",
      accountStatus: "UNDER_REVIEW",
      kycStatus: "NOT_STARTED",
      eligibilityStatus: "ELIGIBLE",
      onboardingStatus: "COMPLETED",
      createdAt: "2026-12-01T10:00:00Z",
    });
    render(<Profile />);

    expect(await screen.findByText("Under review")).toBeInTheDocument();
    expect(screen.getByText("ada@example.com")).toBeInTheDocument();
  });

  it.each([403, 404])("says there is no collector profile on %i", async (status) => {
    vi.mocked(getMyCollectorProfile).mockRejectedValue(new ApiError(status, "no"));
    render(<Profile />);

    expect(await screen.findByText(/no collector profile/i)).toBeInTheDocument();
  });

  it("offers a retry when the API fails", async () => {
    vi.mocked(getMyCollectorProfile).mockRejectedValue(new ApiError(500, "boom"));
    render(<Profile />);

    expect(await screen.findByRole("alert")).toHaveTextContent(/could not load/i);
    expect(screen.getByRole("link", { name: "Retry" })).toHaveAttribute("href", "/profile");
  });
});
