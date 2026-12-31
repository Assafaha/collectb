import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { renderToStaticMarkup } from "react-dom/server";
import { afterEach, describe, expect, it, vi } from "vitest";
import Register from "./page";

const { push, logout } = vi.hoisted(() => ({ push: vi.fn(), logout: vi.fn(async () => {}) }));
vi.mock("next/navigation", () => ({ useRouter: () => ({ push }) }));
vi.mock("@/lib/auth", () => ({ logout, getCurrentUser: async () => null }));

function fillAndSubmit() {
  fireEvent.change(screen.getByLabelText(/name/i), { target: { value: " Ada " } });
  fireEvent.change(screen.getByLabelText(/email/i), { target: { value: "ada@example.com" } });
  fireEvent.change(screen.getByLabelText(/password/i), { target: { value: "x".repeat(12) } });
  fireEvent.click(screen.getByRole("button", { name: /create account/i }));
}

describe("Register", () => {
  afterEach(() => {
    cleanup();
    vi.unstubAllGlobals();
  });

  it("creates the account and offers the PKCE sign-in", async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response("{}", { status: 201 }));
    vi.stubGlobal("fetch", fetchMock);
    render(<Register />);

    fillAndSubmit();

    expect(await screen.findByRole("heading", { name: /account created/i })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /sign in/i }));
    await waitFor(() => expect(push).toHaveBeenCalledWith("/sign-in"));
    expect(logout).toHaveBeenCalled();
    const [path, init] = fetchMock.mock.calls[0];
    expect(path).toBe("/api/v1/auth/register");
    expect(JSON.parse(init.body)).toMatchObject({ displayName: "Ada", email: "ada@example.com" });
  });

  it("shows the API's reason when the request is rejected", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response("email is taken", { status: 400 })));
    render(<Register />);

    fillAndSubmit();

    expect(await screen.findByRole("alert")).toHaveTextContent("email is taken");
  });

  it("says when there were too many registrations", async () => {
    const reason = "Too many registrations from your network. Please try again in an hour.";
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response(reason, { status: 429 })));
    render(<Register />);

    fillAndSubmit();

    expect(await screen.findByRole("alert")).toHaveTextContent(reason);
  });

  it("does not show server error bodies", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response("stack trace", { status: 500 })));
    render(<Register />);

    fillAndSubmit();

    expect(await screen.findByRole("alert")).toHaveTextContent(/could not create the account/i);
  });
});

describe("Register before hydration", () => {
  it("cannot be submitted natively with the password in the URL", () => {
    const html = renderToStaticMarkup(<Register />);

    expect(html).toContain('method="post"');
    expect(html).toMatch(/<button[^>]*type="submit"[^>]*disabled=""/);
  });
});
