"use client";

import { useParams } from "next/navigation";
import { useEffect, useState } from "react";
import { AppShell } from "@/components/AppShell";
import { Breadcrumbs } from "@/components/Breadcrumbs";
import { ChatRoom } from "@/components/ChatRoom";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { ChatError, getHistory, getRoom, type MessagePage, type RoomDetail } from "@/lib/chat";
import { useSession } from "@/lib/useSession";

type Result = { brandId: string; room?: RoomDetail; history?: MessagePage; failure?: unknown };

/** One brand's chat room. */
export default function RoomPage() {
  const { brandId } = useParams<{ brandId: string }>();
  const session = useSession();
  const accessToken = session?.accessToken;
  const [result, setResult] = useState<Result>();
  const loaded = result?.brandId === brandId ? result : undefined;
  const ready = loaded !== undefined;

  // once per room: a renewed token must not load it again
  useEffect(() => {
    if (!accessToken || ready) return;
    let stale = false;
    Promise.all([getRoom(accessToken, brandId), getHistory(accessToken, brandId)]).then(
      ([room, history]) => stale || setResult({ brandId, room, history }),
      (failure) => stale || setResult({ brandId, failure }),
    );
    return () => {
      stale = true;
    };
  }, [accessToken, brandId, ready]);

  const failure = loaded?.failure;
  return (
    <AppShell current="community">
      <Breadcrumbs trail={[{ label: "Community", href: "/community" }]} current={loaded?.room?.brandName ?? "Room"} />
      <h1>{loaded?.room ? `${loaded.room.brandName} chat` : "Room"}</h1>
      {!loaded && <Loading />}
      {failure !== undefined &&
        (failure instanceof ChatError && failure.status === 404 ? (
          <EmptyState title="That room was not found." />
        ) : failure instanceof ChatError && failure.status === 403 ? (
          <EmptyState title={failure.message} />
        ) : (
          <ErrorState message="Could not load the room." retryHref={`/community/${brandId}`} />
        ))}
      {loaded?.room && loaded.history && accessToken && (
        <ChatRoom key={brandId} initial={loaded.room} history={loaded.history} accessToken={accessToken} />
      )}
    </AppShell>
  );
}
