import { act, cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { getOpenedPacks, getSealedPacks, openPack } from "@/lib/shop";
import MyPacks from "./page";

const session = { accessToken: "test-token", me: { displayName: "Omri" } };

const router = vi.hoisted(() => ({ replace: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => router }));
vi.mock("@/lib/useSession", () => ({ useSession: () => session, leaveIfSignedOut: vi.fn() }));
vi.mock("@/lib/auth", () => ({ getCurrentUser: async () => ({ access_token: "test-token" }), logout: vi.fn() }));
vi.mock("@/lib/shop", () => ({ getSealedPacks: vi.fn(), getOpenedPacks: vi.fn(), openPack: vi.fn() }));

const sealed = {
  packId: "p1",
  name: "Origins booster",
  cardCount: 2,
  openable: true,
  acquiredAt: "2026-12-14T10:00:00Z",
  transferConfirming: false,
};

const card = (position: number, templateName: string) => ({
  position,
  adcId: `a${position}`,
  templateId: `t${position}`,
  templateName,
  rarity: "Rare",
  editionSize: 100,
  serial: 7,
});

describe("My packs", () => {
  beforeEach(() => {
    vi.mocked(getSealedPacks).mockResolvedValue([sealed]);
    vi.mocked(getOpenedPacks).mockResolvedValue([]);
  });
  afterEach(() => {
    cleanup();
    vi.resetAllMocks();
  });

  it("opens a sealed pack and turns its cards one by one", async () => {
    vi.mocked(openPack).mockResolvedValue([card(1, "Pikachu"), card(2, "Gyarados")]);
    render(<MyPacks />);

    fireEvent.click(await screen.findByRole("button", { name: "Open Origins booster" }));
    fireEvent.click(await screen.findByRole("button", { name: "Card 1" }));

    expect(screen.getByRole("group", { name: "Pikachu" })).toHaveFocus();
    expect(screen.queryByText("Gyarados")).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Reveal all" }));
    expect(screen.getByText("Gyarados")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "View in My collection" })).toHaveAttribute("href", "/profile");
  });

  it("keeps a pack that is still being confirmed closed", async () => {
    vi.mocked(getSealedPacks).mockResolvedValue([{ ...sealed, openable: false }]);
    render(<MyPacks />);

    expect(await screen.findByRole("button", { name: "Open Origins booster" })).toBeDisabled();
    expect(screen.getByText(/Being confirmed/)).toBeInTheDocument();
  });

  it("asks again while a pack is being confirmed, and no longer once it is", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    vi.mocked(getSealedPacks).mockResolvedValueOnce([{ ...sealed, openable: false }]).mockResolvedValue([sealed]);
    render(<MyPacks />);
    expect(await screen.findByRole("button", { name: "Open Origins booster" })).toBeDisabled();

    await act(() => vi.advanceTimersByTimeAsync(5000));
    expect(screen.getByRole("button", { name: "Open Origins booster" })).toBeEnabled();
    await act(() => vi.advanceTimersByTimeAsync(20000));
    expect(getSealedPacks).toHaveBeenCalledTimes(2);
    vi.useRealTimers();
  });

  it("shows an opened pack's cards face up", async () => {
    vi.mocked(getSealedPacks).mockResolvedValue([]);
    vi.mocked(getOpenedPacks).mockResolvedValue([
      { packId: "p2", name: "Old booster", cardCount: 1, openedAt: "2026-12-13T10:00:00Z" },
    ]);
    vi.mocked(openPack).mockResolvedValue([card(1, "Pikachu")]);
    render(<MyPacks />);

    fireEvent.click(await screen.findByRole("button", { name: "View cards of Old booster" }));

    expect(await screen.findByText("Pikachu")).toBeInTheDocument();
    // the trail names the pack and leads back to the list
    const trail = screen.getByRole("navigation", { name: "Breadcrumb" });
    expect(trail).toHaveTextContent("Old booster");
    expect(within(trail).getByRole("link", { name: "Profile" })).toHaveAttribute("href", "/profile");
    fireEvent.click(within(trail).getByRole("button", { name: "My packs" }));
    expect(screen.getByRole("button", { name: "View cards of Old booster" })).toBeInTheDocument();
  });
});
