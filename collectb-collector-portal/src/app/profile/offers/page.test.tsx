import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "@/lib/api";
import { answerGift, getGifts, type Gift } from "@/lib/gifts";
import OffersPage from "./page";

const session = { accessToken: "test-token" };
const router = vi.hoisted(() => ({ replace: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => router }));
vi.mock("@/lib/useSession", () => ({ useSession: () => session, leaveIfSignedOut: vi.fn() }));
vi.mock("@/lib/auth", () => ({ getCurrentUser: async () => null, logout: vi.fn() }));
vi.mock("@/lib/gifts", async (original) => ({
  ...(await original<typeof import("@/lib/gifts")>()),
  getGifts: vi.fn(),
  answerGift: vi.fn(),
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

  it("explains how to send and receive when there is nothing yet", async () => {
    vi.mocked(getGifts).mockResolvedValue([]);
    render(<OffersPage />);

    expect(await screen.findByText("No offers waiting")).toBeInTheDocument();
  });
});
