import type { AuditEvent } from "./workspace-loader";
import type { CapsuleView, Person } from "./cabinet-api";
import { historyText } from "./history-text";

export function ActivationHistory({
  events,
  persons,
  capsules,
}: {
  events: AuditEvent[];
  persons: Person[];
  capsules: CapsuleView[];
}) {
  return (
    <div className="activation-history">
      <h3>История событий</h3>
      {events.length ? (
        <ol className="event-list">
          {events.map((e, i) => {
            const { title, note } = historyText(e, persons, capsules);
            return (
              <li key={i}>
                <time dateTime={e.at}>
                  {new Date(e.at).toLocaleDateString("ru-RU")}
                  <span>
                    {new Date(e.at).toLocaleTimeString("ru-RU", {
                      hour: "2-digit",
                      minute: "2-digit",
                      second: "2-digit",
                    })}
                  </span>
                </time>
                <div>
                  <strong>{title}</strong>
                  {note && <small>{note}</small>}
                </div>
              </li>
            );
          })}
        </ol>
      ) : (
        <p>Событий пока нет.</p>
      )}
    </div>
  );
}
