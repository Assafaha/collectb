import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";

/** Server only, development only: works out what is implemented by looking at the source of this checkout. */

export type Status = "built" | "partial" | "missing" | "na";
export const AREAS = ["Vault", "Wallet", "Collector web portal UI", "Admin portal UI", "Mobile app"] as const;
type Area = (typeof AREAS)[number];
type Cell = { status: Status; note: string };
export type Row = { area: Area; feature: string; backend: Cell; app: Cell };

type File = { name: string; text: string };

function readTree(dir: string, keep: RegExp): File[] {
  let entries;
  try {
    entries = readdirSync(dir, { withFileTypes: true, recursive: true });
  } catch {
    return [];
  }
  return entries
    .filter((e) => e.isFile() && keep.test(e.name) && !/\.(test|spec)\./.test(e.name))
    .map((e) => ({ name: e.name, text: readFileSync(path.join(e.parentPath, e.name), "utf8") }));
}

const has = (files: File[], pattern: RegExp) => files.some((f) => pattern.test(f.text));
const cell = (ok: boolean, yes = "Built", no = "Not built"): Cell =>
  ok ? { status: "built", note: yes } : { status: "missing", note: no };
const na = (note: string): Cell => ({ status: "na", note });

export function computeStatus(repoRoot: string): Row[] {
  const main = (module: string) => readTree(path.join(repoRoot, module, "src/main/java"), /\.java$/);
  const api = main("collectb-platform-api");
  // controllers live in several modules, so endpoints are looked for in all of them
  const endpoints = readdirSync(repoRoot, { withFileTypes: true })
    .filter((e) => e.isDirectory() && e.name.startsWith("collectb-"))
    .flatMap((e) => main(e.name));
  const custody = main("collectb-custody");
  const chain = main("collectb-blockchain");
  const src = path.join(repoRoot, "collectb-collector-portal", "src");
  // this page and its detector mention every pattern, so they must not count as evidence
  const app = readTree(src, /\.tsx?$/).filter((f) => f.name !== "devStatus.ts" && !f.text.includes("@/lib/devStatus"));

  const calls = (method: string) => has(api, new RegExp(`\\.${method}\\(`));
  const lifecycle = ["suspend", "beginRecovery", "closeWallet"];
  const exposed = has(api, /[cC]ustody\w*\.(suspend|beginRecovery|closeWallet)\(/);
  const realProvider = (files: File[], seam: string) =>
    files.some((f) => new RegExp(`implements[^{]*\\b${seam}\\b`).test(f.text) && !f.name.startsWith("Sandbox"));
  const custodyReal = realProvider(custody, "CustodyProvider");
  const chainReal = realProvider(chain, "ChainProvider");

  const vault = (feature: string, endpoint: RegExp, ui: RegExp): Row => ({
    area: "Vault", feature, backend: cell(has(endpoints, endpoint)), app: cell(has(app, ui)),
  });

  const admin = readTree(path.join(repoRoot, "collectb-admin-portal", "src", "app"), /\.(ts|html)$/);
  const ui = (area: Area, files: File[]) => (feature: string, endpoint: RegExp, screen: RegExp): Row => ({
    area, feature, backend: cell(has(endpoints, endpoint)), app: cell(has(files, screen)),
  });
  const collectorUi = ui("Collector web portal UI", app);
  const adminUi = ui("Admin portal UI", admin);

  const mobileDirs = readdirSync(repoRoot, { withFileTypes: true })
    .filter((e) => e.isDirectory() && /mobile|android|ios|flutter|react-native|expo/i.test(e.name));
  const mobileApp: Row = {
    area: "Mobile app", feature: "Collector mobile app (iOS and Android)",
    backend: na("Uses the same API as the web portal"),
    app: cell(mobileDirs.length > 0, "A project exists: " + mobileDirs.map((d) => d.name).join(", "), "Not started. Only the web portal exists"),
  };

  return [
    collectorUi("Register", /"\/api\/v1\/auth\/register"/, /auth\/register/),
    collectorUi("Edit my profile", /"\/api\/v1\/collectors\/me\/profile"/, /me\/profile/),
    collectorUi("Browse packs on sale", /"\/api\/v1\/catalog/, /api\/v1\/catalog/),
    collectorUi("Checkout", /checkout|purchase/i, /checkout|purchase/i),
    collectorUi("Pack opening animation in My packs", /\/packs\/\{packId\}\/open"/, /import[^;]*PackScene[^;]*from "@\/components/),
    adminUi("Brands", /"\/api\/v1\/admin\/brands"/, /admin\/brands/),
    adminUi("Brand users and roles", /\/brands\/\{brandId\}\/users"/, /\/users\b/),
    adminUi("Collections and templates", /collections|templates/i, /path: 'catalog'/),
    adminUi("Rarities", /rarit/i, /path: 'rarities'/),
    adminUi("Pack definitions", /"\/api\/v1\/brands\/\{brandId\}\/packs/, /path: 'packs'/),
    adminUi("Commercial terms", /commercial-terms"/, /commercial-terms/),
    adminUi("Payout ledger", /payout-ledger"/, /payout-ledger/),
    adminUi("Brand payouts (platform admin)", /\/payouts"/, /\/payouts/),
    adminUi("Suspend or close a collector", /collectors\/\{collectorId\}\/suspend"/, /admin\/collectors/),
    adminUi("Refund a pack", /\/refund"/, /\/refund/),
    adminUi("Retry or release a stuck mint", /\/mint\/retry"/, /mint\/retry/),
    adminUi("Purchase restrictions", /admin\/purchase-restrictions"/, /purchase-restrictions/),
    mobileApp,
    vault("See my cards", /"\/api\/v1\/collectors\/me\/adcs"/, /me\/adcs/),
    vault("See my sealed packs", /"\/api\/v1\/collectors\/me\/packs"/, /me\/packs/),
    vault("Open a pack", /\/packs\/\{packId\}\/open"/, /\/open`/),
    vault("See packs I opened", /\/packs\/opened"/, /\/opened[?`"]/),
    vault("Transfer a sealed pack", /\/packs\/\{packId\}\/transfer"/, /\/transfer[?`"]/),
    vault("Send a card to another collector", /\/adcs\/\{adcId\}\/gift"/, /\/gift[?`"]/),
    {
      area: "Wallet", feature: "Create a wallet for a collector",
      backend: cell(calls("resolveOrCreateWallet"), "Built, automatic at mint time"), app: na("Not visible, by design"),
    },
    {
      area: "Wallet", feature: "Mint cards into the wallet",
      backend: cell(calls("submitMintBatch"), chainReal ? "Built" : "Built, sandbox chain"),
      app: cell(has(app, /Being confirmed/), "Shows “Being confirmed”"),
    },
    {
      area: "Wallet", feature: "Suspend, recover, close a wallet",
      backend: exposed
        ? { status: "built", note: "Called from the platform API" }
        : has(custody, new RegExp(lifecycle.join("|")))
          ? { status: "partial", note: "In CustodyPort, no product flow" }
          : cell(false),
      app: cell(has(app, /wallet\/(suspend|recover|close)/)),
    },
    {
      area: "Wallet", feature: "See my wallet or address",
      backend: cell(has(api, /Mapping\("[^"]*wallet/i)), app: cell(has(app, /me\/wallet/)),
    },
    {
      area: "Wallet", feature: "Move tokens on chain after a transfer",
      backend: cell(calls("submitTransfer"), "Built", "Port exists, nothing calls it"), app: na("Nothing to show"),
    },
    {
      area: "Wallet", feature: "Real custody provider",
      backend: cell(custodyReal, "Built", "Sandbox only"), app: na("Backend only"),
    },
    {
      area: "Wallet", feature: "Real chain (Polygon)",
      backend: cell(chainReal, "Built", "Sandbox only"), app: na("Backend only"),
    },
  ];
}
