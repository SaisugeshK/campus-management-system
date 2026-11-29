import { useEffect, useState, type ReactNode } from "react";
import { Button, Dialog, ErrorBox } from "./ui";
import { FormFields, serverFieldErrors, validateRequired, type FieldDef } from "./Form";

/** Modal form driven by field definitions, with client-side required checks and server field errors. */
export function FormDialog({ title, open, onClose, fields, initial, onSubmit, submitLabel = "Save", editing = false, wide, intro }: {
  title: string; open: boolean; onClose: () => void; fields: FieldDef[]; initial?: Record<string, any>;
  onSubmit: (values: Record<string, any>) => Promise<unknown>; submitLabel?: string; editing?: boolean; wide?: boolean; intro?: ReactNode;
}) {
  const [values, setValues] = useState<Record<string, any>>(initial ?? {});
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (open) {
      setValues(initial ?? {});
      setErrors({});
      setError(null);
    }
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps

  const submit = async (e?: React.FormEvent) => {
    e?.preventDefault();
    const req = validateRequired(fields, values);
    setErrors(req);
    if (Object.keys(req).length) return;
    setBusy(true);
    setError(null);
    try {
      await onSubmit(values);
      onClose();
    } catch (err) {
      setErrors(serverFieldErrors(err));
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog title={title} open={open} onClose={onClose} wide={wide} footer={
      <>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="primary" loading={busy} onClick={() => submit()}>{submitLabel}</Button>
      </>
    }>
      <form onSubmit={submit} className="stack" noValidate>
        {intro}
        <FormFields fields={fields} values={values} setValues={setValues} errors={errors} editing={editing} />
        <ErrorBox error={error} />
        <button type="submit" hidden />
      </form>
    </Dialog>
  );
}
