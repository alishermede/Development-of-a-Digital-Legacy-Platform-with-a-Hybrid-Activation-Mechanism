import { useEffect, useRef } from "react";
import { X } from "lucide-react";
import "./Feedback.css";

/** Its name differs from the close button of a dialog. */
export function CloseNote({ onClose }: { onClose: () => void }) {
  return (
    <button
      type="button"
      className="close-note"
      aria-label="Закрыть сообщение"
      onClick={onClose}
    >
      <X size={18} aria-hidden="true" />
    </button>
  );
}

export function Feedback({
  children,
  error = false,
  onClose,
}: {
  children: string;
  error?: boolean;
  /** Adds a close button. */
  onClose?: () => void;
}) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!error) return;
    ref.current?.focus({ preventScroll: true });
    ref.current?.scrollIntoView({ block: "nearest" });
  }, [children, error]);
  return (
    <div
      ref={ref}
      tabIndex={-1}
      className={`feedback ${error ? "feedback--error" : ""} ${onClose ? "feedback--closable" : ""}`}
      role={error ? "alert" : "status"}
      aria-atomic="true"
    >
      {children}
      {onClose && <CloseNote onClose={onClose} />}
    </div>
  );
}
