import { useQuery } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router";
import { get } from "../../api/client";
import { Card, EmptyState, ErrorBox, PageHeader, Spinner } from "../../components/ui";

interface SearchHit {
  type: string;
  id: string;
  title: string;
  subtitle: string | null;
  link: string;
}

/** Global search: the server returns only records the user is authorized to see. */
export function SearchPage() {
  const [params] = useSearchParams();
  const q = params.get("q") ?? "";
  const res = useQuery({ queryKey: ["search", q], queryFn: () => get<SearchHit[]>("/api/v1/search", { q }), enabled: q.length >= 2 });
  const groups = new Map<string, SearchHit[]>();
  res.data?.forEach((h) => groups.set(h.type, [...(groups.get(h.type) ?? []), h]));
  return (
    <>
      <PageHeader title="Search" description={q ? `Results for “${q}”` : "Type at least two characters in the search box"} />
      {res.isLoading && <Spinner />}
      <ErrorBox error={res.error} />
      {res.data && res.data.length === 0 && <EmptyState title="No matches">Try a different name, email or number.</EmptyState>}
      <div className="stack">
        {[...groups.entries()].map(([type, hits]) => (
          <Card key={type} title={type} bodyless>
            <ul className="list">
              {hits.map((h) => (
                <li key={h.type + h.id}><Link to={h.link}>{h.title}</Link>{h.subtitle && <span className="subtle"> · {h.subtitle}</span>}</li>
              ))}
            </ul>
          </Card>
        ))}
      </div>
    </>
  );
}
