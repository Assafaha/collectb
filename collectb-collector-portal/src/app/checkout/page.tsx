"use client";

import { Suspense, useCallback, useEffect, useRef, useState, type ReactNode } from "react";
import { useRouter, useSearchParams } from "next/navigation";
import { AppShell } from "@/components/AppShell";
import { Breadcrumbs } from "@/components/Breadcrumbs";
import { PackContents } from "@/components/PackContents";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { ApiError } from "@/lib/api";
import { getCurrentUser } from "@/lib/auth";
import { findPack, formatPrice, packsHref, pageNumber, type PublicPack } from "@/lib/packs";
import { cancelOrder, getOrder, payOrder, type Order } from "@/lib/shop";
import { useSession } from "@/lib/useSession";

const POLL_MS = 2000;
const STUCK_MS = 8000;

/** `?order=` is one held pack: pay or give it up, then follow it. Also where a payment provider would return to. */
export default function CheckoutPage() {
  return (
    <AppShell current="packs">
      <Suspense fallback={<Trail page={1} />}>
        <CurrentTrail />
      </Suspense>
      <h1>Checkout</h1>
      <Suspense fallback={<Loading />}>
        <Checkout />
      </Suspense>
    </AppShell>
  );
}

function CurrentTrail() {
  return <Trail page={pageNumber(useSearchParams().get("page"))} />;
}

function Trail({ page }: { page: number }) {
  return (
    <Breadcrumbs
      trail={[
        { label: "Packs on sale", href: packsHref(page) },
      ]}
      current="Checkout"
    />
  );
}

function Checkout() {
  const session = useSession();
  const params = useSearchParams();
  const orderId = params.get("order");
  const listHref = packsHref(pageNumber(params.get("page")));
  const [order, setOrder] = useState<Order>();
  const [missing, setMissing] = useState(false);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const token = session?.accessToken;
  const router = useRouter();
  const heading = useRef<HTMLHeadingElement>(null);
  const [pack, setPack] = useState<PublicPack>();
  const definitionId = order?.packDefinitionId;

  // without it the order can still be paid, so a failure just leaves the details out
  useEffect(() => {
    if (definitionId) findPack(definitionId).then(setPack, () => {});
  }, [definitionId]);

  const refresh = useCallback(() => {
    if (!token || !orderId) return;
    getOrder(token, orderId).then(setOrder, (failure) => {
      if (failure instanceof ApiError && failure.status === 404) setMissing(true);
      // a session that ended cannot follow anything; a renewable one answers on a later tick
      if (failure instanceof ApiError && failure.status === 401) {
        getCurrentUser().then((user) => user || router.replace("/sign-in"));
      }
      // otherwise keep what is shown and try again on the next tick
    });
  }, [token, orderId, router]);

  useEffect(refresh, [refresh]);

  // an unfinished order changes on the server: the payment lands, or the hold runs out
  const following = !!order && ["HELD", "PAYMENT_PENDING", "PAID", "REFUND_PENDING"].includes(order.status);
  useEffect(() => {
    if (!following) return;
    const timer = setInterval(refresh, POLL_MS);
    return () => clearInterval(timer);
  }, [following, refresh]);

  async function act(action: typeof payOrder) {
    if (!token || !order) return;
    setBusy(true);
    setError("");
    try {
      setOrder(await action(token, order.orderId));
    } catch (failure) {
      setError(failure instanceof ApiError ? failure.message : "Could not reach the shop. Try again.");
      refresh();
    } finally {
      setBusy(false);
      // the pressed button may be gone now
      heading.current?.focus();
    }
  }

  if (!orderId || missing) return <EmptyState title="That order was not found." />;
  if (!order) return token ? <ErrorOrLoading /> : <Loading />;

  return (
    <div className="card">
      <h2 ref={heading} tabIndex={-1}>
        {order.name}
      </h2>
      <p>
        <strong>{formatPrice(order.priceMinor, order.currency)}</strong>
      </p>

      {order.status === "HELD" && (
        <>
          <Countdown until={order.expiresAt} />
          <p className="muted">Payments are simulated: no money moves.</p>
          <div className="actions">
            <button className="button button--primary" type="button" disabled={busy} onClick={() => act(payOrder)}>
              Pay {formatPrice(order.priceMinor, order.currency)}
            </button>
            <button className="button" type="button" disabled={busy} onClick={() => act(cancelOrder)}>
              Cancel
            </button>
          </div>
        </>
      )}
      {(order.status === "PAYMENT_PENDING" || order.status === "PAID") && (
        <Loading label="Confirming your payment…" />
      )}
      {order.status === "PAYMENT_PENDING" && (
        <Stuck after={error ? 0 : STUCK_MS}>
          <p className="muted">Taking long? Trying again does not charge twice.</p>
          <div className="actions">
            <button className="button" type="button" disabled={busy} onClick={() => act(payOrder)}>
              Try payment again
            </button>
            <button className="button" type="button" disabled={busy} onClick={() => act(cancelOrder)}>
              Cancel
            </button>
          </div>
        </Stuck>
      )}
      {order.status === "FULFILLED" && (
        <p role="status">
          Your sealed pack is ready. <a href="/profile/packs">Go to my packs</a>
        </p>
      )}
      {["EXPIRED", "FAILED", "CANCELLED"].includes(order.status) && (
        <p role="status">
          {order.status === "EXPIRED"
            ? "The hold ran out, and the pack is back on sale."
            : order.status === "FAILED"
              ? "The payment did not go through."
              : "You cancelled this order."}{" "}
          <a href={listHref}>Back to packs</a>
        </p>
      )}
      {order.status === "REFUND_PENDING" && <p role="status">Your money is being returned.</p>}
      {order.status === "REFUNDED" && <p role="status">This order was refunded.</p>}
      {error && <p role="alert">{error}</p>}
      {pack && <PackContents pack={pack} linked={false} />}
    </div>
  );
}

/** Shows its content only once a wait has gone on too long. */
function Stuck({ after, children }: { after: number; children: ReactNode }) {
  const [late, setLate] = useState(false);
  useEffect(() => {
    const timer = setTimeout(() => setLate(true), after);
    return () => clearTimeout(timer);
  }, [after]);
  return late ? children : null;
}

/** The first read failed or is still going: after a moment offer a retry. */
function ErrorOrLoading() {
  const [late, setLate] = useState(false);
  useEffect(() => {
    const timer = setTimeout(() => setLate(true), 5000);
    return () => clearTimeout(timer);
  }, []);
  return late ? <ErrorState message="Could not load the order." retryHref={window.location.href} /> : <Loading />;
}

/** Time left on the hold. The server decides when it ends; this only shows it. */
function Countdown({ until }: { until: string }) {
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
