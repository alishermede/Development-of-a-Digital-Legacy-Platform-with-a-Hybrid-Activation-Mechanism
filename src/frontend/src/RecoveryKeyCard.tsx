import { useEffect, useRef, useState } from "react";
import { Copy } from "lucide-react";

/** The only moment the recovery key exists: it is first on the screen until the owner has saved it. */
export function RecoveryKeyCard({
  recoveryKey,
  onSaved,
}: {
  recoveryKey: string;
  onSaved: () => void;
}) {
  const heading = useRef<HTMLHeadingElement>(null);
  const [note, setNote] = useState("");
  useEffect(() => {
    heading.current?.focus();
    window.scrollTo({ top: 0, behavior: "auto" });
    const warn = (event: BeforeUnloadEvent) => event.preventDefault();
    window.addEventListener("beforeunload", warn);
    return () => window.removeEventListener("beforeunload", warn);
  }, []);
  return (
    <section className="auth-panel" aria-label="Ключ восстановления">
      <h1 ref={heading} tabIndex={-1}>
        Сохраните ключ восстановления
      </h1>
      <p>
        Если вы забудете мастер-пароль, открыть капсулы поможет только этот
        ключ. Перепишите его в безопасное место. После кнопки «Я сохранил ключ»
        он больше не будет показан.
      </p>
      <code>{recoveryKey}</code>
      <button
        type="button"
        className="secondary"
        onClick={async () => {
          try {
            await navigator.clipboard.writeText(recoveryKey);
            setNote(
              "Ключ скопирован. Вставьте его в надёжное место и очистите буфер обмена.",
            );
          } catch {
            setNote("Не удалось скопировать. Перепишите ключ вручную.");
          }
        }}
      >
        <Copy size={16} aria-hidden="true" /> Скопировать ключ
      </button>
      {note && <p role="status">{note}</p>}
      <p>Почту нужно подтвердить на следующем шаге.</p>
      <button type="button" onClick={onSaved}>
        Я сохранил ключ
      </button>
    </section>
  );
}
