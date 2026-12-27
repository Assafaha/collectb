import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "@/lib/api";
import { cancelTrade, getTrade, payTrade, type Trade } from "@/lib/market";
import CardCheckoutPage from "./page";

const session = { accessToken: "test-token" };
const router = vi.hoisted(() => ({ replace: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => router, useSearchParams: () => new URLSearchParams("trade=x1") }));
vi.mock("@/lib/useSession", () => ({ useSession: () => session, leaveIfSignedOut: vi.fn() }));
vi.mock("@/lib/auth", () => ({ getCurrentUser: async () => null, logout: vi.fn() }));
vi.mock("@/lib/market", async (original) => ({
  ...(await original<typeof import("@/lib/market")>()),
  getTrade: vi.fn(),
  payTrade: vi.fn(),
  cancelTrade: vi.fn(),
}));

const reserved: Trade = {
  tradeId: "x1",
  bidId: "b1",
  card: { templateId: "t1", name: "Emberfox", rarity: "Epic", editionSize: 500 },
  serial: 318,
  priceMinor: 2400,
  currency: "USD",
  status: "RESERVED",
  expiresAt: new Date(Date.now() + 10 * 60_000).toISOString(),
};

describe("Card checkout", () => {
  beforeEach(() => vi.mocked(getTrade).mockResolvedValue(reserved));
  afterEach(() => {
    cleanup();
    vi.useRealTimers();
    vi.resetAllMocks();
  });

  it("pays for the exact card and follows it until it is theirs", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    vi.mocked(payTrade).mockResolvedValue({ ...reserved, status: "PAYMENT_PENDING" });
    render(<CardCheckoutPage />);
    expect(await screen.findByText(/No\. 318 of 500/)).toBeInTheDocument();
    expect(screen.getByRole("timer")).toBeInTheDocument();
    vi.mocked(getTrade).mockResolvedValue({ ...reserved, status: "COMPLETED" });

    fireEvent.click(screen.getByRole("button", { name: "Pay $24.00" }));
    expect(await screen.findByText("Confirming your payment…")).toBeInTheDocument();
    await vi.advanceTimersByTimeAsync(2500);
    expect(await screen.findByRole("link", { name: "Go to My collection" })).toBeInTheDocument();
    expect(payTrade).toHaveBeenCalledWith("test-token", "x1");
  });

  it("says what happened to the money when there is no sale", async () => {
    vi.mocked(cancelTrade).mockResolvedValue({ ...reserved, status: "CANCELLED" });
    render(<CardCheckoutPage />);
    fireEvent.click(await screen.findByRole("button", { name: "Don't buy this card" }));
    expect(await screen.findByText(/You were not charged/)).toBeInTheDocument();
    cleanup();

    vi.mocked(getTrade).mockResolvedValue({ ...reserved, status: "REFUNDED" });
    render(<CardCheckoutPage />);
    expect(await screen.findByText(/Your money was returned/)).toBeInTheDocument();
  });

  it("does not find someone else's purchase", async () => {
    vi.mocked(getTrade).mockRejectedValue(new ApiError(404, "Not found"));
    render(<CardCheckoutPage />);
    expect(await screen.findByText("That purchase was not found.")).toBeInTheDocument();
  });
});
