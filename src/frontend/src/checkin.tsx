import { CheckInClient } from "./checkin-api";
import React, { useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import { OwnerApi, ApiError } from "./owner-api";
import type { components } from "./api.generated";
import { BrandMark } from "./components/BrandMark";
import { LegacyLetter } from "./components/LegacyLetter";
import { Feedback } from "./components/Feedback";
import { LanguagePicker } from "./components/LanguagePicker";
import { useTranslation } from "react-i18next";
import { tr } from "./i18n";
import "@fontsource-variable/golos-text";
import "./styles.css";
import "./visual.css";
import "./mini.css";
import "./mini-design.css";
import "./editorial-design.css";
const raw = location.hash.slice(1);
const token = /^[A-Za-z0-9_-]{1,256}$/.test(raw) ? raw : "";
if (location.hash)
  history.replaceState(history.state, "", location.pathname + location.search);
const api = new OwnerApi();
const checkins = new CheckInClient(token, api);
function CheckIn() {
  const { i18n } = useTranslation();
  const [page, setPage] = useState<components["schemas"]["CheckInPage"]>();
  const [busy, setBusy] = useState(false),
    [message, setMessage] = useState(""),
    [answered, setAnswered] = useState(false);
  const [next, setNext] = useState("");
  async function load() {
    if (!token) {
      setMessage("Ссылка недействительна.");
      return;
    }
    setBusy(true);
    try {
      setPage(await checkins.load());
      setMessage("");
    } catch (e) {
      setPage(undefined);
      setMessage(
        e instanceof ApiError && e.status === 410
          ? "Ссылка устарела или уже использована."
          : "Не удалось загрузить проверку. Попробуйте обновить страницу.",
      );
    } finally {
      setBusy(false);
    }
  }
  useEffect(() => {
    void load();
  }, []);
  return (
    <main className="mini-shell checkin-shell">
      <header className="mini-brand">
        <a className="mini-home" href="./">
          <BrandMark />
        </a>
        <LanguagePicker />
      </header>
      <section className="mini-card checkin-card">
        <div className="checkin-art" aria-hidden="true">
          <LegacyLetter />
        </div>
        <h1>{tr("Вы на связи?")}</h1>
        {page && (
          <>
            <p className="checkin-owner">{page.ownerName}</p>
            <p>
              {tr(
                "Нажмите кнопку, чтобы подтвердить, что передавать капсулы пока не нужно.",
              )}
            </p>
            <button
              disabled={busy || answered}
              onClick={async () => {
                setBusy(true);
                try {
                  const result = await checkins.answer();
                  setNext(result.nextCheckInAt);
                  setAnswered(true);
                  setMessage("Ответ сохранён.");
                } catch (e) {
                  setMessage(
                    e instanceof ApiError && e.status === 410
                      ? "Ссылка устарела или уже использована."
                      : "Сервер не подтвердил ответ. Обновите состояние перед повторной попыткой.",
                  );
                } finally {
                  setBusy(false);
                }
              }}
            >
              {tr("Со мной всё хорошо")}
            </button>
          </>
        )}
        {!answered && (
          <button
            className="mini-secondary"
            disabled={busy || !token}
            onClick={load}
          >
            {tr("Обновить")}
          </button>
        )}
        {message && <Feedback error={!answered}>{tr(message)}</Feedback>}
        {next && (
          <p>
            {tr("Следующая проверка:")}{" "}
            {new Date(next).toLocaleString(
              i18n.language === "kk" ? "kk-KZ" : "ru-RU",
            )}
          </p>
        )}
      </section>
    </main>
  );
}
createRoot(document.getElementById("root")!).render(<CheckIn />);
