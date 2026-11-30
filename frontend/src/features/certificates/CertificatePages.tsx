import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useParams } from "react-router";
import { BadgeCheck, Printer, ShieldX } from "lucide-react";
import { get, post } from "../../api/client";
import { DataTable } from "../../components/DataTable";
import { FormDialog } from "../../components/FormDialog";
import { Badge, Button, Card, ConfirmButton, EmptyState, ErrorBox, PageHeader, Spinner, StatusBadge, Tabs } from "../../components/ui";
import { useToast } from "../../components/Toast";
import { fmtDate, fmtDateTime, fmtMoney, fmtNumber } from "../../lib/format";

interface RequestView {
  id: string; studentId: string; studentName: string; rollNo: string; certType: string; purpose: string; copies: number; status: string;
  decisionNote: string | null; createdAt: string; decidedAt: string | null; approvalRequestId: string | null; certificateId: string | null;
  serialNo: string | null; canIssue: boolean; canReject: boolean; canCancel: boolean; outstandingFees: number | null;
}
interface TranscriptLine { termName: string; subjectCode: string; subjectName: string; credits: number; grade: string; gradePoint: number; passed: boolean }
interface CertificateView {
  id: string; certType: string; serialNo: string; verificationCode: string; status: string; issuedAt: string; issuedByName: string;
  revokedAt: string | null; revokeReason: string | null; canRevoke: boolean;
  content: { college: string; studentName: string; rollNo: string; admissionNo: string; admissionDate: string; program: string; batch: string; department: string;
    currentSemester: number; purpose: string; issuedOn: string; cgpa?: number | null; earnedCredits?: number; lines?: TranscriptLine[]; leavingDate?: string; conduct?: string };
}
interface Verification { serialNo: string; certType: string; status: string; studentName: string; program: string; issuedOn: string; revokedOn: string | null }

const TYPES: Record<string, string> = { BONAFIDE: "Bonafide certificate", TRANSCRIPT: "Transcript", TRANSFER: "Transfer certificate" };

export function MyCertificatesPage() {
  const qc = useQueryClient();
  const toast = useToast();
  const [requesting, setRequesting] = useState(false);
  const q = useQuery({ queryKey: ["my-certificates"], queryFn: () => get<RequestView[]>("/api/v1/certificates/requests/mine") });
  const refresh = () => qc.invalidateQueries({ queryKey: ["my-certificates"] });
  return (
    <>
      <PageHeader title="My certificates" description="Request bonafide certificates, transcripts and transfer certificates; view and print issued ones."
        actions={<Button variant="primary" onClick={() => setRequesting(true)}>Request a certificate</Button>} />
      <Card bodyless>
        <DataTable rows={q.data ?? []} loading={q.isLoading} error={q.error} rowKey={(r) => r.id} empty={<EmptyState title="No requests yet" />} columns={[
          { key: "type", header: "Certificate", render: (r) => TYPES[r.certType] },
          { key: "purpose", header: "Purpose", render: (r) => r.purpose },
          { key: "date", header: "Requested", render: (r) => fmtDate(r.createdAt.slice(0, 10)) },
          { key: "status", header: "Status", render: (r) => <><StatusBadge status={r.status} />{r.decisionNote && <span className="muted small"> {r.decisionNote}</span>}</> },
          { key: "x", header: "", render: (r) => <div className="row">
            {r.certificateId && <Link className="btn btn-sm" to={`/certificates/view/${r.certificateId}`}>View {r.serialNo}</Link>}
            {r.canCancel && <ConfirmButton size="sm" label="Cancel" title="Cancel this request?" onConfirm={async () => { await post(`/api/v1/certificates/requests/${r.id}/cancel`, {}); refresh(); }} />}
          </div> },
        ]} />
      </Card>
      <FormDialog title="Request a certificate" open={requesting} onClose={() => setRequesting(false)} submitLabel="Request"
        intro={<p className="muted small">Transfer certificates need office and principal approval, and all fees must be paid before they are issued.</p>}
        fields={[
          { name: "certType", label: "Certificate", type: "select", required: true, options: Object.entries(TYPES).map(([value, label]) => ({ value, label })) },
          { name: "copies", label: "Copies", type: "number", min: 1, max: 5 },
          { name: "purpose", label: "Purpose", type: "textarea", required: true, span: 2 },
        ]}
        initial={{ certType: "BONAFIDE", copies: 1 }}
        onSubmit={async (v) => { await post("/api/v1/certificates/requests", { ...v, copies: Number(v.copies || 1) }); toast("success", "Requested"); refresh(); }} />
    </>
  );
}

