import { useEffect, useState } from "react";
import { ShieldCheck } from "lucide-react";
import { tr } from "./i18n";
import { MiniError, miniMessage } from "./mini-api";
import { ApiError } from "./owner-api";

/** The key check that a button of the bot asks for (FR-TRU-07). */
export type KeyCheck =
  | { status: "running" | "lost" | "none" }
  /** stay: the person did something meanwhile or an error is on the screen, so no countdown. */
  | { status: "passed"; stay?: boolean }
  | { status: "failed"; error: unknown };

/** Long enough to read two short sentences; counted only while the page is visible. */
export const CLOSE_AFTER_MS = 5000;

/**
 * Why the key itself is not usable on this phone, or "" when only the check did not finish
 * (no connection, no answer of the storage): then a loss must not be suggested.
 */
export function keyFault(error: unknown): string {
  const code =
    error instanceof ApiError
      ? error.code
      : error instanceof MiniError
        ? error.message
        : "";
  if (code === "KEY_MISSING") return "На этом телефоне нет вашего ключа.";
  // PENDING_*: the remainder of a replacement, not the key.
  if (
    code === "KEY_CORRUPT" &&
    (error as MiniError).diagnostic?.startsWith("KEY_")
  )
    return "Ключ, сохранённый на этом телефоне, повреждён.";
  if (code === "KEY_MISMATCH" || code === "KEY_CHECK_FAILED")
    return "Ключ на этом телефоне не подходит к зарегистрированному.";
  return "";
}

export function MiniKeyCheck({
  check,
  busy,
  canReport,
  waiting,
  close,
  onRetry,
  onLost,
}: {
  check: KeyCheck;
  busy: boolean;
  /** The key section with the report of a loss is on the screen. */
  canReport: boolean;
  /** An invitation or a request on the screen waits for the person. */
  waiting: boolean;
  /** Missing in a client that cannot close the Mini App. */
  close?: () => void;
  onRetry: () => void;
  onLost: () => void;
}) {
  const fault = check.status === "failed" ? keyFault(check.error) : "";
  return (
    <section className="mini-card mini-key-check">
      <div className="mini-card-heading">
        <span className="mini-icon">
          <ShieldCheck size={22} aria-hidden="true" />
        </span>
        <h2>{tr("Проверка ключа")}</h2>
      </div>
      <div role="status">
        {check.status === "running" && <p>{tr("Проверяем ключ…")}</p>}
        {check.status === "passed" && (
          <p>
            <strong>{tr("Ключ на месте.")}</strong>{" "}
            {tr(
              waiting
                ? "Ниже есть просьба, которая ждёт вашего ответа."
                : "Проверка закончена.",
            )}
          </p>
        )}
        {check.status === "none" && (
          <p>
            {tr(
              "Проверять пока нечего: ключ появится, когда вы примете приглашение.",
            )}
          </p>
        )}
        {check.status === "lost" && (
          <p>
            {tr(
              "Ключ уже отмечен как потерянный. Создайте новый в разделе «Ваш ключ» ниже.",
            )}
          </p>
        )}
        {check.status === "failed" &&
          (fault ? (
            <>
              <p>
                <strong>{tr(fault)}</strong>
              </p>
              <p>
                {tr(
                  "Если вы принимали приглашение на другом телефоне, проверьте ключ на нём. Если того телефона или ключа больше нет, сообщите о потере. После этого можно создать новый ключ.",
                )}
              </p>
            </>
          ) : (
            <p>
              <strong>{tr("Проверка не завершена.")}</strong>{" "}
              {tr(miniMessage(check.error))}
            </p>
          ))}
      </div>
      {check.status === "passed" && !waiting && (
        <Closing
          key={String(!!check.stay)}
          close={check.stay ? undefined : close}
        />
      )}
      {fault && canReport && (
        <button disabled={busy} onClick={onLost}>
          {tr("Ключа больше нет")}
        </button>
      )}
      {check.status === "failed" && (
        <button
          className={fault ? "mini-secondary" : undefined}
          disabled={busy}
          onClick={onRetry}
        >
          {tr("Проверить ещё раз")}
        </button>
      )}
    </section>
  );
}

/** Closes the Mini App after a pause, unless the person touches the screen. */
function Closing({ close }: { close?: () => void }) {
  const [closing, setClosing] = useState(!!close);
  useEffect(() => {
    if (!closing) return;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const stay = () => setClosing(false);
    const start = () => {
      clearTimeout(timer);
      if (document.visibilityState !== "visible") return;
      timer = setTimeout(() => {
        // If the client does not close, the text for a closed countdown stays.
        stay();
        try {
          close?.();
        } catch {
          /* The person closes the app. */
        }
      }, CLOSE_AFTER_MS);
    };
    start();
    document.addEventListener("visibilitychange", start);
    document.addEventListener("pointerdown", stay);
    document.addEventListener("keydown", stay);
    return () => {
      clearTimeout(timer);
      document.removeEventListener("visibilitychange", start);
      document.removeEventListener("pointerdown", stay);
      document.removeEventListener("keydown", stay);
    };
  }, [closing]);
  return closing ? (
    <>
      <p>
        {tr(
          "Приложение сейчас закроется само. Чтобы остаться, коснитесь экрана.",
        )}
      </p>
      <button className="mini-secondary" onClick={() => setClosing(false)}>
        {tr("Остаться в приложении")}
      </button>
    </>
  ) : (
    <p>{tr("Приложение можно закрыть.")}</p>
  );
}
