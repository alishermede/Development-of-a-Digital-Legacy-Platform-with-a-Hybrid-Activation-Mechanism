import {
  AccountError,
  ApiError,
  MIN_PASSWORD_LENGTH,
  isBlankPassword,
  isConnectionError,
} from "./owner-api";

const connectionMessage =
  "Не удалось связаться с сервером. Проверьте интернет и попробуйте снова.";

/** Typos that the browser's own check accepts, such as name@gmail. The server decides about the rest. */
export function emailProblem(email: string): string {
  return /^[^\s@]+@[^\s@.]+(\.[^\s@.]+)+$/.test(email.trim())
    ? ""
    : "Проверьте адрес почты. После @ должен быть полный домен, например gmail.com.";
}

export function registrationProblem(email: string, password: string): string {
  return (
    emailProblem(email) ||
    (isBlankPassword(password)
      ? accountMessage(new AccountError("PASSWORD_BLANK"))
      : "")
  );
}

export function ownerMessage(error: unknown): string {
  if (error instanceof AccountError) return accountMessage(error);
  if (error instanceof ApiError) {
    if (error.status === 401)
      return "Неверная почта или мастер-пароль. Проверьте данные или создайте аккаунт.";
    if (error.status === 429)
      return "Слишком много попыток. Подождите немного и попробуйте снова.";
    if (error.status === 403)
      return "Сервер отклонил вход с этого адреса сайта. Откройте актуальную ссылку на стенд; если ошибка повторяется, сообщите администратору код 403.";
    if (error.status === 422)
      return error.fields.includes("email")
        ? "Проверьте адрес почты: сервер не принял его формат."
        : "Проверьте введённые данные и попробуйте снова.";
    if (error.code === "CSRF_MISSING")
      return "Сессия недоступна. Откройте страницу заново и войдите.";
    return "Сервис временно недоступен. Попробуйте ещё раз позже.";
  }
  if (isConnectionError(error)) return connectionMessage;
  return "Не удалось открыть аккаунт. Проверьте мастер-пароль и попробуйте снова.";
}

/** Recovery has no session, so a 403 is a refused site address, as at login. */
export function recoveryMessage(error: unknown): string {
  return error instanceof ApiError && error.status === 403
    ? ownerMessage(error)
    : accountMessage(error);
}

/** Password change, recovery and account deletion: the owner entered the current password or the recovery key. */
export function accountMessage(error: unknown): string {
  if (error instanceof AccountError)
    return {
      PASSWORD_TOO_SHORT: `Мастер-пароль должен быть не короче ${MIN_PASSWORD_LENGTH} символов.`,
      PASSWORD_BLANK:
        "Мастер-пароль не может состоять из одних пробелов. Добавьте буквы, цифры или знаки.",
      RECOVERY_KEY_INVALID:
        "Ключ восстановления введён не полностью или с ошибкой: в нём 52 буквы и цифры.",
      RECOVERY_FAILED:
        "Почта или ключ восстановления не подходят. Проверьте их и попробуйте снова.",
      PASSWORD_CHANGED_LOGIN_AGAIN:
        "Мастер-пароль изменён, но ответ сервера не дошёл. Войдите снова с новым паролем.",
      PASSWORD_NOT_CONFIRMED:
        "Сервер не подтвердил смену пароля. Пока действует прежний мастер-пароль. Подождите минуту и повторите. Если прежний пароль не подойдёт, войдите с новым.",
      PASSWORD_UNKNOWN:
        "Ответ сервера не получен. Новый пароль мог уже вступить в силу. Войдите заново: сначала с новым паролем, затем с прежним.",
      DELETION_NOT_CONFIRMED:
        "Сервер не подтвердил удаление, аккаунт пока существует. Подождите минуту, обновите страницу и, если аккаунт на месте, повторите удаление.",
      DELETION_UNKNOWN:
        "Ответ сервера не получен. Аккаунт мог уже быть удалён, поэтому ключи убраны из памяти страницы. Чтобы проверить, войдите с прежним паролем: если аккаунт существует, повторите удаление.",
    }[error.code];
  if (error instanceof ApiError) {
    if (error.status === 401)
      return "Мастер-пароль неверен. Проверьте его и попробуйте снова.";
    if (error.status === 429)
      return "Слишком много попыток. Подождите немного и попробуйте снова.";
    if (error.status === 403 || error.code === "CSRF_MISSING")
      return "Сессия устарела. Войдите снова.";
    if (error.code === "KEY_UPDATE_RUNNING")
      return "Кабинет обновляет ключи капсул. Дождитесь окончания и повторите.";
    if (error.status === 422) return "Проверьте заполненные поля.";
    return "Сервис временно недоступен. Попробуйте ещё раз позже.";
  }
  if (isConnectionError(error)) return connectionMessage;
  return "Не удалось выполнить действие. Попробуйте снова.";
}
