import { useEffect, useMemo, useState } from "react";
import { Download, Image } from "lucide-react";
import type { CapsuleBundle } from "../../../crypto-core/src/index";
import { downloadName, imageMime } from "../file-transfer";
import { tr } from "../i18n";
import "./DecryptedFile.css";

export function DecryptedFile({
  file,
}: {
  file: CapsuleBundle["files"][number];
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
  useEffect(() => {
    const link = URL.createObjectURL(nativeFile);
    setUrl(link);
    return () => URL.revokeObjectURL(link);
  }, [nativeFile]);
  async function save() {
    setNotice("");
    if (navigator.canShare?.({ files: [nativeFile] }) && navigator.share) {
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
        <button type="button" onClick={() => void save()} disabled={!url}>
          <Download size={18} aria-hidden="true" />
          {tr("Сохранить файл")}
        </button>
      </div>
      {preview && url && <img src={url} alt={file.name} />}
      {notice && <p role="status">{notice}</p>}
    </div>
  );
}
