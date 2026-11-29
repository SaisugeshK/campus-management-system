import { Link } from "react-router";
import { EmptyState } from "../../components/ui";

export function NotFoundPage() {
  return <EmptyState title="Page not found" action={<Link to="/">Back to dashboard</Link>}>The page you were looking for doesn't exist or you don't have access.</EmptyState>;
}
