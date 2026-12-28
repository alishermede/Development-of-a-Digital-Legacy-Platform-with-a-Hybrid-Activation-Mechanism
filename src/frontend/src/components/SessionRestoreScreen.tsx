import { BrandMark } from "./BrandMark";

export function SessionRestoreScreen({
  unavailable,
  onRetry,
}: {
  unavailable: boolean;
  onRetry: () => void;
}) {
  return (
    <div className="account-gate session-gate">
      <main>
        <BrandMark />
        <section className="auth-panel" role={unavailable ? "alert" : "status"}>
          <h1>
            {unavailable ? "Не удалось проверить сессию" : "Открываем кабинет"}
          </h1>
          <p className="auth-intro">
            {unavailable
              ? "Не удалось получить данные сессии. Проверьте соединение и повторите попытку."
              : "Проверяем, что вы уже вошли."}
          </p>
          {unavailable && (
            <button type="button" onClick={onRetry}>
              Повторить проверку
            </button>
          )}
        </section>
      </main>
    </div>
  );
}
