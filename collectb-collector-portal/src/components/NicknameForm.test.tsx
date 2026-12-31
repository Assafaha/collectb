import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { CollectorProfile } from "@/lib/api";
import { NicknameForm } from "./NicknameForm";

const profile: CollectorProfile = {
  collectorId: "c1",
  displayName: "Ada Lovelace",
  accountStatus: "ACTIVE",
  kycStatus: "NOT_STARTED",
  eligibilityStatus: "ELIGIBLE",
  onboardingStatus: "NOT_STARTED",
  createdAt: "2026-12-01T00:00:00Z",
};

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe("NicknameForm", () => {
  it("starts empty instead of offering the real name, and saves the choice", async () => {
    const saved = { ...profile, nickname: "card_fan" };
    const fetchMock = vi.fn().mockResolvedValue(new Response(JSON.stringify(saved), { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    const onSaved = vi.fn();
    render(<NicknameForm profile={profile} accessToken="t" onSaved={onSaved} />);

    const input = screen.getByRole("textbox", { name: "Nickname" });
    expect((input as HTMLInputElement).value).toBe("");
    fireEvent.change(input, { target: { value: "card_fan" } });
    fireEvent.click(screen.getByRole("button", { name: "Save nickname" }));

    expect(await screen.findByText("Nickname saved.")).toBeTruthy();
    expect(onSaved).toHaveBeenCalledWith(saved);
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({ nickname: "card_fan" });
  });

  it("shows the reason when the name is refused", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response("That nickname is not available", { status: 409 })));
    render(<NicknameForm profile={profile} accessToken="t" onSaved={vi.fn()} />);
    fireEvent.change(screen.getByRole("textbox", { name: "Nickname" }), { target: { value: "taken" } });
    fireEvent.click(screen.getByRole("button", { name: "Save nickname" }));
    expect((await screen.findByRole("alert")).textContent).toBe("That nickname is not available");
  });

  it("is locked until it may be changed again", () => {
    render(
      <NicknameForm
        profile={{ ...profile, nickname: "card_fan", nicknameChangeableFrom: "2999-01-01T00:00:00Z" }}
        accessToken="t"
        onSaved={vi.fn()}
      />,
    );
    expect((screen.getByRole("textbox", { name: "Nickname" }) as HTMLInputElement).disabled).toBe(true);
    expect(screen.queryByRole("button", { name: "Save nickname" })).toBeNull();
  });
});
