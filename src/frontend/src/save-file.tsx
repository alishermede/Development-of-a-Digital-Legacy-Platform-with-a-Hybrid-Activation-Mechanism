import React, { useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import { takeExportFragment, openFileExport } from "./file-export";
import { wipe } from "../../crypto-core/src/index";
import "@fontsource-variable/golos-text";
import "./save-file.css";

const kazakh = new URLSearchParams(location.search).get("lang") === "kk";
document.documentElement.lang = kazakh ? "kk" : "ru";
const copy = kazakh ? {
  title: "Файлды сақтау", loading: "Файлды осы құрылғыда дайындап жатырмыз…", download: "Файлды жүктеу",
  again: "Mini App-қа оралып, сақтау үшін жаңа сілтеме дайындаңыз.",
  invalid: "Сілтеме жарамсыз, мерзімі өткен немесе қолданылған. Mini App-қа оралып, файлды қайта дайындаңыз.",
  started: "Жүктеу сұралды. Браузердегі «Жүктеулер» бумасын тексеріңіз.",
  close: "Сақтағаннан кейін осы бетті жабыңыз. Оны жапқанда немесе жаңартқанда Mini App-тан жаңа сілтеме қажет болады.",
} : {
  title: "Сохранить файл", loading: "Готовим файл на этом устройстве…", download: "Скачать файл",
  again: "Вернитесь в Mini App и подготовьте новую ссылку для сохранения.",
  invalid: "Ссылка недействительна, истекла или уже использована. Вернитесь в Mini App и подготовьте файл ещё раз.",
  started: "Скачивание запрошено. Проверьте папку «Загрузки» в браузере.",
  close: "После сохранения закройте эту вкладку. При её закрытии или обновлении потребуется новая ссылка из Mini App.",
};
document.title = `${copy.title} | MURA`;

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
      setError(copy.again);
    }
    window.addEventListener("pagehide", clearPage);
    void loading?.then((value) => {
      loading = undefined;
      if (!active) return;
      objectUrl = URL.createObjectURL(value);
      setFile(value); setUrl(objectUrl);
    }).catch(() => {
      loading = undefined;
      if (active) setError(copy.invalid);
    });
    return () => {
      active = false;
      window.removeEventListener("pagehide", clearPage);
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, []);
  return <main className="file-save"><div className="file-save__brand">MURA</div>
    <h1>{copy.title}</h1>
    {error ? <p role="alert">{error}</p> : !file ? <p role="status">{copy.loading}</p> : <>
      <p className="file-save__name">{file.name}</p>
      <a href={url} download={file.name} onClick={() => setStarted(true)}>{copy.download}</a>
      {started && <p role="status">{copy.started}</p>}
      <p>{copy.close}</p>
    </>}
  </main>;
}
createRoot(document.getElementById("root")!).render(<SaveFile />);
