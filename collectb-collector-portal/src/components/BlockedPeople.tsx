"use client";

import { useEffect, useRef, useState } from "react";
import { getBlocks, unblock, type Block } from "@/lib/chat";
import styles from "./ChatRoom.module.css";

/** Whom the collector blocked in the community, and undoing it. */
export function BlockedPeople({ accessToken }: { accessToken: string }) {
  const [blocks, setBlocks] = useState<Block[]>();
  const [lifted, setLifted] = useState<string | null>(null);
  const heading = useRef<HTMLHeadingElement>(null);
  const [problem, setProblem] = useState<string | null>(null);

  useEffect(() => {
    getBlocks(accessToken).then(setBlocks, () => setProblem("Could not load the people you blocked."));
  }, [accessToken]);

  async function lift(block: Block) {
    setProblem(null);
    setLifted(null);
    try {
      await unblock(accessToken, block.blockId);
      setBlocks((shown) => shown?.filter((other) => other.blockId !== block.blockId));
      setLifted(`You unblocked ${block.nickname ?? "a former collector"}.`);
      // the button that was pressed is gone
      heading.current?.focus();
    } catch {
      setProblem("Could not unblock them. Please try again.");
    }
  }

  return (
    <section id="blocked" className="card" aria-label="Blocked people">
      <h2 ref={heading} tabIndex={-1}>
        Blocked people
      </h2>
      <p className="muted">You do not see what they write in the community. They are not told.</p>
      {lifted && <p role="status">{lifted}</p>}
      {problem && <p role="alert">{problem}</p>}
      {blocks?.length === 0 && <p>You have not blocked anybody.</p>}
      {blocks && blocks.length > 0 && (
        <ul>
          {blocks.map((block) => (
            <li key={block.blockId}>
              {block.nickname ?? "Former collector"}{" "}
              <button className="button" type="button" onClick={() => lift(block)}>
                Unblock <span className={styles.hidden}>{block.nickname ?? "former collector"}</span>
              </button>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
