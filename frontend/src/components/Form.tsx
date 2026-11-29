import { useId, useMemo, useState, type ReactNode } from "react";
import { useQuery } from "@tanstack/react-query";
import { get, ApiError } from "../api/client";
import { Field } from "./ui";

export interface Option {
  value: string;
  label: string;
}

export interface OptionsSource {
  endpoint: string;
  query?: Record<string, string | number | boolean | undefined>;
  value?: string;
  label: string | ((row: any) => string);
}

export interface FieldDef {
  name: string;
  label: string;
  type?: "text" | "email" | "number" | "date" | "datetime" | "time" | "textarea" | "select" | "checkbox" | "money" | "password" | "multiselect" | "user";
  /** For type "user": restrict the directory search to holders of this role. */
  role?: string;
  required?: boolean;
  options?: Option[] | string[];
  optionsFrom?: OptionsSource;
  placeholder?: string;
  hint?: ReactNode;
  min?: number;
  max?: number;
  step?: number;
  maxLength?: number;
  span?: 2;
  hidden?: (values: Record<string, any>) => boolean;
  disabled?: boolean | ((values: Record<string, any>, editing: boolean) => boolean);
}

export function useOptions(src?: OptionsSource, enabled = true): Option[] {
  const { data } = useQuery({
    queryKey: ["options", src?.endpoint, src?.query],
    queryFn: () => get<any>(src!.endpoint, src!.query as any),
    enabled: !!src && enabled,
    staleTime: 60_000,
  });
  return useMemo(() => {
    if (!src || !data) return [];
    const rows: any[] = Array.isArray(data) ? data : data.items ?? [];
    return rows.map((r) => ({
      value: String(r[src.value ?? "id"]),
      label: typeof src.label === "function" ? src.label(r) : String(r[src.label]),
    }));
  }, [data, src]);
}

function normalizeOptions(o?: Option[] | string[]): Option[] {
  if (!o) return [];
  return o.map((x) => (typeof x === "string" ? { value: x, label: x.charAt(0) + x.slice(1).toLowerCase().replace(/_/g, " ") } : x));
}

