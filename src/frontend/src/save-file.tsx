import React, { useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import { takeExportFragment, openFileExport } from "./file-export";
import { wipe } from "../../crypto-core/src/index";
import "@fontsource-variable/golos-text";
import "./save-file.css";

// Clear the capability/key from the address bar before starting any asynchronous operation.
let link: ReturnType<typeof takeExportFragment> | undefined;
try { link = takeExportFragment(location, history); } catch { /* invalid link */ }
// One request, even when React mounts again. No cookie or Telegram initData is transferred.
let loading: Promise<File> | undefined = link ? openFileExport(link) : Promise.reject(new Error("INVALID_EXPORT_LINK"));
void loading.catch(() => {});
window.addEventListener("pagehide", () => { if (link) wipe(link.key); });

function SaveFile() {
  const [file, setFile] = useState<File>();
  const [url, setUrl] = useState("");
  const [error, setError] = useState("");
  const [started, setStarted] = useState(false);
  useEffect(() => {
    let active = true;
    let objectUrl = "";
    function clearPage() {
      active = false;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
      setFile(undefined); setUrl("");
      setError("Вернитесь в Mini App и подготовьте новую ссылку для сохранения.");
    }
    window.addEventListener("pagehide", clearPage);
    void loading?.then((value) => {
      loading = undefined;
      if (!active) return;
      objectUrl = URL.createObjectURL(value);
      setFile(value); setUrl(objectUrl);
    }).catch(() => {
      loading = undefined;
      if (active) setError("Ссылка недействительна, истекла или уже использована. Вернитесь в Mini App и подготовьте файл ещё раз.");
    });
    return () => {
      active = false;
      window.removeEventListener("pagehide", clearPage);
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, []);
  return <main className="file-save"><div className="file-save__brand">MURA</div>
    <h1>Сохранить файл</h1>
    {error ? <p role="alert">{error}</p> : !file ? <p role="status">Готовим файл на этом устройстве…</p> : <>
      <p className="file-save__name">{file.name}</p>
      <a href={url} download={file.name} onClick={() => setStarted(true)}>Скачать файл</a>
      {started && <p role="status">Скачивание запрошено. Проверьте папку «Загрузки» в браузере.</p>}
      <p>После сохранения закройте эту вкладку. При её закрытии или обновлении потребуется новая ссылка из Mini App.</p>
    </>}
  </main>;
}
createRoot(document.getElementById("root")!).render(<SaveFile />);
