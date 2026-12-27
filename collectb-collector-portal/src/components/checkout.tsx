"use client";

import { useEffect, useState, type ReactNode } from "react";
import { ErrorState, Loading } from "./states";

/* What the checkouts of a pack and of a single card share. */

/** Shows its content only once a wait has gone on too long. */
export function Stuck({ after, children }: { after: number; children: ReactNode }) {
  const [late, setLate] = useState(false);
  useEffect(() => {
    const timer = setTimeout(() => setLate(true), after);
    return () => clearTimeout(timer);
  }, [after]);
  return late ? children : null;
}

/** The first read failed or is still going: after a moment offer a retry. */
export function ErrorOrLoading() {
  const [late, setLate] = useState(false);
  useEffect(() => {
    const timer = setTimeout(() => setLate(true), 5000);
    return () => clearTimeout(timer);
  }, []);
  return late ? <ErrorState message="Could not load the checkout." retryHref={window.location.href} /> : <Loading />;
}

/** Time left on the hold. The server decides when it ends; this only shows it. */
export function Countdown({ until }: { until: string }) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, []);
  const seconds = Math.max(0, Math.floor((new Date(until).getTime() - now) / 1000));
  return (
    <p>
      {seconds > 0 ? (
        <>
          Held for you for{" "}
          <strong role="timer">
            {Math.floor(seconds / 60)}:{String(seconds % 60).padStart(2, "0")}
          </strong>
        </>
      ) : (
        "The hold is running out."
      )}
    </p>
  );
}
