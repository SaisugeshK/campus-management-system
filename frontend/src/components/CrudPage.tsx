import { useMemo, useState, type ReactNode } from "react";
import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "react-router";
import { get, post, put } from "../api/client";
import type { Page } from "../api/types";
import { useAuth } from "../auth/AuthProvider";
import { DataTable, Pagination, type Column } from "./DataTable";
import { FormDialog } from "./FormDialog";
import { FormField, type FieldDef } from "./Form";
import { Button, Card, EmptyState, PageHeader } from "./ui";
import { useToast } from "./Toast";

export interface CrudConfig<T> {
  title: string;
  description?: ReactNode;
  endpoint: string;
  itemEndpoint?: (row: T) => string;
  columns: Column<T>[];
  fields?: FieldDef[];
  editFields?: FieldDef[];
  createPerm?: string | string[];
  editPerm?: string | string[];
  canEdit?: (row: T) => boolean;
  paged?: boolean;
  filters?: FieldDef[];
  search?: boolean;
  defaultSort?: string;
  defaultValues?: Record<string, any>;
  toForm?: (row: T) => Record<string, any>;
  toPayload?: (values: Record<string, any>, editing: T | null) => any;
  detailPath?: (row: T) => string;
  rowActions?: (row: T) => ReactNode;
  createLabel?: string;
  headerActions?: ReactNode;
  emptyText?: string;
  rowKey?: (row: T) => string;
  baseQuery?: Record<string, any>;
}

/** List/search/filter + create/edit screen for a REST resource, driven by configuration. */
export function CrudPage<T>({ config, embedded }: { config: CrudConfig<T>; embedded?: boolean }) {
  const { can } = useAuth();
  const toast = useToast();
  const qc = useQueryClient();
  const navigate = useNavigate();
  const [page, setPage] = useState(0);
  const [sort, setSort] = useState(config.defaultSort);
  const [filters, setFilters] = useState<Record<string, any>>({});
  const [q, setQ] = useState("");
  const [editing, setEditing] = useState<T | null>(null);
  const [creating, setCreating] = useState(false);

  const query = useMemo(() => ({
    ...config.baseQuery, ...filters, q: config.search ? q : undefined,
    page: config.paged ? page : undefined, size: config.paged ? 20 : undefined, sort: config.paged ? sort : undefined,
  }), [config.baseQuery, config.search, config.paged, filters, q, page, sort]);

  const list = useQuery({
    queryKey: [config.endpoint, query],
    queryFn: () => get<Page<T> | T[]>(config.endpoint, query),
    placeholderData: keepPreviousData,
  });
  const rows: T[] | undefined = list.data ? (Array.isArray(list.data) ? list.data : list.data.items) : undefined;
  const pageInfo = list.data && !Array.isArray(list.data) ? list.data : null;

  const canCreate = config.fields && config.createPerm !== undefined && can(config.createPerm);
  const canEditRow = (row: T) => !!(config.editFields ?? config.fields) && config.editPerm !== undefined && can(config.editPerm)
      && (config.canEdit ? config.canEdit(row) : true);
  const itemUrl = (row: T) => config.itemEndpoint ? config.itemEndpoint(row) : `${config.endpoint}/${(row as any).id}`;

  const columns: Column<T>[] = [...config.columns];
  if (config.rowActions || (config.editPerm && (config.editFields ?? config.fields))) {
    columns.push({
      key: "_actions", header: <span className="sr-only">Actions</span>, className: "nowrap",
      render: (row) => (
        <div className="row" onClick={(e) => e.stopPropagation()}>
          {config.rowActions?.(row)}
          {canEditRow(row) && <Button size="sm" onClick={() => setEditing(row)}>Edit</Button>}
        </div>
      ),
    });
  }

  const refresh = () => qc.invalidateQueries({ queryKey: [config.endpoint] });

  const body = (
    <Card bodyless>
      {(config.filters?.length || config.search) && (
        <div className="toolbar">
          {config.search && (
            <div className="field" style={{ flex: 1, minWidth: 200 }}>
              <label htmlFor="crud-search">Search</label>
              <input id="crud-search" className="input" type="search" value={q} placeholder="Search…"
                     onChange={(e) => { setQ(e.target.value); setPage(0); }} />
            </div>
          )}
          {config.filters?.map((f) => (
            <FormField key={f.name} def={f} value={filters[f.name]} values={filters} editing={false}
                       onChange={(v) => { setFilters({ ...filters, [f.name]: v }); setPage(0); }} />
          ))}
        </div>
      )}
      <DataTable columns={columns} rows={rows} loading={list.isLoading} error={list.error} retry={() => list.refetch()}
                 rowKey={config.rowKey ?? ((r: any) => r.id)} sort={sort} onSort={config.paged ? setSort : undefined}
                 onRowClick={config.detailPath ? (r) => navigate(config.detailPath!(r)) : undefined}
                 caption={config.title}
                 empty={<EmptyState title={config.emptyText ?? `No ${config.title.toLowerCase()} found`}
                                    action={canCreate ? <Button variant="primary" onClick={() => setCreating(true)}>{config.createLabel ?? "Add"}</Button> : undefined} />} />
      {pageInfo && <Pagination page={pageInfo.page} totalPages={pageInfo.totalPages} totalElements={pageInfo.totalElements} onPage={setPage} />}
    </Card>
  );

  return (
    <>
      {!embedded && (
        <PageHeader title={config.title} description={config.description} actions={
          <>
            {config.headerActions}
            {canCreate && <Button variant="primary" onClick={() => setCreating(true)}>{config.createLabel ?? "Add"}</Button>}
          </>
        } />
      )}
      {embedded && canCreate && (
        <div className="row" style={{ justifyContent: "flex-end", marginBottom: 8 }}>
          <Button variant="primary" size="sm" onClick={() => setCreating(true)}>{config.createLabel ?? "Add"}</Button>
        </div>
      )}
      {body}
      {config.fields && (
        <FormDialog title={config.createLabel ?? `Add ${config.title}`} open={creating} onClose={() => setCreating(false)}
                    fields={config.fields} initial={config.defaultValues}
                    onSubmit={async (v) => {
                      await post(config.endpoint, config.toPayload ? config.toPayload(v, null) : v);
                      toast("success", "Saved");
                      refresh();
                    }} />
      )}
      {(config.editFields ?? config.fields) && (
        <FormDialog title={`Edit`} open={!!editing} onClose={() => setEditing(null)} editing
                    fields={config.editFields ?? config.fields!}
                    initial={editing ? (config.toForm ? config.toForm(editing) : { ...(editing as any) }) : {}}
                    onSubmit={async (v) => {
                      await put(itemUrl(editing!), config.toPayload ? config.toPayload(v, editing) : v);
                      toast("success", "Saved");
                      refresh();
                    }} />
      )}
    </>
  );
}
