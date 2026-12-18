import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { AppShell } from "./AppShell";

const { replace, logout, user } = vi.hoisted(() => ({ replace: vi.fn(), logout: vi.fn(), user: vi.fn() }));

vi.mock("next/navigation", () => ({ useRouter: () => ({ replace }) }));
vi.mock("@/lib/auth", () => ({ logout, getCurrentUser: user }));

const links = (name: string) =>
  within(screen.getByRole("navigation", { name })).getAllByRole("link").map((link) => link.textContent);

describe("AppShell", () => {
  beforeEach(() => user.mockResolvedValue({ access_token: "t" }));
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
    expect(links("Profile")).toEqual(["My collection", "My packs", "Account"]);
    expect(screen.getByRole("link", { name: "Profile" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "My packs" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "My collection" })).not.toHaveAttribute("aria-current");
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
