"use client";

import { useEffect, useState } from "react";
import { getBlocks, unblock, type Block } from "@/lib/chat";

/** Whom the collector blocked in the community, and undoing it. */
export function BlockedPeople({ accessToken }: { accessToken: string }) {
  const [blocks, setBlocks] = useState<Block[]>();
  const [problem, setProblem] = useState<string | null>(null);

  useEffect(() => {
    getBlocks(accessToken).then(setBlocks, () => setProblem("Could not load the people you blocked."));
  }, [accessToken]);

  async function lift(block: Block) {
    setProblem(null);
    try {
      await unblock(accessToken, block.blockId);
      setBlocks((shown) => shown?.filter((other) => other.blockId !== block.blockId));
    } catch {
      setProblem("Could not unblock them. Please try again.");
    }
  }

  return (
    <section className="card" aria-label="Blocked people">
      <h2>Blocked people</h2>
      <p className="muted">You do not see what they write in the community. They are not told.</p>
      {problem && <p role="alert">{problem}</p>}
      {blocks?.length === 0 && <p>You have not blocked anybody.</p>}
      {blocks && blocks.length > 0 && (
        <ul>
          {blocks.map((block) => (
            <li key={block.blockId}>
              {block.nickname ?? "Former collector"}{" "}
              <button className="button" type="button" onClick={() => lift(block)}>
                Unblock {block.nickname ?? "former collector"}
              </button>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
