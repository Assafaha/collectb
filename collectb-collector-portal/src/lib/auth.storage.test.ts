import { beforeEach, describe, expect, it, vi } from "vitest";
import { getUserManager } from "./auth";

/** With the real sign-in library, unlike auth.test.ts. */
describe("where a started sign-in is kept", () => {
  const storage = () => {
    const items = new Map<string, string>();
    return {
      items,
      get length() {
        return items.size;
      },
      key: (index: number) => [...items.keys()][index] ?? null,
      getItem: (key: string) => items.get(key) ?? null,
      setItem: (key: string, value: string) => void items.set(key, value),
      removeItem: (key: string) => void items.delete(key),
    };
  };
  const session = storage();
  const local = storage();

  beforeEach(() => {
    vi.stubGlobal("sessionStorage", session);
    vi.stubGlobal("localStorage", local);
  });

  it("is the tab's own storage, and cleaning up leaves the signed-in user alone", async () => {
    const manager = getUserManager();
    session.setItem("oidc.user:someone", "not a started sign-in");

    await manager.settings.stateStore.set("started", JSON.stringify({ id: "started", created: 1 }));
    expect([...session.items.keys()]).toEqual(["oidc.user:someone", "oidc.state.started"]);
    expect(local.items.size).toBe(0);

    await manager.clearStaleState();
    expect([...session.items.keys()]).toEqual(["oidc.user:someone"]);
  });
});
