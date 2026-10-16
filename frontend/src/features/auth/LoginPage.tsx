import { useState } from "react";
import { Link, Navigate, useNavigate, useSearchParams } from "react-router";
import { useAuth } from "../../auth/AuthProvider";
import { Button, ErrorBox, Field } from "../../components/ui";

export function LoginPage() {
  const { me, login, verifyOtp } = useAuth();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [code, setCode] = useState("");
  const [mfa, setMfa] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const next = params.get("next");
  const target = next && next.startsWith("/") && !next.startsWith("//") ? next : "/";

  if (me) return <Navigate to={target} replace />;

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      if (mfa) {
        await verifyOtp(code);
        navigate(target, { replace: true });
      } else {
        const res = await login(email, password);
        if (res.mfaRequired) setMfa(true);
        else navigate(target, { replace: true });
      }
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="auth-page">
      <div className="card auth-card">
        <div className="card-body stack">
          <div className="brand"><img src="/favicon.svg" alt="" /> College Portal</div>
          <h2>{mfa ? "Enter your sign-in code" : "Sign in"}</h2>
          <form className="stack" onSubmit={submit}>
            {!mfa ? (
              <>
                <Field label="Email" htmlFor="email">
                  <input id="email" className="input" type="email" autoComplete="username" required value={email} onChange={(e) => setEmail(e.target.value)} />
                </Field>
                <Field label="Password" htmlFor="password">
                  <input id="password" className="input" type="password" autoComplete="current-password" required value={password} onChange={(e) => setPassword(e.target.value)} />
                </Field>
              </>
            ) : (
              <Field label="6-digit code sent to your email" htmlFor="otp">
                <input id="otp" className="input" inputMode="numeric" autoComplete="one-time-code" maxLength={6} required value={code} onChange={(e) => setCode(e.target.value)} />
              </Field>
            )}
            <ErrorBox error={error} />
            <Button type="submit" variant="primary" loading={busy}>{mfa ? "Verify" : "Sign in"}</Button>
          </form>
          <div className="row-between">
            <Link to="/forgot-password">Forgot password?</Link>
          </div>
          <p className="subtle">Demo accounts use <code>@college.example</code> addresses (e.g. <code>admin</code>, <code>principal</code>, <code>hod.cse</code>, <code>anita.rao</code>) with the demo password from the setup guide.</p>
        </div>
      </div>
    </div>
  );
}
