import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "@/lib/api";
import { answerGift, getGifts, type Gift } from "@/lib/gifts";
import {
  answerBid,
  chooseAnswer,
  dismissBid,
  getMarket,
  getProceeds,
  withdrawProceeds,
  type Bid,
  type IncomingBid,
  type Market,
  type OwnAnswer,
  type Trade,
} from "@/lib/market";
import OffersPage from "./page";

const session = { accessToken: "test-token" };
const router = vi.hoisted(() => ({ replace: vi.fn(), push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => router }));
vi.mock("@/lib/useSession", () => ({ useSession: () => session, leaveIfSignedOut: vi.fn() }));
vi.mock("@/lib/auth", () => ({ getCurrentUser: async () => null, logout: vi.fn() }));
vi.mock("@/lib/gifts", async (original) => ({
  ...(await original<typeof import("@/lib/gifts")>()),
  getGifts: vi.fn(),
  answerGift: vi.fn(),
}));

vi.mock("@/lib/market", async (original) => ({
  ...(await original<typeof import("@/lib/market")>()),
  getMarket: vi.fn(),
  getProceeds: vi.fn(),
  answerBid: vi.fn(),
  chooseAnswer: vi.fn(),
  dismissBid: vi.fn(),
  withdrawProceeds: vi.fn(),
}));

const incoming: Gift = {
  giftId: "g1",
  direction: "INCOMING",
  status: "OFFERED",
  templateId: "t1",
  templateName: "Pikachu",
  rarity: "Rare",
  editionSize: 100,
  serial: 7,
  createdAt: "2026-12-27T10:00:00Z",
  expiresAt: "2027-01-03T10:00:00Z",
  endedAt: null,
};

