import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "@/lib/api";
import { getMyBids, isBiddingOpen, placeBid, type Bid } from "@/lib/market";
import { BidForm } from "./BidForm";

const user = vi.hoisted(() => vi.fn());
vi.mock("@/lib/auth", () => ({ getCurrentUser: user }));
vi.mock("@/lib/market", async (original) => ({
  ...(await original<typeof import("@/lib/market")>()),
  getMyBids: vi.fn(),
  isBiddingOpen: vi.fn(),
  placeBid: vi.fn(),
}));

const bid: Bid = {
  bidId: "b1",
  card: { templateId: "t1", name: "Emberfox", rarity: "Epic", editionSize: 500 },
  priceMinor: 2400,
  currency: "USD",
  status: "OPEN",
  tradeId: null,
  createdAt: "2026-12-27T10:00:00Z",
  expiresAt: "2027-01-10T10:00:00Z",
  endedAt: null,
  answers: [],
};

describe("BidForm", () => {
  beforeEach(() => {
    user.mockResolvedValue({ access_token: "t" });
    vi.mocked(getMyBids).mockResolvedValue([]);
  });
  afterEach(() => {
    cleanup();
    vi.resetAllMocks();
  });

  async function enter(price: string) {
    fireEvent.change(await screen.findByLabelText(/^Your price in US dollars/), { target: { value: price } });
    fireEvent.click(screen.getByRole("button", { name: "Place bid" }));
  }

  it("places a bid, and tries again with the same key", async () => {
    vi.mocked(placeBid).mockRejectedValueOnce(new Error("offline")).mockResolvedValue(bid);
    render(<BidForm templateId="t1" />);
    fireEvent.change(await screen.findByLabelText("Keep it open for"), { target: { value: "14" } });
    await enter("24");
    expect(await screen.findByRole("alert")).toHaveTextContent("Could not place the bid. Try again.");
    await enter("24.00");

    await waitFor(() => expect(screen.getByText(/Your bid of \$24\.00 is open until/)).toHaveFocus());
    const [first, second] = vi.mocked(placeBid).mock.calls;
    expect(first.slice(0, 4)).toEqual(["t", "t1", 2400, 14]);
    expect(second[4]).toBe(first[4]);
    expect(screen.getByRole("link", { name: "See it in Offers" })).toHaveAttribute("href", "/profile/offers");
  });

  it("explains a price it cannot take, and why the server refused", async () => {
    vi.mocked(placeBid).mockRejectedValue(new ApiError(403, "Only adults can buy and sell cards."));
    render(<BidForm templateId="t1" />);
    await enter("0.50");
    expect(await screen.findByRole("alert")).toHaveTextContent("Enter a price between $1 and $10,000.");
    expect(placeBid).not.toHaveBeenCalled();
    await enter("5");
    expect(await screen.findByText("Only adults can buy and sell cards.")).toBeInTheDocument();
  });

  it("says so when the bids cannot be read", async () => {
    vi.mocked(getMyBids).mockRejectedValue(new Error("offline"));
    render(<BidForm templateId="t1" />);
    expect(await screen.findByRole("alert")).toHaveTextContent("Could not load your bids.");
  });

  it("asks a visitor to sign in, and shows nothing where bidding is off", async () => {
    user.mockResolvedValue(null);
    vi.mocked(isBiddingOpen).mockResolvedValue(true);
    const { unmount } = render(<BidForm templateId="t1" />);
    expect(await screen.findByRole("link", { name: "sign in" })).toBeInTheDocument();
    unmount();

    vi.mocked(isBiddingOpen).mockResolvedValue(false);
    const visitor = render(<BidForm templateId="t1" />);
    await vi.waitFor(() => expect(isBiddingOpen).toHaveBeenCalledTimes(2));
    expect(visitor.container).toBeEmptyDOMElement();
    visitor.unmount();

    user.mockResolvedValue({ access_token: "t" });
    vi.mocked(getMyBids).mockResolvedValue(undefined);
    const { container } = render(<BidForm templateId="t1" />);
    await vi.waitFor(() => expect(getMyBids).toHaveBeenCalled());
    expect(container).toBeEmptyDOMElement();
  });
});
