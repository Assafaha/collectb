// @vitest-environment node
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { afterEach, expect, test } from "vitest";
import { computeStatus } from "./devStatus";

const root = mkdtempSync(path.join(tmpdir(), "dev-status-"));
afterEach(() => rmSync(root, { recursive: true, force: true }));

function write(file: string, text: string) {
  mkdirSync(path.dirname(path.join(root, file)), { recursive: true });
  writeFileSync(path.join(root, file), text);
}
const row = (feature: string) => computeStatus(root).find((r) => r.feature === feature)!;

test("a feature turns built once its code appears", () => {
  expect(row("Transfer a sealed pack").app.status).toBe("missing");
  write("collectb-collector-portal/src/lib/shop.ts", "apiPost(`${PACKS}/${id}/transfer`)");
  expect(row("Transfer a sealed pack").app.status).toBe("built");
});

test("a sandbox provider does not count as a real one", () => {
  const dir = "collectb-custody/src/main/java/x/";
  write(dir + "SandboxCustodyProvider.java", "class SandboxCustodyProvider implements CustodyProvider {}");
  expect(row("Real custody provider").backend.status).toBe("missing");
  write(dir + "AcmeCustodyProvider.java", "class AcmeCustodyProvider implements CustodyProvider {}");
  expect(row("Real custody provider").backend.status).toBe("built");
});

test("an admin screen is detected in the admin portal, ignoring specs", () => {
  write("collectb-admin-portal/src/app/x.spec.ts", "'/api/v1/brands/1/payout-ledger'");
  expect(row("Payout ledger").app.status).toBe("missing");
  write("collectb-admin-portal/src/app/x.ts", "'/api/v1/brands/1/payout-ledger'");
  expect(row("Payout ledger").app.status).toBe("built");
});

test("the mobile app is not built until a mobile project exists", () => {
  mkdirSync(root, { recursive: true });
  expect(row("Collector mobile app (iOS and Android)").app.status).toBe("missing");
  mkdirSync(path.join(root, "collectb-mobile-app"), { recursive: true });
  expect(row("Collector mobile app (iOS and Android)").app.status).toBe("built");
});
