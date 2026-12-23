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
const loading = link ? openFileExport(link) : Promise.reject(new Error("INVALID_EXPORT_LINK"));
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
    void loading.then((value) => {
      if (!active) return;
      objectUrl = URL.createObjectURL(value);
      setFile(value); setUrl(objectUrl);
    }).catch(() => {
      if (active) setError("Ссылка недействительна, истекла или уже использована. Вернитесь в Mini App и подготовьте файл ещё раз.");
    });
    return () => { active = false; if (objectUrl) URL.revokeObjectURL(objectUrl); };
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
