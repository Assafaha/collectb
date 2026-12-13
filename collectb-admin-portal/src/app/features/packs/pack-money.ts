/** The API holds prices in the currency's minor unit (cents); people type and read them in the major unit. */

function fractionDigits(currency: string): number {
  return new Intl.NumberFormat('en', { style: 'currency', currency }).resolvedOptions().maximumFractionDigits ?? 2;
}

/** "4.99" -> 499 without floating point; null when it is not a plain amount with at most the currency's decimals. */
export function toMinor(amount: string, currency: string): number | null {
  const digits = fractionDigits(currency);
  const match = /^(\d+)(?:\.(\d*))?$/.exec(amount.trim());
  if (!match || (match[2]?.length ?? 0) > digits) {
    return null;
  }
  const minor = Number(match[1] + (match[2] ?? '').padEnd(digits, '0'));
  return Number.isSafeInteger(minor) ? minor : null;
}

export function toMajor(minor: number, currency: string): string {
  const digits = fractionDigits(currency);
  if (digits === 0) {
    return String(minor);
  }
  const text = String(minor).padStart(digits + 1, '0');
  return `${text.slice(0, -digits)}.${text.slice(-digits)}`;
}

export function formatPrice(minor: number, currency: string): string {
  return `${toMajor(minor, currency)} ${currency}`;
}
