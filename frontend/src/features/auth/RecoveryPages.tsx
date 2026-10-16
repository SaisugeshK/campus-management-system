import { useEffect, useState, type ReactNode } from "react";
import { Link, useSearchParams } from "react-router";
import { get, post } from "../../api/client";
import { Button, ErrorBox, Field, Spinner } from "../../components/ui";

function AuthShell({ title, children }: { title: string; children: ReactNode }) {
  useEffect(() => {
    document.title = `${title} · College Portal`;
  }, [title]);
  return (
    <div className="auth-page">
      <div className="card auth-card">
        <div className="card-body stack">
          <div className="brand"><img src="/favicon.svg" alt="" /> College Portal</div>
          <h2>{title}</h2>
          {children}
          <Link to="/login">Back to sign in</Link>
        </div>
      </div>
    </div>
  );
}

export function ForgotPasswordPage() {
  const [email, setEmail] = useState("");
  const [sent, setSent] = useState<string | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  return (
    <AuthShell title="Reset your password">
      {sent ? <div className="alert alert-success">{sent}</div> : (
        <form className="stack" onSubmit={async (e) => {
          e.preventDefault();
          setBusy(true);
          setError(null);
          try {
            const r = await post<{ message: string }>("/api/v1/auth/password-reset/request", { email });
            setSent(r.message);
          } catch (err) {
            setError(err);
          } finally {
            setBusy(false);
          }
        }}>
          <Field label="Email" htmlFor="email"><input id="email" className="input" type="email" required value={email} onChange={(e) => setEmail(e.target.value)} /></Field>
          <ErrorBox error={error} />
          <Button type="submit" variant="primary" loading={busy}>Send reset link</Button>
        </form>
      )}
    </AuthShell>
  );
}

function PasswordForm({ submitLabel, onSubmit }: { submitLabel: string; onSubmit: (password: string) => Promise<void> }) {
  const [password, setPassword] = useState("");
  const [confirm, setConfirm] = useState("");
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  return (
    <form className="stack" onSubmit={async (e) => {
      e.preventDefault();
      if (password !== confirm) {
        setError(new Error("Passwords do not match"));
        return;
      }
      setBusy(true);
      setError(null);
      try {
        await onSubmit(password);
      } catch (err) {
        setError(err);
      } finally {
        setBusy(false);
      }
    }}>
      <Field label="New password" htmlFor="pw" hint="At least 10 characters with letters and digits">
        <input id="pw" className="input" type="password" autoComplete="new-password" required value={password} onChange={(e) => setPassword(e.target.value)} />
      </Field>
      <Field label="Confirm password" htmlFor="pw2">
        <input id="pw2" className="input" type="password" autoComplete="new-password" required value={confirm} onChange={(e) => setConfirm(e.target.value)} />
      </Field>
      <ErrorBox error={error} />
      <Button type="submit" variant="primary" loading={busy}>{submitLabel}</Button>
    </form>
  );
}

export function ResetPasswordPage() {
  const [params] = useSearchParams();
  const token = params.get("token") ?? "";
  const [done, setDone] = useState(false);
  return (
    <AuthShell title="Choose a new password">
      {done ? <div className="alert alert-success">Password changed. You can now sign in.</div>
        : <PasswordForm submitLabel="Change password" onSubmit={async (password) => {
            await post("/api/v1/auth/password-reset/confirm", { token, password });
            setDone(true);
          }} />}
    </AuthShell>
  );
}

export function AcceptInvitationPage() {
  const [params] = useSearchParams();
  const token = params.get("token") ?? "";
  const [info, setInfo] = useState<{ email: string; displayName: string } | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [done, setDone] = useState(false);
  useEffect(() => {
    get<{ email: string; displayName: string }>("/api/v1/auth/invitations", { token }).then(setInfo).catch(setError);
  }, [token]);
  return (
    <AuthShell title="Activate your account">
      <ErrorBox error={error} />
      {!error && !info && <Spinner />}
      {done && <div className="alert alert-success">Your account is active. Sign in with your new password.</div>}
      {info && !done && (
        <>
          <p>Welcome, <strong>{info.displayName}</strong> ({info.email}). Choose a password to activate your account.</p>
          <PasswordForm submitLabel="Activate account" onSubmit={async (password) => {
            await post("/api/v1/auth/invitations/accept", { token, password });
            setDone(true);
          }} />
        </>
      )}
    </AuthShell>
  );
}

export function VerifyEmailPage() {
  const [params] = useSearchParams();
  const [state, setState] = useState<"working" | "ok" | unknown>("working");
  useEffect(() => {
    post("/api/v1/auth/verify-email", { token: params.get("token") ?? "" }).then(() => setState("ok")).catch((e) => setState(e));
  }, [params]);
  return (
    <AuthShell title="Verify email">
      {state === "working" && <Spinner />}
      {state === "ok" && <div className="alert alert-success">Your email address is verified.</div>}
      {state !== "working" && state !== "ok" && <ErrorBox error={state} />}
    </AuthShell>
  );
}