export function CertificateQueuePage() {
  const qc = useQueryClient();
  const toast = useToast();
  const [tab, setTab] = useState<"open" | "ISSUED" | "REJECTED">("open");
  const q = useQuery({ queryKey: ["certificate-queue", tab], queryFn: () => get<RequestView[]>("/api/v1/certificates/requests", tab === "open" ? {} : { status: tab }) });
  const refresh = () => qc.invalidateQueries({ queryKey: ["certificate-queue"] });
  return (
    <>
      <PageHeader title="Certificate requests" description="Issue bonafide certificates and transcripts; transfer certificates can be issued once approved and fees are settled." />
      <Tabs value={tab} onChange={setTab} tabs={[{ id: "open", label: "Waiting" }, { id: "ISSUED", label: "Issued" }, { id: "REJECTED", label: "Rejected" }]} />
      <Card bodyless>
        <DataTable rows={q.data ?? []} loading={q.isLoading} error={q.error} rowKey={(r) => r.id} empty={<EmptyState title="Nothing here" />} columns={[
          { key: "student", header: "Student", render: (r) => <>{r.studentName}<span className="muted small"> · {r.rollNo}</span></> },
          { key: "type", header: "Certificate", render: (r) => <>{TYPES[r.certType]}{r.copies > 1 && <span className="muted small"> ×{r.copies}</span>}</> },
          { key: "purpose", header: "Purpose", render: (r) => r.purpose },
          { key: "date", header: "Requested", render: (r) => fmtDateTime(r.createdAt) },
          { key: "status", header: "Status", render: (r) => <><StatusBadge status={r.status} />{r.outstandingFees !== null && r.outstandingFees > 0 && <> <Badge tone="danger">Dues {fmtMoney(r.outstandingFees)}</Badge></>}</> },
          { key: "x", header: "", render: (r) => <div className="row">
            {r.approvalRequestId && r.status === "IN_APPROVAL" && <Link className="btn btn-sm" to={`/approvals/${r.approvalRequestId}`}>Approval</Link>}
            {r.canIssue && <Button size="sm" variant="primary" onClick={async () => { const x = await post<RequestView>(`/api/v1/certificates/requests/${r.id}/issue`, {}); toast("success", `Issued ${x.serialNo}`); refresh(); }}>Issue</Button>}
            {r.canReject && <ConfirmButton size="sm" variant="danger" label="Reject" title="Reject this request?" requireReason reasonLabel="Reason (shown to the student)"
              onConfirm={async (note) => { await post(`/api/v1/certificates/requests/${r.id}/reject`, { note }); refresh(); }} />}
            {r.certificateId && <Link className="btn btn-sm" to={`/certificates/view/${r.certificateId}`}>{r.serialNo}</Link>}
          </div> },
        ]} />
      </Card>
    </>
  );
}

