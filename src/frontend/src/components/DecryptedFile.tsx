import { useEffect, useMemo, useRef, useState } from "react";
import { Download, Image } from "lucide-react";
import type { CapsuleBundle } from "../../../crypto-core/src/index";
import { downloadName, imageMime } from "../file-transfer";
import { tr } from "../i18n";
import type { PreparedExport } from "../file-export";
import "./DecryptedFile.css";

export function DecryptedFile({
  file,
  browserExport,
  openBrowser,
}: {
  file: CapsuleBundle["files"][number];
  browserExport?: (signal: AbortSignal) => Promise<PreparedExport>;
  openBrowser?: (url: string) => void;
}) {
  const mime = imageMime(file.data);
  const nativeFile = useMemo(
    () =>
      new File([file.data], downloadName(file.name), {
        type: mime ?? "application/octet-stream",
      }),
    [file, mime],
  );
  const [url, setUrl] = useState("");
  const [preview, setPreview] = useState(false);
  const [notice, setNotice] = useState("");
  const [prepared, setPrepared] = useState<PreparedExport>();
  const [preparing, setPreparing] = useState(false);
  const pending = useRef<AbortController>();
  useEffect(() => {
    const link = URL.createObjectURL(nativeFile);
    setUrl(link);
    return () => { URL.revokeObjectURL(link); pending.current?.abort(); };
  }, [nativeFile]);
  async function prepareBrowser() {
    if (!browserExport || pending.current) return;
    const abort = new AbortController();
    pending.current = abort;
    setPreparing(true);
    setNotice("");
    try {
      const ticket = await browserExport(abort.signal);
      if (!abort.signal.aborted) {
        setPrepared(ticket);
        setNotice(tr("Файл подготовлен. Откройте браузер для сохранения. Ссылка действует 5 минут и открывается один раз."));
      }
    } catch {
      if (!abort.signal.aborted)
        setNotice(tr("Не удалось подготовить файл для браузера. Проверьте соединение и попробуйте снова."));
    } finally {
      if (!abort.signal.aborted) setPreparing(false);
      pending.current = undefined;
    }
  }
  function launchBrowser() {
    if (!prepared || !openBrowser) return;
    if (Date.parse(prepared.expiresAt) <= Date.now()) {
      setPrepared(undefined);
      setNotice(tr("Ссылка истекла. Подготовьте файл ещё раз."));
      return;
    }
    try { openBrowser(prepared.url); }
    catch { setNotice(tr("Не удалось открыть браузер. Попробуйте ещё раз.")); }
  }
  async function save() {
    setNotice("");
    if (prepared) { launchBrowser(); return; }
    let canShare = false;
    try { canShare = !!navigator.canShare?.({ files: [nativeFile] }); } catch { /* browser declines */ }
    if (canShare && navigator.share) {
      try {
        await navigator.share({ files: [nativeFile] });
        return;
      } catch (error) {
        if (error instanceof DOMException && error.name === "AbortError")
          return;
        setNotice(
          tr(
            "Системное меню недоступно. Попробуйте открыть изображение или скачать файл.",
          ),
        );
      }
    }
    // Android Telegram does not reliably implement blob downloads. Use the real browser,
    // transporting only a separately encrypted, short-lived copy of the selected file.
    if (browserExport) { await prepareBrowser(); return; }
    const link = document.createElement("a");
    link.href = url;
    link.download = nativeFile.name;
    document.body.append(link);
    link.click();
    link.remove();
    // Keep the URL alive while this decrypted panel is open; iOS may consume it asynchronously.
    if (mime)
      setNotice(
        tr("Если открылось изображение, удерживайте его для сохранения."),
      );
  }
  return (
    <div className="decrypted-file">
      <strong>{file.name}</strong>
      <div className="decrypted-file__actions">
        {mime && (
          <button
            type="button"
            onClick={() => setPreview(!preview)}
            disabled={!url}
          >
            <Image size={18} aria-hidden="true" />
            {tr(preview ? "Скрыть изображение" : "Открыть изображение")}
          </button>
        )}
        <button type="button" onClick={() => void save()} disabled={!url || preparing} aria-busy={preparing}>
          <Download size={18} aria-hidden="true" />
          {tr(preparing ? "Подготавливаем файл…" : prepared ? "Открыть браузер и сохранить" : "Сохранить файл")}
        </button>
        {browserExport && !prepared && (
          <button type="button" disabled={preparing} onClick={() => void prepareBrowser()}>
            {tr("Сохранить через браузер")}
          </button>
        )}
      </div>
      {preview && url && <img src={url} alt={file.name} />}
      {notice && <p role="status">{notice}</p>}
    </div>
  );
}
