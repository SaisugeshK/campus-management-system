import { useRef, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { del, errorMessage, get, upload } from "../api/client";
import { fmtDateTime } from "../lib/format";
import { Button, ErrorBox } from "./ui";
import { useToast } from "./Toast";

export interface FileView {
  id: string;
  name: string;
  contentType: string;
  sizeBytes: number;
  createdAt: string;
  ownerId: string;
}

/** Lists files linked to a record; lets permitted users upload or remove them. Downloads go through the API. */
export function Attachments({ entityType, entityId, canUpload }: { entityType: string; entityId: string; canUpload?: boolean }) {
  const qc = useQueryClient();
  const toast = useToast();
  const input = useRef<HTMLInputElement>(null);
  const [busy, setBusy] = useState(false);
  const key = ["files", entityType, entityId];
  const files = useQuery({ queryKey: key, queryFn: () => get<FileView[]>("/api/v1/files", { entityType, entityId }) });

  const onPick = async (f?: File) => {
    if (!f) return;
    setBusy(true);
    try {
      await upload(f, { entityType, entityId });
      toast("success", `Uploaded ${f.name}`);
      qc.invalidateQueries({ queryKey: key });
    } catch (e) {
      toast("error", errorMessage(e));
    } finally {
      setBusy(false);
      if (input.current) input.current.value = "";
    }
  };

  return (
    <div className="stack">
      <ErrorBox error={files.error} />
      {files.data && files.data.length === 0 && <p className="muted">No attachments.</p>}
      <ul className="list">
        {files.data?.map((f) => (
          <li key={f.id} className="row-between">
            <span>
              <a href={`/api/v1/files/${f.id}/content`}>{f.name}</a>{" "}
              <span className="subtle">{Math.ceil(f.sizeBytes / 1024)} KB · {fmtDateTime(f.createdAt)}</span>
            </span>
            {canUpload && (
              <Button size="sm" variant="ghost" onClick={async () => {
                try { await del(`/api/v1/files/${f.id}`); qc.invalidateQueries({ queryKey: key }); } catch (e) { toast("error", errorMessage(e)); }
              }}>Remove</Button>
            )}
          </li>
        ))}
      </ul>
      {canUpload && (
        <div>
          <input ref={input} type="file" hidden accept=".pdf,.png,.jpg,.jpeg,.docx,.xlsx,.csv,.txt" onChange={(e) => onPick(e.target.files?.[0])} aria-label="Choose file" />
          <Button size="sm" loading={busy} onClick={() => input.current?.click()}>Upload file</Button>
          <span className="subtle" style={{ marginLeft: 8 }}>PDF, images, Office, CSV or text · max 10 MB</span>
        </div>
      )}
    </div>
  );
}
