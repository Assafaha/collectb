import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import Landing from "./page";

vi.mock("next/navigation", () => ({ useRouter: () => ({ replace: vi.fn() }) }));
vi.mock("@/lib/auth", () => ({ getCurrentUser: async () => null, logout: vi.fn() }));

describe("Landing", () => {
  it("renders without login and links to sign-in and the brand portal", () => {
    render(<Landing />);

    expect(screen.getByRole("heading", { level: 1 })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: /sign in to collect/i })).toHaveAttribute("href", "/sign-in");
    expect(screen.getByRole("link", { name: /create account/i })).toHaveAttribute("href", "/register");
    expect(screen.getByRole("link", { name: /brand portal/i })).toHaveAttribute("href");
  });
});
