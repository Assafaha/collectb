import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { ChatMessage, RoomDetail } from "@/lib/chat";
import { ChatRoom, POLL_MS } from "./ChatRoom";

vi.mock("next/navigation", () => {
  const router = { replace: vi.fn() };
  return { useRouter: () => router };
});
vi.mock("@/lib/auth", () => ({ getCurrentUser: vi.fn(async () => null), getUserManager: vi.fn() }));

const room: RoomDetail = { brandId: "b", brandName: "Acme", open: true, refusal: null };
const message = (n: number, more: Partial<ChatMessage> = {}): ChatMessage => ({
  messageId: `m${n}`,
  position: n,
  nickname: "ada",
  formerCollector: false,
  mine: false,
  text: `text ${n}`,
  createdAt: "2026-12-27T10:00:00Z",
  deleted: false,
  ...more,
});

const calls = vi.fn();
let resized: () => void;
const answer = (status: number, body?: unknown) =>
  Promise.resolve(new Response(body === undefined ? null : JSON.stringify(body), { status }));

function show(detail: Partial<RoomDetail> = {}, items = [message(1)], more = false) {
  return render(<ChatRoom initial={{ ...room, ...detail }} history={{ items, cursor: 1, more }} accessToken="t" />);
}

const write = (text: string) => {
  fireEvent.change(screen.getByLabelText("Your message"), { target: { value: text } });
  fireEvent.click(screen.getByRole("button", { name: "Send" }));
};

