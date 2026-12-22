const stages = ["Проверки связи", "Подтверждения", "Ожидание", "Передача"];
const currentStage: Record<string, number> = {
  ACTIVE: 0,
  CHECK_IN_PENDING: 0,
  AWAITING_CONFIRMATION: 1,
  WAITING_PERIOD: 2,
  RELEASED: 3,
};

/** A view of the server state, not an independently advancing progress indicator. */
export function ActivationJourney({ state }: { state: string }) {
  const current = currentStage[state] ?? -1;
  return (
    <ol className="activation-journey" aria-label="Этапы передачи">
      {stages.map((label, i) => (
        <li
          key={label}
          className={
            i === current ? "is-current" : i < current ? "is-past" : ""
          }
          aria-current={i === current ? "step" : undefined}
        >
          <span className="activation-journey__number" aria-hidden="true">
            {String(i + 1).padStart(2, "0")}
          </span>
          <span>{label}</span>
        </li>
      ))}
    </ol>
  );
}
