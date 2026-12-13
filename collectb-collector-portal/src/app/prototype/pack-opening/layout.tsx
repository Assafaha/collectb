import type { Metadata } from "next";
import type { ReactNode } from "react";

export const metadata: Metadata = {
  title: "Pack opening prototype · Collectb",
  robots: { index: false, follow: false },
};

/** R-12 throwaway prototype: kept out of search results and out of the navigation. */
export default function PrototypeLayout({ children }: { children: ReactNode }) {
  // the reveal effects are drawn for a dark stage
  return <div data-always-dark>{children}</div>;
}
