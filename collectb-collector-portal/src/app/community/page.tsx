"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { AppShell } from "@/components/AppShell";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { ChatError, getRooms, type Room } from "@/lib/chat";
import { useSession } from "@/lib/useSession";
import styles from "../collections/page.module.css";
import own from "./page.module.css";

/** Every brand's chat room. For signed-in collectors only: rooms are not public. */
export default function Community() {
  const session = useSession();
  const accessToken = session?.accessToken;
  const [rooms, setRooms] = useState<Room[]>();
  const [failure, setFailure] = useState<unknown>();

  useEffect(() => {
    if (accessToken) getRooms(accessToken).then(setRooms, setFailure);
  }, [accessToken]);

  return (
    <AppShell current="community">
      <h1>Community</h1>
      <p className="muted">Every brand has a room where collectors talk. You need to be 13 or older to write.</p>
      {rooms ? <Rooms rooms={rooms} /> : failure ? <Failed failure={failure} /> : <Loading />}
    </AppShell>
  );
}

function Failed({ failure }: { failure: unknown }) {
  if (failure instanceof ChatError && failure.status === 404) return <EmptyState title="The community is not open yet." />;
  if (failure instanceof ChatError && failure.status === 403) return <EmptyState title={failure.message} />;
  return <ErrorState message="Could not load the rooms." retryHref="/community" />;
}

function Rooms({ rooms }: { rooms: Room[] }) {
  if (rooms.length === 0) return <EmptyState title="No rooms yet" />;
  return (
    <ul className={styles.list}>
      {rooms.map((room) => (
        <li key={room.brandId} className={`card ${own.room}`}>
          <h2>
            <Link href={`/community/${room.brandId}`}>{room.brandName}</Link>
          </h2>
          {!room.open && <p className="muted">Read-only for now</p>}
        </li>
      ))}
    </ul>
  );
}
