import type { Person } from "./cabinet-api";
import type { KeyUpdateState } from "./key-update";
import { keyUpdateText, newKeysText } from "./key-update-messages";
import { CloseNote } from "./components/Feedback";
import "./key-update.css";

/** Progress and result of the automatic key update, on every page of the cabinet. */
export function KeyUpdateNotice({
  state,
  newKeys = [],
  disabled,
  onRetry,
  onCompare,
  onApprove,
  onArm,
  onClose,
  onActivation,
}: {
  state: KeyUpdateState;
  /** Trusted persons who wait for a comparison; shown while there is nothing else to say. */
  newKeys?: Person[];
  disabled: boolean;
  onRetry: () => void;
  onCompare: (person: Person) => void;
  /** The owner agrees to k and the holders that the text names. */
  onApprove: (token: string) => void;
  onArm: () => void;
  onClose: () => void;
  onActivation?: () => void;
}) {
  const offered = state.phase === "idle" ? newKeys : [];
  const text = offered.length ? newKeysText(offered) : keyUpdateText(state);
  const people =
    state.phase === "waiting" && state.reason !== "check-in"
      ? state.people
      : offered;
  const split =
    state.phase === "waiting" && state.reason === "compare"
      ? state.split
      : undefined;
  return (
    // The region stays in the page, so that a screen reader announces every change.
    <div role="status" aria-live="polite" aria-atomic="true">
      {text && (
        <section className={`key-update key-update--${offered.length ? "waiting" : state.phase}`}>
          <strong>{text.title}</strong>
          {state.phase === "running" && (
            <progress
              aria-label={text.title}
              value={state.current - 1}
              max={state.total}
            />
          )}
          {text.text && <p>{text.text}</p>}
          {state.phase === "done" && <CloseNote onClose={onClose} />}
          {(people.length > 0 ||
            split ||
            state.phase === "offer-arm" ||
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
              {split && (
                <button
                  className="button secondary"
                  disabled={disabled}
                  onClick={() => onApprove(split.token)}
                >
                  Подтвердить: {split.k} из {split.names.length}
                </button>
              )}
              {state.phase === "offer-arm" && (
                <button
                  className="button secondary"
                  disabled={disabled}
                  onClick={onArm}
                >
                  Включить проверки снова
                </button>
              )}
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
