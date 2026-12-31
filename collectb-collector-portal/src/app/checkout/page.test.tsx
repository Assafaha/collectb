import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "@/lib/api";
import { keepPack } from "@/lib/packs";
import { cancelOrder, getOrder, payOrder, type Order } from "@/lib/shop";
import CheckoutPage from "./page";

const session = { accessToken: "test-token", me: { displayName: "Omri" } };

// one object, as Next's router is
const router = vi.hoisted(() => ({ replace: vi.fn() }));
const query = vi.hoisted(() => ({ value: "order=o1" }));
vi.mock("next/navigation", () => ({
  useRouter: () => router,
  useSearchParams: () => new URLSearchParams(query.value),
}));
vi.mock("@/lib/useSession", () => ({ useSession: () => session }));
vi.mock("@/lib/auth", () => ({ getCurrentUser: async () => ({ access_token: "test-token" }), logout: vi.fn() }));
vi.mock("@/lib/shop", () => ({ getOrder: vi.fn(), payOrder: vi.fn(), cancelOrder: vi.fn() }));

const held: Order = {
  orderId: "o1",
  packDefinitionId: "d1",
  name: "Origins booster",
  brandId: "b1",
  priceMinor: 499,
  currency: "USD",
  status: "HELD",
  expiresAt: new Date(Date.now() + 10 * 60_000).toISOString(),
  packId: null,
};

describe("Checkout", () => {
  beforeEach(() => {
    query.value = "order=o1";
    vi.mocked(getOrder).mockResolvedValue(held);
  });
  afterEach(() => {
    cleanup();
    vi.useRealTimers();
    vi.resetAllMocks();
  });

  it("shows the price and the time left, and follows the order until the pack is ready", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    vi.mocked(payOrder).mockResolvedValue({ ...held, status: "PAYMENT_PENDING" });
    render(<CheckoutPage />);

    expect(await screen.findByText("$4.99")).toBeInTheDocument();
    expect(screen.getByRole("timer")).toHaveTextContent(/^(10:00|9:5\d)$/);
    vi.mocked(getOrder).mockResolvedValue({ ...held, status: "FULFILLED", packId: "p1" });
    fireEvent.click(screen.getByRole("button", { name: "Pay $4.99" }));

    expect(await screen.findByText("Confirming your payment…")).toBeInTheDocument();
    await vi.advanceTimersByTimeAsync(2500);
    expect(await screen.findByRole("link", { name: "Go to my packs" })).toBeInTheDocument();
    expect(payOrder).toHaveBeenCalledWith("test-token", "o1");
  });

  it("shows what is being paid for", async () => {
    keepPack({
      packId: "d1",
      name: "Origins booster",
      brandId: "b1",
      brandName: "Acme",
      collectionId: "c1",
      collectionName: "Origins",
      priceMinor: 499,
      currency: "USD",
      cardCount: 3,
      saleEndsAt: null,
      slots: [{ cards: 3, odds: [{ rarity: "Rare", weightBp: 10000 }] }],
    });
    render(<CheckoutPage />);

    expect(await screen.findByText("3 × Rare 100%")).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Origins" })).not.toBeInTheDocument();
    expect(screen.getByText("3 cards")).toBeInTheDocument();
    sessionStorage.clear();
  });

  it("gives the hold up", async () => {
    vi.mocked(cancelOrder).mockResolvedValue({ ...held, status: "CANCELLED" });
    render(<CheckoutPage />);

    fireEvent.click(await screen.findByRole("button", { name: "Cancel" }));

    expect(await screen.findByText(/You cancelled this order/)).toBeInTheDocument();
  });

  it("shows why a payment was refused", async () => {
    vi.mocked(payOrder).mockRejectedValue(new ApiError(409, "This order cannot be paid"));
    render(<CheckoutPage />);

    fireEvent.click(await screen.findByRole("button", { name: "Pay $4.99" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("This order cannot be paid");
  });

  it("lets a payment that failed be retried or cancelled", async () => {
    vi.mocked(payOrder).mockRejectedValue(new ApiError(500, "Something went wrong. Try again."));
    vi.mocked(getOrder).mockResolvedValueOnce(held).mockResolvedValue({ ...held, status: "PAYMENT_PENDING" });
    render(<CheckoutPage />);

    fireEvent.click(await screen.findByRole("button", { name: "Pay $4.99" }));

    expect(await screen.findByRole("button", { name: "Try payment again" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cancel" })).toBeInTheDocument();
  });

  it("leads back to the page of packs that was bought from", async () => {
    query.value = "order=o1&page=3";
    vi.mocked(getOrder).mockResolvedValue({ ...held, status: "CANCELLED" });
    render(<CheckoutPage />);

    expect(await screen.findByRole("link", { name: "Back to packs" })).toHaveAttribute("href", "/packs?page=3");
    expect(within(screen.getByRole("navigation", { name: "Breadcrumb" })).getByRole("link", { name: "Packs on sale" })).toHaveAttribute("href", "/packs?page=3");
  });

  it("says when the order is not there", async () => {
    vi.mocked(getOrder).mockRejectedValue(new ApiError(404, "not found"));
    render(<CheckoutPage />);

    expect(await screen.findByText("That order was not found.")).toBeInTheDocument();
  });
});
