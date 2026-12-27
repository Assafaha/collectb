import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { getBlocks, unblock } from "@/lib/chat";
import { BlockedPeople } from "./BlockedPeople";

vi.mock("@/lib/chat", () => ({ getBlocks: vi.fn(), unblock: vi.fn() }));
afterEach(cleanup);

it("lists who is blocked and lifts a block", async () => {
  vi.mocked(getBlocks).mockResolvedValue([
    { blockId: "1", nickname: "ada" },
    { blockId: "2", nickname: null },
  ]);
  vi.mocked(unblock).mockRejectedValueOnce(new Error("network")).mockResolvedValue();
  render(<BlockedPeople accessToken="t" />);

  const button = await screen.findByRole("button", { name: "Unblock ada" });
  fireEvent.click(button);
  expect(await screen.findByRole("alert")).toHaveTextContent("Could not unblock");
  fireEvent.click(button);
  await vi.waitFor(() => expect(button).not.toBeInTheDocument());
  expect(unblock).toHaveBeenCalledWith("t", "1");
  fireEvent.click(screen.getByRole("button", { name: "Unblock former collector" }));
  expect(await screen.findByText("You have not blocked anybody.")).toBeInTheDocument();
});