describe("ChatRoom", () => {
  beforeEach(() => {
    vi.stubGlobal("fetch", (path: string, init: RequestInit) => calls(init.method, path, init.body));
    vi.stubGlobal(
      "ResizeObserver",
      class {
        constructor(changed: () => void) {
          resized = changed;
        }
        observe() {}
        disconnect() {}
      },
    );
  });
  afterEach(() => {
    cleanup();
    vi.useRealTimers();
    vi.unstubAllGlobals();
    calls.mockReset();
  });

  it("asks what changed, adds what is new and takes out what was deleted", async () => {
    vi.useFakeTimers();
    calls.mockReturnValueOnce(answer(200, { items: [message(1, { deleted: true, text: null }), message(2)], cursor: 3, more: false }));
    show();
    expect(screen.getByText("text 1")).toBeInTheDocument();

    await act(() => vi.advanceTimersByTimeAsync(POLL_MS));
    expect(calls).toHaveBeenCalledWith("GET", "/api/v1/community/rooms/b/messages?since=1", undefined);
    expect(screen.queryByText("text 1")).not.toBeInTheDocument();
    expect(screen.getByText("text 2")).toBeInTheDocument();

    calls.mockReturnValueOnce(answer(200, { items: [], cursor: 3, more: false }));
    await act(() => vi.advanceTimersByTimeAsync(POLL_MS));
    expect(calls).toHaveBeenLastCalledWith("GET", "/api/v1/community/rooms/b/messages?since=3", undefined);
  });

  it("does not ask while the tab is hidden, and asks at once when it is shown again", async () => {
    vi.useFakeTimers();
    const hidden = vi.spyOn(document, "hidden", "get").mockReturnValue(true);
    calls.mockImplementation(() => answer(200, { items: [], cursor: 1, more: false }));
    show();
    await act(() => vi.advanceTimersByTimeAsync(POLL_MS * 5));
    expect(calls).not.toHaveBeenCalled();
    hidden.mockReturnValue(false);
    await act(async () => {
      document.dispatchEvent(new Event("visibilitychange"));
    });
    expect(calls).toHaveBeenCalledTimes(1);
    hidden.mockRestore();
  });

  it("says why it stopped when the account may not read any more", async () => {
    vi.useFakeTimers();
    calls.mockImplementation(() => answer(403, { reason: "ACCOUNT_NOT_ACTIVE" }));
    show();
    await act(() => vi.advanceTimersByTimeAsync(POLL_MS * 4));
    expect(screen.getByRole("alert")).toHaveTextContent("Your account is not active");
    expect(calls).toHaveBeenCalledTimes(1);
  });

  it("keeps the text and the id when an answer was lost, so a retry is one message", async () => {
    calls.mockReturnValueOnce(Promise.reject(new TypeError("network")));
    show();
    write("hello");
    expect(await screen.findByRole("alert")).toHaveTextContent("Something went wrong");
    calls.mockReturnValueOnce(answer(201, message(2, { mine: true, text: "hello" })));
    fireEvent.click(screen.getByRole("button", { name: "Send" }));

    expect(await screen.findByText("hello", { selector: "p" })).toBeInTheDocument();
    const [first, second] = calls.mock.calls.map(([, , body]) => JSON.parse(body));
    expect(second).toEqual(first);
    expect(screen.getByLabelText("Your message")).toHaveValue("");
  });

  it("keeps what is typed while a message is being sent", async () => {
    let arrive: (answer: unknown) => void = () => {};
    calls.mockReturnValueOnce(new Promise((resolve) => (arrive = resolve)));
    show();
    write("hello");
    fireEvent.change(screen.getByLabelText("Your message"), { target: { value: "and more" } });
    arrive(await answer(201, message(2, { mine: true, text: "hello" })));
    expect(await screen.findByText("hello", { selector: "p" })).toBeInTheDocument();
    expect(screen.getByLabelText("Your message")).toHaveValue("and more");
  });

  it("does not bring back a message that was deleted while older ones were loading", async () => {
    vi.useFakeTimers();
    let arrive: (answer: unknown) => void = () => {};
    calls.mockReturnValueOnce(new Promise((resolve) => (arrive = resolve)));
    show({}, [message(5)], true);
    fireEvent.click(screen.getByRole("button", { name: "Show older messages" }));
    calls.mockReturnValueOnce(answer(200, { items: [message(1, { deleted: true, text: null })], cursor: 9, more: false }));
    await act(() => vi.advanceTimersByTimeAsync(POLL_MS));
    const page = await answer(200, { items: [message(1), message(2)], cursor: 8, more: false });
    await act(async () => arrive(page));
    expect(screen.getByText("text 2")).toBeInTheDocument();
    expect(screen.queryByText("text 1")).not.toBeInTheDocument();
  });

  it("loads what lies between when a much older message was restored", async () => {
    vi.useFakeTimers();
    show({}, [message(50)], true);
    calls.mockReturnValueOnce(answer(200, { items: [message(3)], cursor: 60, more: false }));
    await act(() => vi.advanceTimersByTimeAsync(POLL_MS));
    expect(screen.getByText("text 3")).toBeInTheDocument();
    calls.mockReturnValueOnce(answer(200, { items: [message(3), message(4)], cursor: 60, more: false }));
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Show older messages" })));
    expect(calls).toHaveBeenLastCalledWith("GET", "/api/v1/community/rooms/b/messages?before=50", undefined);
    expect(screen.getByText("text 4")).toBeInTheDocument();
  });

  it("stays at the newest message when the height changes", () => {
    show();
    const log = screen.getByRole("log");
    vi.spyOn(log, "scrollHeight", "get").mockReturnValue(900);
    resized();
    expect(log.scrollTop).toBe(900);
  });

  it("explains a refused message and keeps it", async () => {
    calls.mockReturnValueOnce(answer(400, { reason: "CONTACT_DETAILS" }));
    show();
    write("www.x.com");
    expect(await screen.findByRole("alert")).toHaveTextContent("Links, email addresses and phone numbers are not allowed");
    expect(screen.getByLabelText("Your message")).toHaveValue("www.x.com");
  });

  it("asks for the one thing that is missing", async () => {
    show({ refusal: "BIRTH_DATE_MISSING" });
    expect(screen.getByRole("link", { name: "add your birth date" })).toHaveAttribute("href", "/profile/account?room=b#details");
    cleanup();
    show({ refusal: "NICKNAME_MISSING" });
    expect(screen.getByRole("link", { name: "choose a nickname" })).toBeInTheDocument();
    cleanup();
    show({ refusal: "ROOM_READ_ONLY", open: false });
    expect(screen.getByText(/read-only/)).toBeInTheDocument();
    cleanup();
    show({ refusal: "RULES_NOT_ACCEPTED" });
    calls.mockReturnValueOnce(answer(204)).mockReturnValueOnce(answer(200, room));
    fireEvent.click(screen.getByRole("button", { name: "Accept and join in" }));
    expect(await screen.findByLabelText("Your message")).toBeInTheDocument();
  });

  it("lets people delete only their own messages, after asking", async () => {
    const confirm = vi.spyOn(window, "confirm").mockReturnValueOnce(false).mockReturnValueOnce(true);
    calls.mockReturnValueOnce(answer(204));
    show({}, [message(1), message(2, { mine: true })]);
    const button = screen.getByRole("button", { name: /^Delete/ });
    fireEvent.click(button);
    expect(calls).not.toHaveBeenCalled();
    fireEvent.click(button);
    await waitFor(() => expect(screen.queryByText("text 2")).not.toBeInTheDocument());
    expect(calls).toHaveBeenCalledWith("DELETE", "/api/v1/community/rooms/b/messages/m2", undefined);
    confirm.mockRestore();
  });

  it("sends a report and keeps the half-written message", async () => {
    show();
    fireEvent.change(screen.getByLabelText("Your message"), { target: { value: "half" } });
    fireEvent.click(screen.getByRole("button", { name: /^Report or block/ }));
    expect(screen.getByLabelText("Your message")).not.toBeVisible();
    fireEvent.change(screen.getByLabelText("What is wrong with it?"), { target: { value: "THREAT" } });
    expect(screen.getByText(/call your local emergency number/)).toBeInTheDocument();
    calls.mockReturnValueOnce(answer(204));
    fireEvent.click(screen.getByRole("button", { name: "Send report" }));
    expect(await screen.findByText(/Your report was sent. You may still see the message/)).toBeInTheDocument();
    expect(calls).toHaveBeenCalledWith("POST", "/api/v1/community/rooms/b/messages/m1/report", '{"reason":"THREAT"}');
    expect(screen.getByLabelText("Your message")).toHaveValue("half");
    expect(screen.getByRole("article")).toHaveTextContent("Reported");

    const open = screen.getByRole("button", { name: /^Report or block/ });
    fireEvent.click(open);
    fireEvent.keyDown(screen.getByLabelText("What is wrong with it?"), { key: "Escape" });
    expect(screen.queryByRole("form", { name: "Report or block" })).not.toBeInTheDocument();
    expect(open).toHaveFocus();
  });

  it("blocks before it reports, and still reports when the message is gone", async () => {
    show();
    fireEvent.click(screen.getByRole("button", { name: /^Report or block/ }));
    fireEvent.change(screen.getByLabelText("What is wrong with it?"), { target: { value: "THREAT" } });
    fireEvent.click(screen.getByLabelText("Also block ada"));
    calls.mockReturnValueOnce(answer(404)).mockReturnValueOnce(answer(204));
    fireEvent.click(screen.getByRole("button", { name: "Send report" }));
    expect(await screen.findByText(/Your report was sent.*could not be blocked/)).toBeInTheDocument();
    expect(calls.mock.calls.map(([, path]) => path.split("/").at(-1))).toEqual(["block-author", "report"]);
  });

  it("keeps the newest list when two blocks answer in the other order", async () => {
    vi.spyOn(window, "confirm").mockReturnValue(true);
    let slow: (answer: unknown) => void = () => {};
    show({}, [message(1), message(2, { nickname: "bob" }), message(3, { nickname: "cy" })]);
    const block = async (name: string) => {
      fireEvent.click(screen.getByText(name).closest("article")!.querySelector("button")!);
      await act(async () => fireEvent.click(screen.getByRole("button", { name: "Block without reporting" })));
    };
    calls.mockReturnValueOnce(answer(204)).mockReturnValueOnce(new Promise((resolve) => (slow = resolve)));
    await block("ada");
    calls.mockReturnValueOnce(answer(204)).mockReturnValueOnce(answer(200, { items: [message(3, { nickname: "cy" })], cursor: 5, more: false }));
    await block("bob");
    await waitFor(() => expect(screen.queryByText("text 1")).not.toBeInTheDocument());
    const late = await answer(200, { items: [message(2, { nickname: "bob" }), message(3, { nickname: "cy" })], cursor: 5, more: false });
    await act(async () => slow(late));
    expect(screen.queryByText("text 2")).not.toBeInTheDocument();
    expect(screen.getByText("text 3")).toBeInTheDocument();
  });

  it("starts the list afresh after a block, and drops an answer that was asked for before it", async () => {
    vi.useFakeTimers();
    vi.spyOn(window, "confirm").mockReturnValueOnce(true);
    let arrive: (answer: unknown) => void = () => {};
    calls.mockReturnValueOnce(new Promise((resolve) => (arrive = resolve)));
    show({}, [message(1), message(2, { nickname: "bob" })]);
    await act(() => vi.advanceTimersByTimeAsync(POLL_MS));

    calls.mockReturnValueOnce(answer(204)).mockReturnValueOnce(answer(200, { items: [message(2, { nickname: "bob" })], cursor: 7, more: false }));
    fireEvent.click(screen.getAllByRole("button", { name: /^Report or block/ })[0]);
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Block without reporting" })));
    await act(() => vi.advanceTimersByTimeAsync(0));
    expect(screen.queryByText("text 1")).not.toBeInTheDocument();

    const late = await answer(200, { items: [message(3)], cursor: 6, more: false });
    await act(async () => arrive(late));
    expect(screen.queryByText("text 3")).not.toBeInTheDocument();
    calls.mockReturnValueOnce(answer(200, { items: [], cursor: 7, more: false }));
    await act(() => vi.advanceTimersByTimeAsync(POLL_MS));
    expect(calls).toHaveBeenLastCalledWith("GET", "/api/v1/community/rooms/b/messages?since=7", undefined);
  });

  it("shows older messages above, and hides the name of a closed account", async () => {
    calls.mockReturnValueOnce(answer(200, { items: [message(1, { nickname: null, formerCollector: true })], cursor: 9, more: false }));
    show({}, [message(5)], true);
    fireEvent.click(screen.getByRole("button", { name: "Show older messages" }));
    expect(await screen.findByText("Former collector")).toBeInTheDocument();
    expect(calls).toHaveBeenCalledWith("GET", "/api/v1/community/rooms/b/messages?before=5", undefined);
    expect(screen.getAllByRole("article")[0]).toHaveTextContent("text 1");
    expect(screen.queryByRole("button", { name: "Show older messages" })).not.toBeInTheDocument();
  });
});
