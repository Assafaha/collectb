"use client";

import { useParams } from "next/navigation";
import { Fragment, useEffect, useState } from "react";
import { AppShell } from "@/components/AppShell";
import { BidForm } from "@/components/BidForm";
import { Breadcrumbs } from "@/components/Breadcrumbs";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { getCard, NotPublicError } from "@/lib/catalog";
import styles from "@/components/Market.module.css";

type Card = Awaited<ReturnType<typeof getCard>>;

/** One card of the public catalog, not a copy anyone owns, and the way to bid for one. */
export default function CardPage() {
  const { collectionId, templateId } = useParams<{ collectionId: string; templateId: string }>();
  const [card, setCard] = useState<Card>();
  const [problem, setProblem] = useState<"missing" | "failed">();

  useEffect(() => {
    let stale = false;
    getCard(collectionId, templateId).then(
      (found) => stale || setCard(found),
      (error) => stale || setProblem(error instanceof NotPublicError ? "missing" : "failed"),
    );
    return () => {
      stale = true;
    };
  }, [collectionId, templateId]);

  const href = `/collections/${collectionId}`;
  const template = card?.template;
  return (
    <AppShell current="collections">
      <Breadcrumbs
        trail={[
          { label: "Collections", href: "/collections" },
          { label: card?.collection.name ?? "Collection", href },
        ]}
        current={template?.displayName ?? "Card"}
      />
      {!template && !problem && <Loading />}
      {problem === "missing" && <EmptyState title="That card was not found." />}
      {problem === "failed" && <ErrorState message="Could not load the card." retryHref={`${href}/${templateId}`} />}
      {template && (
        <div className={styles.cardPage}>
          {template.mediaUrl && (
            // eslint-disable-next-line @next/next/no-img-element -- media URLs are signed and short-lived
            <img src={template.mediaUrl} alt="" />
          )}
          <div>
            <h1>{template.displayName}</h1>
            <dl className={`details ${styles.facts}`}>
              {template.rarity && (
                <>
                  <dt>Rarity</dt>
                  <dd>{template.rarity}</dd>
                </>
              )}
              <dt>Edition</dt>
              <dd>{template.editionSize}</dd>
              {Object.entries(template.traits ?? {}).map(([name, value]) => (
                <Fragment key={name}>
                  <dt>{name}</dt>
                  <dd>{value}</dd>
                </Fragment>
              ))}
            </dl>
            <BidForm templateId={template.templateId} />
          </div>
        </div>
      )}
    </AppShell>
  );
}
