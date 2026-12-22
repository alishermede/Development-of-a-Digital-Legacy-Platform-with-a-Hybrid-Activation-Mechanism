import { useEffect, useRef } from "react";
import "./Feedback.css";

export function Feedback({
  children,
  error = false,
}: {
  children: string;
  error?: boolean;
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
      className={`feedback ${error ? "feedback--error" : ""}`}
      role={error ? "alert" : "status"}
      aria-atomic="true"
    >
      {children}
    </div>
  );
}
