import { tr } from "../i18n";
import React, { useEffect, useRef, useState } from "react";
import { X } from "lucide-react";
import { openBackLayer } from "../back-navigation";
const FOCUSABLE =
  'a[href],button:not(:disabled),input:not(:disabled),textarea:not(:disabled),select:not(:disabled),summary,[tabindex="0"]';
export function Dialog({
  title,
  children,
  onClose,
  wide = false,
  unsaved,
  busy = false,
}: {
  title: string;
  children: React.ReactNode;
  onClose: () => void;
  wide?: boolean;
  /** What closing would lose. While it is set, every way of closing asks first. */
  unsaved?: string;
  /** Work is running that must not lose its dialog. */
  busy?: boolean;
}) {
  const ref = useRef<HTMLDivElement>(null);
  const [asking, setAsking] = useState(false);
  const keep = useRef<HTMLButtonElement>(null);
  const returnTo = useRef<HTMLElement>();
  function requestClose() {
    if (busy) return;
    if (!unsaved) return onClose();
    if (!asking) returnTo.current = document.activeElement as HTMLElement;
    setAsking(true);
  }
  const latest = useRef(requestClose);
  latest.current = requestClose;
  useEffect(() => {
    if (asking) keep.current?.focus();
    else returnTo.current?.focus();
  }, [asking]);
  useEffect(() => {
    const prev = document.activeElement as HTMLElement;
    const old = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    ref.current?.focus();
    const closeBackLayer = openBackLayer(() => latest.current());
    return () => {
      closeBackLayer();
      document.body.style.overflow = old;
      prev?.focus();
    };
  }, []);
  // A control that had the focus was disabled or removed: the keys must still work in the dialog.
  useEffect(() => {
    if (document.activeElement === document.body)
      ref.current?.focus({ preventScroll: true });
  });
  useEffect(() => {
    if (!unsaved) return;
    const warn = (event: BeforeUnloadEvent) => event.preventDefault();
    window.addEventListener("beforeunload", warn);
    return () => window.removeEventListener("beforeunload", warn);
  }, [!unsaved]);
  function onKey(
    e: Pick<KeyboardEvent, "key" | "shiftKey" | "preventDefault">,
  ) {
    if (e.key === "Escape") {
      if (asking) setAsking(false);
      else requestClose();
    }
    if (e.key === "Tab") {
      const els = Array.from(
        ref.current!.querySelectorAll<HTMLElement>(FOCUSABLE),
      ).filter((el) => !el.closest("[hidden]"));
      const first = els[0],
        last = els.at(-1);
      const active = document.activeElement;
      const outside = !ref.current!.contains(active);
      if (
        e.shiftKey &&
        (active === first || active === ref.current || outside)
      ) {
        e.preventDefault();
        last?.focus();
      } else if (!e.shiftKey && (active === last || outside)) {
        e.preventDefault();
        first?.focus();
      }
    }
  }
  const latestKey = useRef(onKey);
  latestKey.current = onKey;
  // The page behind may hold the focus for a moment, so the keys are read from the document.
  useEffect(() => {
    const listen = (event: KeyboardEvent) => latestKey.current(event);
    document.addEventListener("keydown", listen);
    return () => document.removeEventListener("keydown", listen);
  }, []);
  return (
    <div
      className="overlay"
      onClick={(e) => {
        if (e.target === e.currentTarget) requestClose();
      }}
    >
      <div
        className={`dialog ${wide ? "wide" : ""}`}
        role="dialog"
        aria-modal="true"
        aria-label={title}
        ref={ref}
        tabIndex={-1}
      >
        <div className="dialog-head">
          <div>
            <h2>{title}</h2>
          </div>
          <button
            className="icon-button"
            aria-label={tr("Закрыть")}
            onClick={requestClose}
          >
            <X />
          </button>
        </div>
        {asking && (
          <div role="group" aria-label={tr("Закрыть без сохранения?")}>
            <p>
              <strong>{tr("Закрыть без сохранения?")}</strong>
            </p>
            <p>{unsaved}</p>
            <div className="dialog-actions">
              <button
                ref={keep}
                type="button"
                className="button primary"
                onClick={() => setAsking(false)}
              >
                {tr("Вернуться к форме")}
              </button>
              <button
                type="button"
                className="button secondary"
                onClick={onClose}
              >
                {tr("Закрыть и удалить введённое")}
              </button>
            </div>
          </div>
        )}
        {/* The form stays mounted: its text and files are only hidden. */}
        <div hidden={asking}>{children}</div>
      </div>
    </div>
  );
}
