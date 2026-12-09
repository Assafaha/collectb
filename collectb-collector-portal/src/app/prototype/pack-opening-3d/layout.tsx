import type { Metadata } from "next";
import type { ReactNode } from "react";

export const metadata: Metadata = {
  title: "Pack opening prototype (3D) · Collectb",
  robots: { index: false, follow: false },
};

/** R-12 throwaway prototype: kept out of search results and out of the navigation. */
export default function PrototypeLayout({ children }: { children: ReactNode }) {
  return children;
}