export function FormField({ def, value, onChange, error, values, editing }: { def: FieldDef; value: any; onChange: (v: any) => void; error?: string; values: Record<string, any>; editing: boolean }) {
  const id = useId();
  const remote = useOptions(def.optionsFrom, def.type === "select" || def.type === "multiselect");
  const options = def.optionsFrom ? remote : normalizeOptions(def.options);
  const disabled = typeof def.disabled === "function" ? def.disabled(values, editing) : def.disabled;
  const common = { id, "aria-invalid": error ? true : undefined, disabled, required: def.required } as const;
  let input: ReactNode;
  switch (def.type) {
    case "textarea":
      input = <textarea className="textarea" {...common} value={value ?? ""} maxLength={def.maxLength} placeholder={def.placeholder} onChange={(e) => onChange(e.target.value)} />;
      break;
    case "select":
      input = (
        <select className="select" {...common} value={value ?? ""} onChange={(e) => onChange(e.target.value || null)}>
          <option value="">{def.required ? "Select…" : "—"}</option>
          {options.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
        </select>
      );
      break;
    case "multiselect":
      input = (
        <select className="select" multiple {...common} value={value ?? []} style={{ minHeight: 110 }}
                onChange={(e) => onChange(Array.from(e.target.selectedOptions).map((o) => o.value))}>
          {options.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
        </select>
      );
      break;
    case "checkbox":
      return (
        <div className={`field ${def.span === 2 ? "span-2" : ""}`}>
          <label className="checkbox" htmlFor={id}>
            <input type="checkbox" id={id} checked={!!value} disabled={disabled} onChange={(e) => onChange(e.target.checked)} />
            {def.label}
          </label>
          {def.hint && <span className="hint">{def.hint}</span>}
          {error && <span className="error">{error}</span>}
        </div>
      );
    case "number":
    case "money":
      input = <input className="input" type="number" {...common} value={value ?? ""} min={def.min} max={def.max} step={def.step ?? (def.type === "money" ? 0.01 : 1)}
                     onChange={(e) => onChange(e.target.value === "" ? null : Number(e.target.value))} />;
      break;
    case "datetime":
      input = <input className="input" type="datetime-local" {...common} value={value ?? ""} onChange={(e) => onChange(e.target.value)} />;
      break;
    case "user":
      input = <UserPicker id={id} value={value} onChange={onChange} role={def.role} invalid={!!error} disabled={!!disabled} />;
      break;
    default:
      input = <input className="input" type={def.type ?? "text"} {...common} value={value ?? ""} maxLength={def.maxLength} placeholder={def.placeholder}
                     min={def.min} max={def.max} onChange={(e) => onChange(e.target.value)} />;
  }
  return (
    <Field label={def.label + (def.required ? " *" : "")} hint={def.hint} error={error} htmlFor={id} className={def.span === 2 ? "span-2" : ""}>
      {input}
    </Field>
  );
}

interface DirectoryEntry {
  id: string;
  displayName: string;
  email: string;
}

/** Search-as-you-type person picker backed by the minimal user directory. Value is the user id. */
export function UserPicker({ id, value, onChange, role, invalid, disabled }: { id: string; value?: string | null; onChange: (v: string | null) => void; role?: string; invalid?: boolean; disabled?: boolean }) {
  const [text, setText] = useState("");
  const [open, setOpen] = useState(false);
  const [picked, setPicked] = useState<DirectoryEntry | null>(null);
  const results = useQuery({
    queryKey: ["directory", text, role],
    queryFn: () => get<DirectoryEntry[]>("/api/v1/users/directory", { q: text, role }),
    enabled: open && (text.trim().length >= 2 || !!role),
    staleTime: 30_000,
  });
  if (value && picked?.id === value) {
    return (
      <div className="row">
        <span className="badge badge-primary" style={{ fontSize: 13 }}>{picked.displayName} · {picked.email}</span>
        {!disabled && <button type="button" className="btn btn-sm btn-ghost" onClick={() => { setPicked(null); onChange(null); }}>Change</button>}
      </div>
    );
  }
  return (
    <div style={{ position: "relative" }}>
      <input id={id} className="input" placeholder={value ? "Selected — type to change" : "Type a name or email…"} value={text}
             aria-invalid={invalid || undefined} disabled={disabled} autoComplete="off" role="combobox" aria-expanded={open}
             onFocus={() => setOpen(true)} onBlur={() => setTimeout(() => setOpen(false), 150)}
             onChange={(e) => { setText(e.target.value); setOpen(true); }} />
      {open && results.data && results.data.length > 0 && (
        <ul className="popover list" role="listbox" style={{ top: 38, left: 0, right: "auto", width: "100%", maxHeight: 240, overflowY: "auto" }}>
          {results.data.map((u) => (
            <li key={u.id} role="option" aria-selected={u.id === value} style={{ cursor: "pointer" }}
                onMouseDown={(e) => { e.preventDefault(); setPicked(u); onChange(u.id); setText(""); setOpen(false); }}>
              <strong>{u.displayName}</strong> <span className="subtle">{u.email}</span>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

export function FormFields({ fields, values, setValues, errors, editing = false }: { fields: FieldDef[]; values: Record<string, any>; setValues: (v: Record<string, any>) => void; errors?: Record<string, string>; editing?: boolean }) {
  return (
    <div className="form-grid">
      {fields.filter((f) => !f.hidden?.(values)).map((f) => (
        <FormField key={f.name} def={f} value={values[f.name]} values={values} editing={editing} error={errors?.[f.name]}
                   onChange={(v) => setValues({ ...values, [f.name]: v })} />
      ))}
    </div>
  );
}

/** Client-side required check; the server validates again. */
export function validateRequired(fields: FieldDef[], values: Record<string, any>): Record<string, string> {
  const errors: Record<string, string> = {};
  for (const f of fields) {
    if (f.hidden?.(values) || !f.required || f.type === "checkbox") continue;
    const v = values[f.name];
    if (v === undefined || v === null || v === "" || (Array.isArray(v) && v.length === 0)) errors[f.name] = "Required";
  }
  return errors;
}

export function serverFieldErrors(e: unknown): Record<string, string> {
  const out: Record<string, string> = {};
  if (e instanceof ApiError) for (const fe of e.errors) if (fe.field) out[fe.field] = fe.message;
  return out;
}

/** Converts a datetime-local value (institution local time) to an ISO instant string. */
export function localToIso(v?: string | null): string | null {
  if (!v) return null;
  return new Date(v).toISOString();
}

export function isoToLocal(iso?: string | null): string {
  if (!iso) return "";
  const d = new Date(iso);
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}
