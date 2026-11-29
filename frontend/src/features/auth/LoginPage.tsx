import { useRef, useState } from "react";
import { Link, Navigate, useNavigate, useSearchParams } from "react-router";
import { useQuery } from "@tanstack/react-query";
import { ArrowRight, CalendarCheck2, Eye, EyeOff, GraduationCap, KeyRound, Lock, Mail, Repeat2, ShieldCheck, Workflow } from "lucide-react";
import { get } from "../../api/client";
import { useAuth } from "../../auth/AuthProvider";
import { Button, ErrorBox } from "../../components/ui";

interface PublicInfo {
  collegeName: string;
  environment: string;
  demo: boolean;
}

/** Synthetic demo accounts (README). Offered only when the server reports a demo install. */
const DEMO_ACCOUNTS = [
  { login: "admin", role: "Administrator" },
  { login: "principal", role: "Principal" },
  { login: "hod.cse", role: "Head of department" },
  { login: "meera.nair", role: "Faculty" },
  { login: "aarav.kumar", role: "Student" },
  { login: "guardian", role: "Parent" },
];

const FEATURES = [
  { icon: CalendarCheck2, title: "Classes and attendance", text: "Timetables become sessions; attendance is one tap per student." },
  { icon: Workflow, title: "Approvals that route themselves", text: "Leave, permissions and purchases reach the right approver." },
  { icon: Repeat2, title: "No class left uncovered", text: "Substitutes are suggested the moment leave is requested." },
];

export function LoginPage() {
  const { me, login, verifyOtp } = useAuth();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [showPassword, setShowPassword] = useState(false);
  const [code, setCode] = useState("");
  const [mfa, setMfa] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const passwordRef = useRef<HTMLInputElement>(null);
  const info = useQuery({ queryKey: ["public-info"], queryFn: () => get<PublicInfo>("/api/v1/public/info"), staleTime: Infinity, retry: false });
  const next = params.get("next");
  const target = next && next.startsWith("/") && !next.startsWith("//") ? next : "/";
  const college = info.data?.collegeName ?? "College Portal";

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
    <div className="login">
      <section className="login-hero" aria-hidden="true">
        <div className="login-hero-inner">
          <div className="login-brand">
            <span className="brand-mark lg"><GraduationCap size={22} strokeWidth={2.2} /></span>
            <span>{college}</span>
          </div>
          <div className="login-pitch">
            <h2>Every part of the college day, in one place.</h2>
            <ul className="login-features">
              {FEATURES.map((f) => (
                <li key={f.title}>
                  <span className="feature-icon"><f.icon size={18} /></span>
                  <span><strong>{f.title}</strong><span>{f.text}</span></span>
                </li>
              ))}
            </ul>
          </div>
          <div className="login-hero-foot"><ShieldCheck size={14} /> Access is checked on every request, for every role.</div>
        </div>
      </section>

      <section className="login-panel">
        <div className="login-form-wrap">
          <div className="login-brand compact">
            <span className="brand-mark"><GraduationCap size={18} strokeWidth={2.2} /></span>
            <span>{college}</span>
          </div>
          <header className="login-head">
            <h1>{mfa ? "Check your email" : "Welcome back"}</h1>
            <p>{mfa ? "Enter the 6-digit code we sent to finish signing in." : "Sign in with your college email to continue."}</p>
          </header>

          <form className="login-form" onSubmit={submit} noValidate={false}>
            {!mfa ? (
              <>
                <div className="lfield">
                  <label htmlFor="email">Email</label>
                  <div className="input-icon">
                    <Mail size={17} aria-hidden="true" />
                    <input id="email" className="input" type="email" autoComplete="username" required placeholder="name@college.edu"
                      value={email} onChange={(e) => setEmail(e.target.value)} />
                  </div>
                </div>
                <div className="lfield">
                  <div className="lfield-row">
                    <label htmlFor="password">Password</label>
                    <Link to="/forgot-password" className="small-link">Forgot password?</Link>
                  </div>
                  <div className="input-icon">
                    <Lock size={17} aria-hidden="true" />
                    <input id="password" ref={passwordRef} className="input" type={showPassword ? "text" : "password"} autoComplete="current-password" required
                      value={password} onChange={(e) => setPassword(e.target.value)} />
                    <button type="button" className="reveal" aria-controls="password" aria-pressed={showPassword}
                      aria-label={showPassword ? "Hide characters" : "Show characters"} onClick={() => setShowPassword((s) => !s)}>
                      {showPassword ? <EyeOff size={17} /> : <Eye size={17} />}
                    </button>
                  </div>
                </div>
              </>
            ) : (
              <div className="lfield">
                <label htmlFor="otp">6-digit code sent to your email</label>
                <div className="input-icon">
                  <KeyRound size={17} aria-hidden="true" />
                  <input id="otp" className="input otp" inputMode="numeric" autoComplete="one-time-code" maxLength={6} required
                    value={code} onChange={(e) => setCode(e.target.value.replace(/\D/g, ""))} />
                </div>
              </div>
            )}
            <ErrorBox error={error} />
            <Button type="submit" variant="primary" className="login-submit" loading={busy}>
              {mfa ? "Verify" : "Sign in"} {!busy && <ArrowRight size={17} aria-hidden="true" />}
            </Button>
            {mfa && <button type="button" className="link-btn" onClick={() => { setMfa(false); setCode(""); }}>Use a different account</button>}
          </form>

          {info.data?.demo && !mfa && (
            <div className="demo-accounts">
              <div className="demo-accounts-head">Demo accounts <span>password from the setup guide</span></div>
              <div className="demo-chips">
                {DEMO_ACCOUNTS.map((a) => (
                  <button type="button" key={a.login} className="demo-chip" onClick={() => {
                    setEmail(`${a.login}@college.example`);
                    passwordRef.current?.focus();
                  }}>
                    <strong>{a.role}</strong><span>{a.login}</span>
                  </button>
                ))}
              </div>
            </div>
          )}
          <p className="login-foot">© {new Date().getFullYear()} {college}</p>
        </div>
      </section>
    </div>
  );
}
