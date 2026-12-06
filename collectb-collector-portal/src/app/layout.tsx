import type { Metadata } from "next";
import "./globals.css";

export const metadata: Metadata = {
  title: "Collectb",
  description: "Authenticated digital collectibles you can prove you own.",
};

export default function RootLayout({ children }: LayoutProps<"/">) {
  return (
    <html lang="en">
      <body>{children}</body>
    </html>
  );
}
