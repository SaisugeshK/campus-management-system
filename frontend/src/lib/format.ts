// Formatting helpers. Timestamps arrive as UTC ISO strings and render in the institution/user timezone.
let zone = "Asia/Kolkata";
let currency = "INR";

export function configureFormatting(tz: string, cur: string) {
  zone = tz || zone;
  currency = cur || currency;
}

export function fmtDateTime(iso?: string | null): string {
  if (!iso) return "—";
  return new Intl.DateTimeFormat("en-IN", { dateStyle: "medium", timeStyle: "short", timeZone: zone }).format(new Date(iso));
}

export function fmtTime(iso?: string | null): string {
  if (!iso) return "—";
  return new Intl.DateTimeFormat("en-IN", { timeStyle: "short", timeZone: zone }).format(new Date(iso));
}

/** Calendar dates (birthdays, holidays) are plain dates: never shift them through a timezone. */
export function fmtDate(date?: string | null): string {
  if (!date) return "—";
  const [y, m, d] = date.substring(0, 10).split("-").map(Number);
  return new Intl.DateTimeFormat("en-IN", { dateStyle: "medium", timeZone: "UTC" }).format(new Date(Date.UTC(y, m - 1, d)));
}

export function fmtMoney(amount?: number | string | null, cur?: string | null): string {
  if (amount === null || amount === undefined || amount === "") return "—";
  return new Intl.NumberFormat("en-IN", { style: "currency", currency: cur || currency }).format(Number(amount));
}

export function fmtNumber(n?: number | null, digits = 0): string {
  if (n === null || n === undefined) return "—";
  return new Intl.NumberFormat("en-IN", { maximumFractionDigits: digits }).format(n);
}

export function relative(iso?: string | null): string {
  if (!iso) return "";
  const diff = (Date.now() - new Date(iso).getTime()) / 1000;
  if (diff < 60) return "just now";
  if (diff < 3600) return `${Math.floor(diff / 60)} min ago`;
  if (diff < 86400) return `${Math.floor(diff / 3600)} h ago`;
  return fmtDateTime(iso);
}

export function humanize(code?: string | null): string {
  if (!code) return "—";
  return code.toLowerCase().replace(/_/g, " ").replace(/^\w/, (c) => c.toUpperCase());
}

/** Today's date in the institution timezone as yyyy-mm-dd. */
export function todayIso(): string {
  return new Intl.DateTimeFormat("en-CA", { timeZone: zone }).format(new Date());
}

export function addDays(iso: string, days: number): string {
  const [y, m, d] = iso.split("-").map(Number);
  const dt = new Date(Date.UTC(y, m - 1, d + days));
  return dt.toISOString().substring(0, 10);
}
