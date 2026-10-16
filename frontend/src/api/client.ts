// Minimal typed fetch client. Uses the session cookie and echoes the CSRF cookie on mutations.
// Web API URLs are relative so the app works from a single origin.

export interface FieldError {
  field: string;
  message: string;
}

export class ApiError extends Error {
  status: number;
  code: string;
  errors: FieldError[];
  correlationId?: string;

  constructor(status: number, code: string, message: string, errors: FieldError[] = [], correlationId?: string) {
    super(message);
    this.status = status;
    this.code = code;
    this.errors = errors;
    this.correlationId = correlationId;
  }
}

export type Query = Record<string, string | number | boolean | null | undefined>;

interface Options {
  method?: "GET" | "POST" | "PUT" | "PATCH" | "DELETE";
  body?: unknown;
  query?: Query;
  signal?: AbortSignal;
}

function readCookie(name: string): string | null {
  const match = document.cookie.split("; ").find((c) => c.startsWith(name + "="));
  return match ? decodeURIComponent(match.substring(name.length + 1)) : null;
}

export async function refreshCsrf(): Promise<void> {
  await fetch("/api/v1/auth/csrf", { credentials: "same-origin" });
}

export function buildUrl(path: string, query?: Query): string {
  const params = new URLSearchParams();
  if (query) {
    for (const [k, v] of Object.entries(query)) {
      if (v !== undefined && v !== null && v !== "") params.set(k, String(v));
    }
  }
  const qs = params.toString();
  return qs ? `${path}?${qs}` : path;
}

async function send(path: string, opts: Options): Promise<Response> {
  const method = opts.method ?? "GET";
  const headers: Record<string, string> = { Accept: "application/json" };
  let body: BodyInit | undefined;
  if (opts.body instanceof FormData) {
    body = opts.body;
  } else if (opts.body !== undefined) {
    headers["Content-Type"] = "application/json";
    body = JSON.stringify(opts.body);
  }
  if (method !== "GET") {
    if (!readCookie("XSRF-TOKEN")) await refreshCsrf();
    const token = readCookie("XSRF-TOKEN");
    if (token) headers["X-XSRF-TOKEN"] = token;
  }
  return fetch(buildUrl(path, opts.query), { method, headers, body, credentials: "same-origin", signal: opts.signal });
}

export async function api<T = unknown>(path: string, opts: Options = {}): Promise<T> {
  let res = await send(path, opts);
  if (res.status === 403 && opts.method && opts.method !== "GET") {
    const peek = await res.clone().json().catch(() => null);
    if (peek?.code === "access_denied") {
      // Token rotated (e.g. after login) — refresh once and retry.
      await refreshCsrf();
      res = await send(path, opts);
    }
  }
  if (res.status === 204) return undefined as T;
  const text = await res.text();
  const data = text ? safeJson(text) : undefined;
  if (!res.ok) {
    const p = (data ?? {}) as { code?: string; detail?: string; errors?: FieldError[]; correlationId?: string };
    if (res.status === 401) window.dispatchEvent(new CustomEvent("auth:expired"));
    throw new ApiError(res.status, p.code ?? "error", p.detail ?? res.statusText ?? "Request failed", p.errors ?? [], p.correlationId);
  }
  return data as T;
}

function safeJson(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    return text;
  }
}

export const get = <T,>(path: string, query?: Query) => api<T>(path, { query });
export const post = <T,>(path: string, body?: unknown) => api<T>(path, { method: "POST", body });
export const put = <T,>(path: string, body?: unknown) => api<T>(path, { method: "PUT", body });
export const del = <T,>(path: string) => api<T>(path, { method: "DELETE" });

export async function upload<T>(file: File, params: Query = {}): Promise<T> {
  const fd = new FormData();
  fd.append("file", file);
  return api<T>("/api/v1/files", { method: "POST", body: fd, query: params });
}

export function errorMessage(e: unknown): string {
  if (e instanceof ApiError) {
    if (e.errors.length) return e.errors.map((x) => (x.field ? `${x.field}: ${x.message}` : x.message)).join("; ");
    return e.message;
  }
  if (e instanceof Error) return e.message;
  return "Something went wrong";
}
