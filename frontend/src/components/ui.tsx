import { useEffect, useId, useRef, useState, type ButtonHTMLAttributes, type ReactNode } from "react";
import { humanize } from "../lib/format";
import { errorMessage } from "../api/client";

type Variant = "primary" | "danger" | "ghost" | "default";

export function Button({ variant = "default", size, loading, children, className, ...rest }:
  ButtonHTMLAttributes<HTMLButtonElement> & { variant?: Variant; size?: "sm"; loading?: boolean }) {
  const cls = ["btn", variant !== "default" ? `btn-${variant}` : "", size === "sm" ? "btn-sm" : "", className ?? ""].join(" ").trim();
  return (
    <button type="button" className={cls} disabled={loading || rest.disabled} aria-busy={loading || undefined} {...rest}>
      {loading && <span className="spinner" aria-hidden="true" style={{ width: 14, height: 14 }} />}
      {children}
    </button>
  );
}

export function Card({ title, actions, children, bodyless }: { title?: ReactNode; actions?: ReactNode; children: ReactNode; bodyless?: boolean }) {
  return (
    <section className="card">
      {(title || actions) && (
        <div className="card-header">
          {typeof title === "string" ? <h3>{title}</h3> : title}
          {actions && <div className="row">{actions}</div>}
        </div>
      )}
      {bodyless ? children : <div className="card-body">{children}</div>}
    </section>
  );
}

export function PageHeader({ title, description, actions, crumbs }: { title: string; description?: ReactNode; actions?: ReactNode; crumbs?: ReactNode }) {
  useEffect(() => {
    document.title = `${title} · College Portal`;
  }, [title]);
  return (
    <header className="page-header">
      <div>
        {crumbs && <div className="breadcrumbs">{crumbs}</div>}
        <h1>{title}</h1>
        {description && <p>{description}</p>}
      </div>
      {actions && <div className="row">{actions}</div>}
    </header>
  );
}

const TONES: Record<string, string> = {
  APPROVED: "success", ACTIVE: "success", PUBLISHED: "success", PAID: "success", COMPLETED: "success", PRESENT: "success",
  ACCEPTED: "success", ENROLLED: "success", SENT: "success", CONFIRMED: "success", ISSUED: "success", COVERED: "success",
  VERIFIED: "success", RETURNED_BOOK: "success", OPEN: "info", AVAILABLE: "success", CLOSED: "default",
  PENDING: "warning", SUBMITTED: "warning", WAITING: "default", UNDER_REVIEW: "warning", INVITED: "info", DRAFT: "default",
  RETURNED: "warning", PARTIAL: "warning", LATE: "warning", OFFERED: "info", SCHEDULED: "info", WAITLISTED: "warning",
  OVERDUE: "danger", REJECTED: "danger", SUSPENDED: "danger", CANCELLED: "default", REVOKED: "danger", ABSENT: "danger",
  UNCOVERED: "danger", FAILED: "danger", DEAD: "danger", EXPIRED: "default", NO_SHOW: "danger", WITHDRAWN: "default",
  EXCUSED: "info", SKIPPED: "default", LOCKED: "primary",
};

export function StatusBadge({ status }: { status?: string | null }) {
  if (!status) return <span className="badge">—</span>;
  const tone = TONES[status] ?? "default";
  return <span className={`badge ${tone !== "default" ? "badge-" + tone : ""}`}>{humanize(status)}</span>;
}

export function Badge({ tone, children }: { tone?: "success" | "warning" | "danger" | "info" | "primary"; children: ReactNode }) {
  return <span className={`badge ${tone ? "badge-" + tone : ""}`}>{children}</span>;
}

export function Spinner({ label = "Loading…" }: { label?: string }) {
  return (
    <div className="loading" role="status">
      <span className="spinner" aria-hidden="true" />
      <span>{label}</span>
    </div>
  );
}

export function EmptyState({ title, children, action }: { title: string; children?: ReactNode; action?: ReactNode }) {
  return (
    <div className="empty">
      <h3>{title}</h3>
      {children && <p>{children}</p>}
      {action && <div style={{ marginTop: 12 }}>{action}</div>}
    </div>
  );
}

export function ErrorBox({ error, retry }: { error: unknown; retry?: () => void }) {
  if (!error) return null;
  return (
    <div className="alert alert-danger" role="alert">
      <div className="row-between">
        <span>{errorMessage(error)}</span>
        {retry && <Button size="sm" onClick={retry}>Retry</Button>}
      </div>
    </div>
  );
}

