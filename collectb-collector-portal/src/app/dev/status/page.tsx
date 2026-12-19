import type { Metadata } from "next";
import { notFound } from "next/navigation";
import path from "node:path";
import { AREAS, computeStatus } from "@/lib/devStatus";
import styles from "./page.module.css";

export const metadata: Metadata = {
  title: "Implementation status · Collectb dev",
  robots: { index: false, follow: false },
};

export const dynamic = "force-dynamic";

const COLUMN = {
  Vault: "Collector web portal",
  Wallet: "Collector web portal",
  "Collector web portal UI": "Collector web portal",
  "Admin portal UI": "Admin portal",
  "Mobile app": "Mobile app",
} as const;
const ICON = { built: "✅", partial: "🟡", missing: "❌", na: "➖" };

export default function DevStatusPage() {
  if (process.env.NODE_ENV !== "development") notFound();
  const rows = computeStatus(path.resolve(/* turbopackIgnore: true */ process.cwd(), ".."));
  return (
    <main className={styles.page}>
      <h1>Implementation status</h1>
      <p className={styles.sub}>
        Development only. Worked out from the source code of this checkout on every refresh. “Built” means the code
        is there, not that it was tested end to end.
      </p>
      {AREAS.map((area) => (
        <section key={area}>
          <h2>{area}</h2>
          <table>
            <thead>
              <tr><th>Feature</th><th>Backend</th><th>{COLUMN[area]}</th></tr>
            </thead>
            <tbody>
              {rows.filter((r) => r.area === area).map((r) => (
                <tr key={r.feature}>
                  <td>{r.feature}</td>
                  {[r.backend, r.app].map((c, i) => (
                    <td key={i}><span aria-hidden>{ICON[c.status]}</span> {c.note}</td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      ))}
    </main>
  );
}