describe("Offers", () => {
  beforeEach(() => vi.mocked(getGifts).mockResolvedValue([incoming]));
  afterEach(() => {
    cleanup();
    vi.resetAllMocks();
  });

  it("accepts an offered card", async () => {
    vi.mocked(answerGift).mockResolvedValue({ ...incoming, status: "ACCEPTED" });
    render(<OffersPage />);
    const accept = await screen.findByRole("button", { name: "Accept Pikachu" });
    vi.mocked(getGifts).mockResolvedValue([{ ...incoming, status: "ACCEPTED", endedAt: "2026-12-27T11:00:00Z" }]);

    fireEvent.click(accept);

    expect(await screen.findByText("The card is yours. It is in My collection.")).toBeInTheDocument();
    expect(answerGift).toHaveBeenCalledWith("test-token", "g1", "accept");
    expect(await screen.findByText(/You accepted it/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Accept Pikachu" })).not.toBeInTheDocument();
  });

  it("lets the sender only cancel, and says why an answer was refused", async () => {
    vi.mocked(getGifts).mockResolvedValue([{ ...incoming, direction: "OUTGOING" }]);
    vi.mocked(answerGift).mockRejectedValue(new ApiError(409, "This offer is no longer open."));
    render(<OffersPage />);

    fireEvent.click(await screen.findByRole("button", { name: "Cancel the offer of Pikachu" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("This offer is no longer open.");
    expect(screen.queryByRole("button", { name: /Accept/ })).not.toBeInTheDocument();
  });

  describe("bids", () => {
    const card = { templateId: "t2", name: "Emberfox", rarity: "Epic", editionSize: 500 };
    const when = { createdAt: "2026-12-27T10:00:00Z", expiresAt: "2027-01-03T10:00:00Z", endedAt: null };
    const asked: IncomingBid = {
      bidId: "b1",
      card,
      priceMinor: 2400,
      currency: "USD",
      expiresAt: when.expiresAt,
      cards: [
        { adcId: "a318", serial: 318 },
        { adcId: "a12", serial: 12 },
      ],
    };
    const mine: Bid = {
      ...when,
      bidId: "b2",
      card,
      priceMinor: 2000,
      currency: "USD",
      status: "OPEN",
      tradeId: null,
      answers: [{ answerId: "n1", serial: 45, priceMinor: 3000, status: "OFFERED" }],
    };
    const market = (bids: Bid[], inbox: IncomingBid[], answers: OwnAnswer[] = []): Market => ({
      bids,
      inbox: { bids: inbox, answers, chargeBps: 260, chargeFixedMinor: 10 },
    });
    beforeEach(() => {
      vi.mocked(getGifts).mockResolvedValue([]);
      vi.mocked(getProceeds).mockResolvedValue({ availableMinor: 0, heldMinor: 0, currency: "USD", payouts: [] });
    });

    it("shows the seller what they receive before they offer a card", async () => {
      vi.mocked(getMarket).mockResolvedValue(market([], [asked]));
      vi.mocked(answerBid).mockResolvedValue({} as OwnAnswer);
      render(<OffersPage />);

      expect(await screen.findByText("$23.28")).toBeInTheDocument();
      fireEvent.change(screen.getByLabelText("Which one would you sell?"), { target: { value: "a12" } });
      fireEvent.click(screen.getByRole("button", { name: "Ask for more" }));
      const price = screen.getByLabelText("Your price in US dollars");
      fireEvent.change(price, { target: { value: "20" } });
      fireEvent.click(screen.getByRole("button", { name: "Offer your card" }));
      expect(screen.getByRole("alert")).toHaveTextContent("$24.00 or more");
      expect(answerBid).not.toHaveBeenCalled();
      fireEvent.change(price, { target: { value: "30" } });
      expect(screen.getByText("$29.12")).toBeInTheDocument();
      fireEvent.click(screen.getByRole("button", { name: "Offer no. 12 for $30.00" }));

      await vi.waitFor(() => expect(screen.getByText(/it is sold once they have paid/)).toHaveFocus());
      expect(answerBid).toHaveBeenCalledWith("test-token", "b1", "a12", 3000, 2912);
    });

    it("hides a bid the owner does not want", async () => {
      vi.mocked(getMarket).mockResolvedValue(market([], [asked]));
      render(<OffersPage />);
      fireEvent.click(await screen.findByRole("button", { name: "Not interested in the bid for Emberfox" }));
      expect(dismissBid).not.toHaveBeenCalled();
      fireEvent.click(screen.getByRole("button", { name: "Hide" }));
      expect(await screen.findByText(/The buyer is not told/)).toBeInTheDocument();
      expect(dismissBid).toHaveBeenCalledWith("test-token", "b1");
    });

    it("takes the buyer of a chosen card to the payment", async () => {
      vi.mocked(getMarket).mockResolvedValue(market([mine], []));
      vi.mocked(chooseAnswer).mockResolvedValue({ tradeId: "x1" } as Trade);
      render(<OffersPage />);
      fireEvent.click(await screen.findByRole("button", { name: "Buy no. 45 for $30.00" }));
      await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/checkout/card?trade=x1"));
      expect(chooseAnswer).toHaveBeenCalledWith("test-token", "b2", "n1");
    });

    it("lets the seller withdraw what they earned", async () => {
      vi.mocked(getMarket).mockResolvedValue(market([], []));
      vi.mocked(getProceeds).mockResolvedValue({ availableMinor: 2328, heldMinor: 0, currency: "USD", payouts: [] });
      render(<OffersPage />);
      fireEvent.click(await screen.findByRole("button", { name: "Withdraw $23.28" }));
      expect(await screen.findByText(/\$23\.28 is on its way/)).toBeInTheDocument();
      expect(withdrawProceeds).toHaveBeenCalledTimes(1);
    });

    it("still shows the gifts when the bids cannot be read", async () => {
      vi.mocked(getGifts).mockResolvedValue([incoming]);
      vi.mocked(getMarket).mockRejectedValue(new Error("offline"));
      render(<OffersPage />);
      expect(await screen.findByRole("alert")).toHaveTextContent("Could not load your bids.");
      expect(screen.getByRole("button", { name: "Accept Pikachu" })).toBeInTheDocument();
    });
  });

  it("explains how to send and receive when there is nothing yet", async () => {
    vi.mocked(getGifts).mockResolvedValue([]);
    render(<OffersPage />);

    expect(await screen.findByText("No offers waiting")).toBeInTheDocument();
  });
});
