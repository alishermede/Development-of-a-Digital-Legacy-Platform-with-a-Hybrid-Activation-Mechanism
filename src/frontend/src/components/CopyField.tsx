import { useRef, useState } from "react";
import { Copy } from "lucide-react";

/** A read-only link with a copy button; falls back to selecting the text. */
export function CopyField({ label, value }: { label: string; value: string }) {
  const input = useRef<HTMLInputElement>(null);
  const [note, setNote] = useState("");
  return (
    <div className="copy-field">
      <label>
        {label}
        <input
          ref={input}
          readOnly
          value={value}
          onFocus={(e) => e.target.select()}
        />
      </label>
      <button
        type="button"
        className="button secondary"
        onClick={async () => {
          try {
            await navigator.clipboard.writeText(value);
            setNote("Ссылка скопирована.");
          } catch {
            input.current?.select();
            setNote(
              "Не удалось скопировать. Ссылка выделена: скопируйте её вручную.",
            );
          }
        }}
      >
        <Copy size={16} aria-hidden="true" />
        Копировать
      </button>
      <small role="status">{note}</small>
    </div>
  );
}
