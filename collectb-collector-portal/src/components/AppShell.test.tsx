import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { AppShell } from "./AppShell";

const { replace, logout } = vi.hoisted(() => ({ replace: vi.fn(), logout: vi.fn() }));

vi.mock("next/navigation", () => ({ useRouter: () => ({ replace }) }));
vi.mock("@/lib/auth", () => ({ logout }));

describe("AppShell", () => {
  afterEach(cleanup);

  it("marks the current page in the navigation", () => {
    render(<AppShell current="profile">content</AppShell>);

    expect(screen.getByRole("link", { name: "Profile" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "Collection" })).not.toHaveAttribute("aria-current");
  });

  it("signs out and returns to the landing page", async () => {
    render(<AppShell current="collection">content</AppShell>);

    fireEvent.click(screen.getByRole("button", { name: "Sign out" }));

    await waitFor(() => expect(replace).toHaveBeenCalledWith("/"));
    expect(logout).toHaveBeenCalled();
  });
});
