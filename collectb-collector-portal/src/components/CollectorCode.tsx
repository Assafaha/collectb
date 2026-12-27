"use client";

import { useEffect, useState } from "react";
import { getMyCode, renewMyCode } from "@/lib/gifts";

/** The collector's code, to give to someone who wants to send them a card. */
export function CollectorCode({ accessToken }: { accessToken: string }) {
  const [code, setCode] = useState<string>();
  const [message, setMessage] = useState("");
  const [confirming, setConfirming] = useState(false);

  useEffect(() => {
    getMyCode(accessToken).then(
      (mine) => {
        setCode(mine);
        setMessage("");
      },
      () => setMessage("Could not load your code. Reload the page to try again."),
    );
  }, [accessToken]);

  async function copy() {
    if (!code) return;
    try {
      await navigator.clipboard.writeText(code);
      setMessage("Copied.");
    } catch {
      setMessage("Could not copy. Select the code and copy it.");
    }
  }

  async function renew() {
    setConfirming(false);
    try {
      setCode(await renewMyCode(accessToken));
      setMessage("This is your new code. The old one no longer works.");
    } catch {
      setMessage("Could not replace your code. Try again.");
    }
  }

  return (
    <section className="card form" aria-labelledby="collector-code">
      <h2 id="collector-code">Your collector code</h2>
      <p className="muted">
        Give this code to someone who wants to send you a card. It does not show who you are, and you choose whether to
        accept what they send.
      </p>
      {code && (
        <p>
          <strong data-testid="collector-code">{code}</strong>
        </p>
      )}
      {message && <p role="status">{message}</p>}
      {code && !confirming && (
        <>
          <button className="button" type="button" onClick={copy}>
            Copy code
          </button>
          <button className="button" type="button" onClick={() => setConfirming(true)}>
            Get a new code
          </button>
        </>
      )}
      {confirming && (
        <>
          <p>Anyone who has your old code will not be able to use it.</p>
          <button className="button button--primary" type="button" onClick={renew}>
            Replace my code
          </button>
          <button className="button" type="button" onClick={() => setConfirming(false)}>
            Keep this one
          </button>
        </>
      )}
    </section>
  );
}
