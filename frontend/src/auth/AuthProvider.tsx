import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { ApiError, get, post, refreshCsrf } from "../api/client";
import type { Me } from "../api/types";
import { configureFormatting } from "../lib/format";

interface LoginResult {
  mfaRequired: boolean;
  me: Me | null;
}

interface AuthValue {
  me: Me | null;
  loading: boolean;
  login: (email: string, password: string) => Promise<LoginResult>;
  verifyOtp: (code: string) => Promise<void>;
  logout: () => Promise<void>;
  reload: () => Promise<void>;
  can: (permission: string | string[]) => boolean;
  hasRole: (...roles: string[]) => boolean;
}

const AuthContext = createContext<AuthValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [me, setMe] = useState<Me | null>(null);
  const [loading, setLoading] = useState(true);
  const qc = useQueryClient();

  const apply = useCallback((m: Me | null) => {
    setMe(m);
    if (m) configureFormatting(m.timezone || m.institutionTimezone, m.currency);
  }, []);

  const reload = useCallback(async () => {
    try {
      apply(await get<Me>("/api/v1/auth/me"));
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) apply(null);
      else throw e;
    }
  }, [apply]);

  useEffect(() => {
    reload().catch(() => apply(null)).finally(() => setLoading(false));
    const onExpired = () => apply(null);
    window.addEventListener("auth:expired", onExpired);
    return () => window.removeEventListener("auth:expired", onExpired);
  }, [reload, apply]);

  const value = useMemo<AuthValue>(() => {
    const perms = new Set(me?.permissions ?? []);
    const roles = new Set((me?.roles ?? []).map((r) => r.code));
    return {
      me,
      loading,
      reload,
      login: async (email, password) => {
        await refreshCsrf();
        const res = await post<LoginResult>("/api/v1/auth/login", { email, password });
        await refreshCsrf();
        if (res.me) {
          qc.clear();
          apply(res.me);
        }
        return res;
      },
      verifyOtp: async (code) => {
        const res = await post<LoginResult>("/api/v1/auth/login/otp", { code });
        await refreshCsrf();
        qc.clear();
        apply(res.me);
      },
      logout: async () => {
        try {
          await post("/api/v1/auth/logout");
        } finally {
          qc.clear();
          apply(null);
          await refreshCsrf();
        }
      },
      can: (p) => (Array.isArray(p) ? p.some((x) => perms.has(x)) : perms.has(p)),
      hasRole: (...codes) => codes.some((c) => roles.has(c)),
    };
  }, [me, loading, reload, qc, apply]);

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthValue {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error("useAuth outside AuthProvider");
  return ctx;
}

/** Renders children only when the user holds the permission (UI convenience; the server still enforces). */
export function Can({ perm, role, children, fallback = null }: { perm?: string | string[]; role?: string[]; children: ReactNode; fallback?: ReactNode }) {
  const { can, hasRole } = useAuth();
  const ok = (perm ? can(perm) : true) && (role ? hasRole(...role) : true);
  return <>{ok ? children : fallback}</>;
}
