import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { getGifts, OFFERS_CHANGED, type Gift } from "@/lib/gifts";
import { getMarket, type Bid, type Market } from "@/lib/market";
import { AppShell } from "./AppShell";

const { replace, logout, user } = vi.hoisted(() => ({ replace: vi.fn(), logout: vi.fn(), user: vi.fn() }));

vi.mock("next/navigation", () => ({ useRouter: () => ({ replace }) }));
vi.mock("@/lib/auth", () => ({ logout, getCurrentUser: user }));
vi.mock("@/lib/gifts", async (original) => ({ ...(await original<typeof import("@/lib/gifts")>()), getGifts: vi.fn() }));

vi.mock("@/lib/market", async (original) => ({ ...(await original<typeof import("@/lib/market")>()), getMarket: vi.fn() }));

const links = (name: string) =>
  within(screen.getByRole("navigation", { name })).getAllByRole("link").map((link) => link.textContent);

describe("AppShell", () => {
  beforeEach(() => {
    user.mockResolvedValue({ access_token: "t" });
    vi.mocked(getGifts).mockResolvedValue([]);
    vi.mocked(getMarket).mockResolvedValue(undefined);
  });
  afterEach(() => {
    cleanup();
    vi.resetAllMocks();
  });

  it("separates the public pages from the collector's own, and marks where you are", () => {
    render(
      <AppShell current="profile" section="packs">
        content
      </AppShell>,
    );

    expect(links("Main")).toEqual(["Packs on sale", "Collections", "Profile"]);
    expect(links("Profile")).toEqual(["My collection", "My packs", "Offers", "Account"]);
    expect(screen.getByRole("link", { name: "Profile" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "My packs" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "My collection" })).not.toHaveAttribute("aria-current");
  });

  it("counts the offers that wait for an answer, and counts again when one is answered", async () => {
    const offer = { direction: "INCOMING", status: "OFFERED" } as Gift;
    vi.mocked(getGifts).mockResolvedValue([offer, { ...offer, direction: "OUTGOING" }, { ...offer, status: "DECLINED" }]);
    render(<AppShell current="profile" section="offers">content</AppShell>);

    expect(await screen.findByRole("link", { name: /^Offers\s*1\s*waiting$/ })).toBeInTheDocument();
    vi.mocked(getGifts).mockResolvedValue([]);
    window.dispatchEvent(new Event(OFFERS_CHANGED));
    expect(await screen.findByRole("link", { name: "Offers" })).toBeInTheDocument();
  });

  it("adds bids to answer, answers to choose from and a card to pay for", async () => {
    const bid = (status: Bid["status"], answers: number) => ({ status, answers: Array(answers).fill({}) }) as Bid;
    vi.mocked(getMarket).mockResolvedValue({
      bids: [bid("OPEN", 0), bid("OPEN", 2), bid("CONFIRMED", 1), bid("COMPLETED", 1)],
      inbox: { bids: [{}], answers: [] } as unknown as Market["inbox"],
    });
    render(<AppShell current="profile" section="offers">content</AppShell>);

    expect(await screen.findByRole("link", { name: /^Offers\s*3\s*waiting$/ })).toBeInTheDocument();
  });

  it("offers a visitor sign-in in place of Profile", async () => {
    user.mockResolvedValue(null);
    render(<AppShell current="packs">content</AppShell>);

    expect(await screen.findByRole("link", { name: "Sign in" })).toHaveAttribute("href", "/sign-in");
    expect(screen.queryByRole("button", { name: "Sign out" })).not.toBeInTheDocument();
  });

  it("signs out and returns to the landing page", async () => {
    render(<AppShell current="profile">content</AppShell>);

    fireEvent.click(await screen.findByRole("button", { name: "Sign out" }));

    await waitFor(() => expect(replace).toHaveBeenCalledWith("/"));
    expect(logout).toHaveBeenCalled();
  });
});