export function CertificateViewPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ["certificate", id], queryFn: () => get<CertificateView>(`/api/v1/certificates/${id}`) });
  if (q.isLoading) return <Spinner />;
  if (q.error) return <ErrorBox error={q.error} retry={q.refetch} />;
  const c = q.data!;
  const x = c.content;
  const verifyUrl = `${window.location.origin}/verify/${c.verificationCode}`;
  return (
    <>
      <PageHeader title={`${TYPES[c.certType]} ${c.serialNo}`} crumbs={<Link to="/certificates">Certificates</Link>}
        description={<>Issued {fmtDateTime(c.issuedAt)} by {c.issuedByName} · <StatusBadge status={c.status} /></>}
        actions={<>
          <Button onClick={() => window.print()}><Printer size={16} aria-hidden="true" /> Print</Button>
          {c.canRevoke && <ConfirmButton variant="danger" label="Revoke" title="Revoke this certificate?" requireReason confirmLabel="Revoke"
            message="Verification will show it as revoked. This cannot be undone." onConfirm={async (reason) => { await post(`/api/v1/certificates/${id}/revoke`, { reason }); qc.invalidateQueries({ queryKey: ["certificate", id] }); }} />}
        </>} />
      {c.status === "REVOKED" && <p className="alert alert-danger">Revoked {fmtDateTime(c.revokedAt)}: {c.revokeReason}</p>}
      <article className="certificate">
        <header>
          <h2>{x.college}</h2>
          <h3>{TYPES[c.certType]}</h3>
          <p className="muted small">Serial {c.serialNo} · {fmtDate(x.issuedOn)}</p>
        </header>
        {c.certType === "BONAFIDE" && <p>This is to certify that <strong>{x.studentName}</strong> (roll no. {x.rollNo}, admission no. {x.admissionNo}) is a bonafide student of
          this institution, studying in semester {x.currentSemester} of the <strong>{x.program}</strong> programme ({x.batch}), {x.department}. This certificate is issued for: {x.purpose}.</p>}
        {c.certType === "TRANSFER" && <p>This is to certify that <strong>{x.studentName}</strong> (roll no. {x.rollNo}, admission no. {x.admissionNo}) was a student of the
          {" "}<strong>{x.program}</strong> programme from {fmtDate(x.admissionDate)} to {fmtDate(x.leavingDate)}. All dues to the institution are cleared. Conduct: {x.conduct}. Reason for leaving: {x.purpose}.</p>}
        {c.certType === "TRANSCRIPT" && <>
          <p><strong>{x.studentName}</strong> · {x.rollNo} · {x.program} ({x.batch})</p>
          <table className="table">
            <thead><tr><th>Semester</th><th>Code</th><th>Subject</th><th>Credits</th><th>Grade</th><th>Points</th></tr></thead>
            <tbody>{(x.lines ?? []).map((l) => <tr key={l.subjectCode}><td>{l.termName}</td><td>{l.subjectCode}</td><td>{l.subjectName}</td><td>{fmtNumber(l.credits, 1)}</td><td>{l.grade}</td><td>{fmtNumber(l.gradePoint, 1)}</td></tr>)}</tbody>
          </table>
          <p>Credits earned: <strong>{fmtNumber(x.earnedCredits ?? 0, 1)}</strong> · CGPA: <strong>{x.cgpa !== null && x.cgpa !== undefined ? fmtNumber(x.cgpa, 2) : "—"}</strong></p>
        </>}
        <footer className="muted small">Verify this certificate at {verifyUrl} (code {c.verificationCode}).</footer>
      </article>
    </>
  );
}

/** Public page (no sign-in): confirms a certificate's validity with minimal data. */
export function VerifyCertificatePage() {
  const { code } = useParams();
  const q = useQuery({ queryKey: ["verify", code], queryFn: () => get<Verification>(`/api/v1/public/certificates/verify/${code}`), retry: false });
  return (
    <div className="auth-page">
      <div className="card auth-card">
        <div className="card-body stack">
          <div className="brand"><img src="/favicon.svg" alt="" /> Certificate verification</div>
          {q.isLoading ? <Spinner /> : q.error ? <p className="alert alert-danger">No certificate matches this code.</p> : (
            <>
              {q.data!.status === "VALID"
                ? <p className="alert alert-success"><BadgeCheck size={16} aria-hidden="true" /> This certificate is genuine and valid.</p>
                : <p className="alert alert-danger"><ShieldX size={16} aria-hidden="true" /> This certificate was revoked on {fmtDate(q.data!.revokedOn)}.</p>}
              <dl className="details">
                <dt>Certificate</dt><dd>{TYPES[q.data!.certType]} {q.data!.serialNo}</dd>
                <dt>Student</dt><dd>{q.data!.studentName}</dd>
                <dt>Programme</dt><dd>{q.data!.program}</dd>
                <dt>Issued</dt><dd>{fmtDate(q.data!.issuedOn)}</dd>
              </dl>
            </>
          )}
          <Link to="/login">Sign in</Link>
        </div>
      </div>
    </div>
  );
}
