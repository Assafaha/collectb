import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError, getMyCollectorProfile, saveMyDetails } from "@/lib/api";
import { rememberPacksPage } from "@/lib/returnTo";
import Profile from "./page";

const session = { accessToken: "test-token", me: { email: "ada@example.com" } };

vi.mock("next/navigation", () => ({ useRouter: () => ({ replace: vi.fn() }) }));
vi.mock("@/lib/auth", () => ({ getCurrentUser: async () => ({}), logout: vi.fn() }));
vi.mock("@/lib/useSession", () => ({ useSession: () => session }));
vi.mock("@/lib/api", async (original) => ({
  ...(await original<typeof import("@/lib/api")>()),
  getMyCollectorProfile: vi.fn(),
  saveMyDetails: vi.fn(),
}));

const profile = {
  collectorId: "c1",
  displayName: "Ada",
  accountStatus: "ACTIVE",
  kycStatus: "NOT_STARTED",
  eligibilityStatus: "ELIGIBLE",
  onboardingStatus: "COMPLETED",
  createdAt: "2026-12-01T10:00:00Z",
};

describe("Profile", () => {
  beforeEach(() => {
    vi.mocked(getMyCollectorProfile).mockReset();
    vi.mocked(saveMyDetails).mockReset();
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

    expect(await screen.findByText("Your account is under review. Buying may not be possible until it is done.")).toBeInTheDocument();
    expect(screen.getByText("ada@example.com")).toBeInTheDocument();
  });

  it("says what is missing before a pack can be bought", async () => {
    vi.mocked(getMyCollectorProfile).mockResolvedValue(profile);
    render(<Profile />);

    expect(await screen.findByText("Add your birth date and country to buy packs.")).toBeInTheDocument();
  });

  it("saves the birth date and place, then locks the birth date", async () => {
    vi.mocked(getMyCollectorProfile).mockResolvedValue(profile);
    vi.mocked(saveMyDetails).mockResolvedValue({ ...profile, birthDate: "1990-04-12", country: "US", region: "NY" });
    render(<Profile />);

    fireEvent.change(await screen.findByLabelText("Birth date"), { target: { value: "1990-04-12" } });
    fireEvent.change(screen.getByLabelText("State"), { target: { value: "NY" } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));

    expect(await screen.findByText("Saved.")).toBeInTheDocument();
    expect(saveMyDetails).toHaveBeenCalledWith("test-token", { birthDate: "1990-04-12", country: "US", region: "NY" });
    expect(screen.getByLabelText("Birth date")).toBeDisabled();
  });

  it("leads a buyer back to the packs once the details are saved", async () => {
    rememberPacksPage(2);
    vi.mocked(getMyCollectorProfile).mockResolvedValue({ ...profile, birthDate: "1990-04-12", country: "CA" });
    vi.mocked(saveMyDetails).mockResolvedValue({ ...profile, birthDate: "1990-04-12", country: "CA" });
    render(<Profile />);

    fireEvent.click(await screen.findByRole("button", { name: "Save" }));

    expect(await screen.findByRole("link", { name: "Back to the packs on sale" })).toHaveAttribute("href", "/packs?page=2");
    sessionStorage.clear();
  });

  it("does not send a confirmed birth date again and shows the API's refusal", async () => {
    vi.mocked(getMyCollectorProfile).mockResolvedValue({ ...profile, birthDate: "1990-04-12", country: "CA" });
    vi.mocked(saveMyDetails).mockRejectedValue(new ApiError(400, "The country must be a two-letter ISO country code"));
    render(<Profile />);

    fireEvent.click(await screen.findByRole("button", { name: "Save" }));

    expect(await screen.findByRole("alert")).toHaveTextContent(/two-letter/);
    await waitFor(() => expect(saveMyDetails).toHaveBeenCalledWith("test-token", { country: "CA" }));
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
    expect(screen.getByRole("link", { name: "Retry" })).toHaveAttribute("href", "/profile/account");
  });
});
