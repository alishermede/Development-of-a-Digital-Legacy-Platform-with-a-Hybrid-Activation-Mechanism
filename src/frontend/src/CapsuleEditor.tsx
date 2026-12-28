import { useEffect, useState, type ComponentProps } from "react";
import type { CabinetApi, CapsuleView } from "./cabinet-api";
import { CapsuleEdit } from "./capsule-edit";
import { loadFailure } from "./capsule-edit-messages";
import { fileSize } from "./capsule-form";
import { CapsuleForm } from "./CapsuleForm";
import { Dialog } from "./components/Dialog";
import { Feedback } from "./components/Feedback";
import type { UnlockedOwner } from "./owner-api";

/**
 * «Изменить»: downloads and decrypts the capsule, then shows the form. While it is open the
 * automatic key update waits, because it would replace the version that is being edited.
 */
export function CapsuleEditor({
  client,
  owner,
  capsule,
  ...form
}: Omit<ComponentProps<typeof CapsuleForm>, "client" | "edit"> & {
  client: CabinetApi;
  owner: UnlockedOwner;
  capsule: Pick<CapsuleView, "id" | "title" | "sizeBytes">;
}) {
  const { paused, onClose } = form;
  const [edit, setEdit] = useState<CapsuleEdit>();
  const [error, setError] = useState("");
  const [attempt, setAttempt] = useState(0);
  const [received, setReceived] = useState(0);
  const total = capsule.sizeBytes ?? 0;
  useEffect(() => client.holdKeyUpdate(), [client]);
  useEffect(() => {
    // An update that was already running makes a new version first.
    if (paused || edit) return;
    const abort = new AbortController();
    setError("");
    setReceived(0);
    let shown = 0;
    CapsuleEdit.open(client, owner, capsule.id, {
      signal: abort.signal,
      onProgress: (bytes, all) => {
        // One render for each percent.
        const percent = Math.floor((bytes * 100) / all);
        if (abort.signal.aborted || (percent === shown && bytes < all)) return;
        shown = percent;
        setReceived(bytes);
      },
    }).then(
      async (opened) => {
        // Another tab may have added a person whom this page does not know yet. Without an
        // answer the form shows them as unknown.
        if (
          opened.unknownRecipients(form.persons).length &&
          !abort.signal.aborted
        )
          await Promise.resolve(form.refresh()).catch(() => {});
        if (!abort.signal.aborted) setEdit(opened);
      },
      (e) => {
        if (!abort.signal.aborted) setError(loadFailure(e));
      },
    );
    return () => abort.abort();
    // `edit` is only set here.
  }, [client, owner, capsule.id, paused, attempt]);
  if (edit) return <CapsuleForm {...form} client={client} edit={edit} />;
  const loaded = total > 0 && received >= total;
  return (
    <Dialog title="Изменить капсулу" onClose={() => onClose(!!error)}>
      <div className="capsule-loading">
        <p>{capsule.title}</p>
        {error ? (
          <Feedback error>{error}</Feedback>
        ) : (
          <>
            <p role="status">
              {paused
                ? "Кабинет обновляет ключи капсул. Форма откроется после этого."
                : loaded
                  ? "Расшифровываем на устройстве…"
                  : "Загружаем капсулу…"}
            </p>
            {!paused && total > 0 && (
              <>
                <progress
                  aria-label="Загрузка капсулы"
                  max={total}
                  value={Math.min(received, total)}
                />
                <p>
                  {fileSize(Math.min(received, total))} из {fileSize(total)}
                </p>
              </>
            )}
          </>
        )}
        <div className="dialog-actions">
          {error && (
            <button
              type="button"
              className="button primary"
              onClick={() => setAttempt((n) => n + 1)}
            >
              Попробовать снова
            </button>
          )}
          <button
            type="button"
            className="button secondary"
            onClick={() => onClose(!!error)}
          >
            {error ? "Закрыть" : "Отменить загрузку"}
          </button>
        </div>
      </div>
    </Dialog>
  );
}
