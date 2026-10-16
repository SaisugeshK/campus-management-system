import type { ReactNode } from "react";
import { Button, EmptyState, ErrorBox, Spinner } from "./ui";

export interface Column<T> {
  key: string;
  header: ReactNode;
  render?: (row: T) => ReactNode;
  className?: string;
  sortable?: boolean;
}

export function DataTable<T>({ columns, rows, loading, error, onRowClick, rowKey, empty, retry, sort, onSort, caption }: {
  columns: Column<T>[];
  rows?: T[];
  loading?: boolean;
  error?: unknown;
  onRowClick?: (row: T) => void;
  rowKey: (row: T) => string;
  empty?: ReactNode;
  retry?: () => void;
  sort?: string;
  onSort?: (sort: string) => void;
  caption?: string;
}) {
  if (error) return <div className="card-body"><ErrorBox error={error} retry={retry} /></div>;
  if (loading && !rows) return <Spinner />;
  if (!rows || rows.length === 0) return <>{empty ?? <EmptyState title="Nothing here yet" />}</>;
  const [sortKey, sortDir] = (sort ?? "").split(",");
  return (
    <div className="table-wrap">
      <table className="table">
        {caption && <caption className="sr-only">{caption}</caption>}
        <thead>
          <tr>
            {columns.map((c) => (
              <th key={c.key} scope="col" aria-sort={sortKey === c.key ? (sortDir === "desc" ? "descending" : "ascending") : undefined}>
                {c.sortable && onSort ? (
                  <button className="sort" onClick={() => onSort(sortKey === c.key && sortDir !== "desc" ? `${c.key},desc` : `${c.key},asc`)}>
                    {c.header} {sortKey === c.key ? (sortDir === "desc" ? "▼" : "▲") : ""}
                  </button>
                ) : c.header}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr key={rowKey(row)} className={onRowClick ? "clickable" : undefined}
                onClick={onRowClick ? () => onRowClick(row) : undefined}
                onKeyDown={onRowClick ? (e) => { if (e.key === "Enter") onRowClick(row); } : undefined}
                tabIndex={onRowClick ? 0 : undefined}>
              {columns.map((c) => (
                <td key={c.key} className={c.className}>{c.render ? c.render(row) : String((row as any)[c.key] ?? "—")}</td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export function Pagination({ page, totalPages, totalElements, onPage }: { page: number; totalPages: number; totalElements: number; onPage: (p: number) => void }) {
  if (totalElements === 0) return null;
  return (
    <nav className="pagination" aria-label="Pagination">
      <span>{totalElements} record{totalElements === 1 ? "" : "s"}</span>
      <div className="row">
        <Button size="sm" disabled={page <= 0} onClick={() => onPage(page - 1)}>Previous</Button>
        <span>Page {page + 1} of {Math.max(totalPages, 1)}</span>
        <Button size="sm" disabled={page + 1 >= totalPages} onClick={() => onPage(page + 1)}>Next</Button>
      </div>
    </nav>
  );
}
