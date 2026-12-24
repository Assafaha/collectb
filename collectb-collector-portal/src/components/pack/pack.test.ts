import { describe, expect, it } from "vitest";
import { designOf, titleLines } from "./packArt";
import { bodySheet, openMouth, PACK_HEIGHT, PACK_WIDTH, peel, stripSheet, type Sheet } from "./packGeometry";

const row = (sheet: Sheet, from: number, count: number) => Array.from(sheet.rest.slice(from * 3, (from + count) * 3));
const COLUMNS = 97;

describe("the pack's shape", () => {
  it.each([1, -1] as const)("meets the strip exactly along the tear (side %i)", (side) => {
    const body = bodySheet(side);
    const strip = stripSheet(side);
    const vertices = body.rest.length / 3;
    expect(row(body, vertices - COLUMNS, COLUMNS)).toEqual(row(strip, 0, COLUMNS));
  });

  it("is a filled pack within its size, with flat seals", () => {
    const { rest, restNormals } = bodySheet(1);
    let fullest = 0;
    for (let i = 0; i < rest.length; i += 3) {
      expect(Math.abs(rest[i])).toBeLessThanOrEqual(PACK_WIDTH / 2);
      expect(Math.abs(rest[i + 1])).toBeLessThanOrEqual(PACK_HEIGHT / 2);
      fullest = Math.max(fullest, rest[i + 2]);
    }
    expect(fullest).toBeGreaterThan(0.06);
    expect(rest[(COLUMNS >> 1) * 3 + 2]).toBeLessThan(0.01);
    expect(restNormals.every(Number.isFinite)).toBe(true);
  });

  it("goes back to rest after being torn and opened", () => {
    const strip = stripSheet(1);
    peel(strip, 0.6);
    expect(Array.from(strip.geometry.attributes.position.array)).not.toEqual(Array.from(strip.rest));
    peel(strip, 0);
    expect(Array.from(strip.geometry.attributes.position.array)).toEqual(Array.from(strip.rest));

    const body = bodySheet(-1);
    openMouth(body, -1, 1);
    openMouth(body, -1, 0);
    expect(Array.from(body.geometry.attributes.position.array)).toEqual(Array.from(body.rest));
  });
});

describe("the pack's print", () => {
  it("draws the same pack the same way", () => {
    expect(designOf("p1")).toEqual(designOf("p1"));
  });

  it("breaks a name into at most three lines and loses nothing", () => {
    expect(titleLines("Neon")).toEqual(["NEON"]);
    expect(titleLines("Kanto Origins Booster")).toEqual(["KANTO ORIGINS", "BOOSTER"]);
    const long = titleLines("The Very Long Name Of An Anniversary Collector Booster 2026");
    expect(long).toHaveLength(3);
    expect(long.join(" ")).toBe("THE VERY LONG NAME OF AN ANNIVERSARY COLLECTOR BOOSTER 2026");
  });
});
