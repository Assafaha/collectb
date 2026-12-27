import { describe, expect, it } from "vitest";
import { chargeOn, parsePrice } from "./market";

describe("bid prices", () => {
  it("reads dollars as typed, and nothing outside $1 to $10,000", () => {
    expect(["24", "24.5", "24.05", "$24.00", " 1,250.00 ", "10000"].map(parsePrice)).toEqual([
      2400, 2450, 2405, 2400, 125000, 1000000,
    ]);
    for (const bad of ["", "0.99", "10000.01", "24.005", "-5", "24,5", "abc"]) expect(parsePrice(bad)).toBeUndefined();
  });

  it("works out the card charge as the server does", () => {
    const rate = { chargeBps: 260, chargeFixedMinor: 10 };
    // 62.4 cents, 65 exactly, and half a cent that goes up
    expect([2400, 2500, 1250, 125].map((price) => chargeOn(price, rate))).toEqual([72, 75, 43, 13]);
  });
});
