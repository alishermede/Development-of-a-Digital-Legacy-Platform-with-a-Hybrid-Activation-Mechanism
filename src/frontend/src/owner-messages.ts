import { ApiError } from "./owner-api";

export function ownerMessage(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.status === 401)
      return "Неверная почта или мастер-пароль. Проверьте данные или создайте аккаунт.";
    if (error.status === 429)
      return "Слишком много попыток. Подождите немного и попробуйте снова.";
    if (error.status === 403)
      return "Не удалось войти. Проверьте подтверждение почты и повторите попытку.";
    if (error.status === 422)
      return error.fields.includes("email")
        ? "Проверьте адрес почты: сервер не принял его формат."
        : "Проверьте введённые данные и попробуйте снова.";
    if (error.code === "CSRF_MISSING")
      return "Сессия недоступна. Откройте страницу заново и войдите.";
    return "Сервис временно недоступен. Попробуйте ещё раз позже.";
  }
  if (
    error instanceof TypeError ||
    (error instanceof Error &&
      ["TimeoutError", "AbortError"].includes(error.name))
  )
    return "Не удалось связаться с сервером. Проверьте интернет и попробуйте снова.";
  return "Не удалось открыть аккаунт. Проверьте мастер-пароль и попробуйте снова.";
}
