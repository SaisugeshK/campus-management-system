import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { createBrowserRouter, Navigate, Outlet, RouterProvider, useLocation } from "react-router";
import { AuthProvider, useAuth } from "../auth/AuthProvider";
import { ToastProvider } from "../components/Toast";
import { Spinner } from "../components/ui";
import { ApiError } from "../api/client";
import { Layout } from "./Layout";
import { routes } from "./routes";
import { LoginPage } from "../features/auth/LoginPage";
import { ForgotPasswordPage, ResetPasswordPage, AcceptInvitationPage, VerifyEmailPage } from "../features/auth/RecoveryPages";
import { NotFoundPage } from "../features/misc/NotFoundPage";
import { VerifyCertificatePage } from "../features/certificates/CertificatePages";

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 15_000,
      refetchOnWindowFocus: false,
      retry: (count, err) => !(err instanceof ApiError && err.status < 500) && count < 2,
    },
  },
});

function RequireAuth() {
  const { me, loading } = useAuth();
  const location = useLocation();
  if (loading) return <Spinner label="Loading your workspace…" />;
  if (!me) return <Navigate to={`/login?next=${encodeURIComponent(location.pathname + location.search)}`} replace />;
  return <Outlet />;
}

const router = createBrowserRouter([
  { path: "/login", element: <LoginPage /> },
  { path: "/forgot-password", element: <ForgotPasswordPage /> },
  { path: "/reset-password", element: <ResetPasswordPage /> },
  { path: "/accept-invitation", element: <AcceptInvitationPage /> },
  { path: "/verify-email", element: <VerifyEmailPage /> },
  { path: "/verify/:code", element: <VerifyCertificatePage /> },
  {
    element: <RequireAuth />,
    children: [{ element: <Layout />, children: [...routes, { path: "*", element: <NotFoundPage /> }] }],
  },
]);

export function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <ToastProvider>
        <AuthProvider>
          <RouterProvider router={router} />
        </AuthProvider>
      </ToastProvider>
    </QueryClientProvider>
  );
}
