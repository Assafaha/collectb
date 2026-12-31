import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "@/lib/api";
import { getMyCode, renewMyCode, sendCard, type Gift } from "@/lib/gifts";
import { CollectorCode } from "./CollectorCode";
import { SendCard } from "./SendCard";

vi.mock("@/lib/gifts", () => ({ sendCard: vi.fn(), getMyCode: vi.fn(), renewMyCode: vi.fn() }));

afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});

describe("SendCard", () => {
  it("offers the card to a code, repeating the same request after a lost answer", async () => {
    const onSent = vi.fn();
    vi.mocked(sendCard).mockRejectedValueOnce(new ApiError(502, "Could not send the card. Try again.")).mockResolvedValue({ expiresAt: "2027-01-03T10:00:00Z" } as Gift);
    render(<SendCard adcId="a1" offered={false} accessToken="t" onSent={onSent} />);
    fireEvent.click(screen.getByRole("button", { name: "Send this card" }));
    fireEvent.change(screen.getByLabelText("Collector code"), { target: { value: "K7QM-2XRD-9HTB" } });

    fireEvent.click(screen.getByRole("button", { name: "Send for free" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Could not send the card. Try again.");
    fireEvent.click(screen.getByRole("button", { name: "Send for free" }));

    await waitFor(() => expect(onSent).toHaveBeenCalled());
    expect(await screen.findByRole("status")).toHaveTextContent("Offered. They have until");
    await waitFor(() => expect(screen.getByRole("status")).toHaveFocus());
    const [first, second] = vi.mocked(sendCard).mock.calls;
    expect(first.slice(0, 3)).toEqual(["t", "a1", "K7QM-2XRD-9HTB"]);
    expect(second[3]).toBe(first[3]);
  });

  it("shows the reason when the code is refused", async () => {
    vi.mocked(sendCard).mockRejectedValue(new ApiError(422, "This code cannot receive cards."));
    render(<SendCard adcId="a1" offered={false} accessToken="t" onSent={vi.fn()} />);
    fireEvent.click(screen.getByRole("button", { name: "Send this card" }));
    fireEvent.change(screen.getByLabelText("Collector code"), { target: { value: "NOPE" } });
    fireEvent.click(screen.getByRole("button", { name: "Send for free" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("This code cannot receive cards.");
  });
});

describe("CollectorCode", () => {
  it("replaces the code only after asking", async () => {
    vi.mocked(getMyCode).mockResolvedValue("AAAA-BBBB-CCCC");
    vi.mocked(renewMyCode).mockResolvedValue("DDDD-EEEE-FFFF");
    render(<CollectorCode accessToken="t" />);
    expect(await screen.findByText("AAAA-BBBB-CCCC")).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "Get a new code" }));
    expect(renewMyCode).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Replace my code" }));

    expect(await screen.findByText("DDDD-EEEE-FFFF")).toBeInTheDocument();
  });
});