export function Field({ label, hint, error, children, htmlFor, className }: { label: string; hint?: ReactNode; error?: string; children: ReactNode; htmlFor?: string; className?: string }) {
  return (
    <div className={`field ${className ?? ""}`}>
      <label htmlFor={htmlFor}>{label}</label>
      {children}
      {hint && !error && <span className="hint">{hint}</span>}
      {error && <span className="error" role="alert">{error}</span>}
    </div>
  );
}

export function Dialog({ title, open, onClose, children, footer, wide }: { title: string; open: boolean; onClose: () => void; children: ReactNode; footer?: ReactNode; wide?: boolean }) {
  const ref = useRef<HTMLDivElement>(null);
  const titleId = useId();
  useEffect(() => {
    if (!open) return;
    const prev = document.activeElement as HTMLElement | null;
    const first = ref.current?.querySelector<HTMLElement>("input, select, textarea, button:not([data-close])");
    first?.focus();
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    document.addEventListener("keydown", onKey);
    return () => {
      document.removeEventListener("keydown", onKey);
      prev?.focus();
    };
  }, [open, onClose]);
  if (!open) return null;
  return (
    <div className="dialog-backdrop" onMouseDown={(e) => e.target === e.currentTarget && onClose()}>
      <div className={`dialog ${wide ? "wide" : ""}`} role="dialog" aria-modal="true" aria-labelledby={titleId} ref={ref}>
        <div className="dialog-header">
          <h3 id={titleId}>{title}</h3>
          <Button variant="ghost" className="icon-btn" aria-label="Close" data-close onClick={onClose}>✕</Button>
        </div>
        <div className="dialog-body">{children}</div>
        {footer && <div className="dialog-footer">{footer}</div>}
      </div>
    </div>
  );
}

/** Button that asks for confirmation (optionally a reason) before running a destructive or important action. */
export function ConfirmButton({ label, title, message, confirmLabel = "Confirm", variant = "default", size, requireReason, reasonLabel = "Reason", onConfirm, disabled }: {
  label: ReactNode; title: string; message?: ReactNode; confirmLabel?: string; variant?: Variant; size?: "sm";
  requireReason?: boolean; reasonLabel?: string; onConfirm: (reason: string) => Promise<unknown> | unknown; disabled?: boolean;
}) {
  const [open, setOpen] = useState(false);
  const [reason, setReason] = useState("");
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<unknown>(null);
  const id = useId();
  const run = async () => {
    setBusy(true);
    setErr(null);
    try {
      await onConfirm(reason);
      setOpen(false);
      setReason("");
    } catch (e) {
      setErr(e);
    } finally {
      setBusy(false);
    }
  };
  return (
    <>
      <Button variant={variant} size={size} onClick={() => setOpen(true)} disabled={disabled}>{label}</Button>
      <Dialog title={title} open={open} onClose={() => setOpen(false)} footer={
        <>
          <Button onClick={() => setOpen(false)}>Cancel</Button>
          <Button variant={variant === "default" ? "primary" : variant} loading={busy} disabled={requireReason && !reason.trim()} onClick={run}>{confirmLabel}</Button>
        </>
      }>
        <div className="stack">
          {message && <div>{message}</div>}
          {requireReason && (
            <Field label={reasonLabel} htmlFor={id}>
              <textarea id={id} className="textarea" value={reason} onChange={(e) => setReason(e.target.value)} maxLength={1000} />
            </Field>
          )}
          <ErrorBox error={err} />
        </div>
      </Dialog>
    </>
  );
}

export function Tabs<T extends string>({ tabs, value, onChange }: { tabs: { id: T; label: ReactNode }[]; value: T; onChange: (id: T) => void }) {
  return (
    <div className="tabs" role="tablist">
      {tabs.map((t) => (
        <button key={t.id} role="tab" aria-selected={t.id === value} onClick={() => onChange(t.id)}>{t.label}</button>
      ))}
    </div>
  );
}

export function Details({ items }: { items: [ReactNode, ReactNode][] }) {
  return (
    <dl className="details">
      {items.map(([k, v], i) => (
        <div key={i} style={{ display: "contents" }}>
          <dt>{k}</dt>
          <dd>{v ?? "—"}</dd>
        </div>
      ))}
    </dl>
  );
}

export function Stat({ label, value, hint }: { label: string; value: ReactNode; hint?: ReactNode }) {
  return (
    <div className="card card-body stat">
      <span className="label">{label}</span>
      <span className="value">{value}</span>
      {hint && <span className="subtle">{hint}</span>}
    </div>
  );
}
