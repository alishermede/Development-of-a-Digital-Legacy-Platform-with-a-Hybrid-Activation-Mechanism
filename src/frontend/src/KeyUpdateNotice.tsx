import type { Person } from "./cabinet-api";
import type { KeyUpdateState } from "./key-update";
import { keyUpdateText } from "./key-update-messages";
import "./key-update.css";

/** Progress and result of the automatic key update, on every page of the cabinet. */
export function KeyUpdateNotice({
  state,
  disabled,
  onRetry,
  onCompare,
  onActivation,
}: {
  state: KeyUpdateState;
  disabled: boolean;
  onRetry: () => void;
  onCompare: (person: Person) => void;
  onActivation?: () => void;
}) {
  const text = keyUpdateText(state);
  const people =
    state.phase === "waiting" && state.reason !== "check-in"
      ? state.people
      : [];
  return (
    // The region stays in the page, so that a screen reader announces every change.
    <div role="status" aria-live="polite" aria-atomic="true">
      {text && (
        <section className={`key-update key-update--${state.phase}`}>
          <strong>{text.title}</strong>
          {state.phase === "running" && (
            <progress
              aria-label={text.title}
              value={state.current - 1}
              max={state.total}
            />
          )}
          {text.text && <p>{text.text}</p>}
          {(people.length > 0 ||
            state.phase === "failed" ||
            (state.phase === "waiting" &&
              state.reason === "check-in" &&
              onActivation)) && (
            <div className="key-update__actions">
              {people.map((p) => (
                <button
                  key={p.id}
                  className="button secondary"
                  disabled={disabled}
                  onClick={() => onCompare(p)}
                >
                  Сверить код: {p.name || "без имени"}
                </button>
              ))}
              {state.phase === "failed" && (
                <button
                  className="button secondary"
                  disabled={disabled}
                  onClick={onRetry}
                >
                  Повторить
                </button>
              )}
              {state.phase === "waiting" &&
                state.reason === "check-in" &&
                onActivation && (
                  <button className="button secondary" onClick={onActivation}>
                    Перейти к передаче
                  </button>
                )}
            </div>
          )}
        </section>
      )}
    </div>
  );
}
