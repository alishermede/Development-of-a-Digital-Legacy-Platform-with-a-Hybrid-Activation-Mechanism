import React, { useState } from "react";
import { ApiError, OwnerApi, type UnlockedOwner } from "./owner-api";
import {
  forgetPhoneCode,
  phoneCodePending,
  rememberPhoneCode,
} from "./phone-code";
import { cabinetMessage, type MessageContext } from "./cabinet-api";
import { Feedback } from "./components/Feedback";
import { CopyField } from "./components/CopyField";
import { MessageCircle, Smartphone } from "lucide-react";
import type { components } from "./api.generated";
type S = components["schemas"];
type Block = "name" | "telegram" | "phone";
export function OwnerAccountPanel({
  api,
  owner,
  changed,
  paused,
}: {
  api: OwnerApi;
  owner: UnlockedOwner;
  changed: () => Promise<void>;
  /** The capsule keys are being updated: nothing can be saved. */
  paused: boolean;
}) {
  const [session, setSession] = useState(owner.session);
  const [name, setName] = useState(session.name ?? "");
  const [phone, setPhone] = useState(""),
    [code, setCode] = useState("");
  const [link, setLink] = useState(""),
    [codeRequested, setCodeRequested] = useState(() =>
      phoneCodePending(owner.session.ownerId),
    );
  function closeCode() {
    forgetPhoneCode();
    setCodeRequested(false);
    setCode("");
  }
  const [working, setBusy] = useState(false),
    [note, setNote] = useState<{
      block: Block;
      text: string;
      error?: boolean;
    }>();
  const busy = working || paused;
  const [nameSaved, setNameSaved] = useState(false);
  async function update(value: S["OwnerSession"]) {
    Object.assign(owner.session, value, {
      name: value.name,
      phoneMasked: value.phoneMasked,
      telegramLinked: !!value.telegramLinked,
    });
    setSession({ ...value });
    await changed();
  }
  // Each block shows its own result next to its fields.
  async function run(
    block: Block,
    action: () => Promise<void>,
    context: MessageContext = "default",
  ) {
    setBusy(true);
    setNote(undefined);
    setNameSaved(false);
    try {
      await action();
    } catch (e) {
      // The code has expired or its attempts are used up.
      if (context === "phoneCode" && e instanceof ApiError && e.status === 410)
        closeCode();
      setNote({ block, text: cabinetMessage(e, context), error: true });
    } finally {
      setBusy(false);
    }
  }
  const noteFor = (block: Block) =>
    note?.block === block && (
      <Feedback error={note.error}>{note.text}</Feedback>
    );
  return (
    <section
      className="workspace-form account-panel"
      aria-label="Аккаунт и каналы связи"
    >
      <div className="account-profile">
        <div className="account-profile__heading">
          <h2>Профиль</h2>
          <p>Это имя увидят люди, которых вы приглашаете.</p>
        </div>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void run(
              "name",
              async () => {
                await update(
                  await api.request<S["OwnerSession"]>(
                    "/account",
                    "PATCH",
                    { name: name.trim() },
                    true,
                  ),
                );
                setNameSaved(true);
              },
              "accountName",
            );
          }}
        >
          <label>
            Ваше имя
            <input
              required
              minLength={1}
              maxLength={60}
              value={name}
              autoComplete="name"
              onChange={(e) => {
                setName(e.target.value);
                setNameSaved(false);
              }}
              disabled={busy}
            />
          </label>
          <button className="button secondary" disabled={busy || !name.trim()}>
            Сохранить имя
          </button>
          {nameSaved && (
            <p className="name-saved" role="status">
              Имя сохранено. Можно продолжить в разделе «Близкие люди».
            </p>
          )}
          {noteFor("name")}
        </form>
      </div>
      <section className="channel-card">
        <div className="channel-card__heading">
          <h3>Telegram</h3>
          <span>
            <MessageCircle size={19} strokeWidth={1.5} aria-hidden="true" />
          </span>
        </div>
        <p>
          {session.telegramLinked ? "Аккаунт привязан" : "Аккаунт не привязан"}
        </p>
        <button
          className="button secondary"
          disabled={busy}
          onClick={() =>
            run(
              "telegram",
              async () => {
                const value = await api.request<S["OwnerTelegramLink"]>(
                  "/account/telegram-link",
                  "POST",
                  undefined,
                  true,
                );
                const url = new URL(value.botLink);
                if (url.protocol !== "https:" || url.hostname !== "t.me")
                  throw Error("Unexpected link");
                setLink(url.href);
              },
              "telegramLink",
            )
          }
        >
          Подключить Telegram
        </button>
        {link && (
          <div>
            <CopyField label="Откройте ссылку в Telegram" value={link} />
            <p>
              <a href={link} target="_blank" rel="noopener noreferrer">
                Открыть в Telegram
              </a>
              . Ссылка действует 15 минут, новая заменяет прежнюю.
            </p>
            <button
              className="button secondary"
              onClick={() =>
                run("telegram", async () => {
                  const before = session.telegramLinked;
                  const now = await api.session();
                  await update(now);
                  if (!now.telegramLinked)
                    setNote({
                      block: "telegram",
                      text: "Telegram ещё не привязан. Откройте ссылку, нажмите в боте Start и проверьте снова.",
                    });
                  else if (before)
                    // The server only says that some account is linked.
                    setNote({
                      block: "telegram",
                      text: "Telegram привязан. Если вы меняете аккаунт, дождитесь в новом аккаунте ответа бота о привязке: до него проверки приходят в прежний.",
                    });
                  else {
                    setLink("");
                    setNote({
                      block: "telegram",
                      text: "Готово: Telegram подключён к вашему кабинету.",
                    });
                  }
                })
              }
              disabled={busy}
            >
              Проверить привязку
            </button>
          </div>
        )}
        {session.telegramLinked && (
          <button
            className="button secondary"
            disabled={busy}
            onClick={() =>
              run("telegram", async () => {
                await api.request(
                  "/account/telegram-link",
                  "DELETE",
                  undefined,
                  true,
                );
                await update(await api.session());
                setLink("");
              })
            }
          >
            Отвязать Telegram
          </button>
        )}
        {noteFor("telegram")}
      </section>
      <section className="channel-card">
        <div className="channel-card__heading">
          <h3>SMS</h3>
          <span>
            <Smartphone size={19} strokeWidth={1.5} aria-hidden="true" />
          </span>
        </div>
        <p>{session.phoneMasked ?? "Номер не подтверждён"}</p>
        <div className="phone-steps">
          <p>
            Пока MURA — прототип, SMS приходят в Telegram: их присылает второй,
            отдельный бот. До отправки кода:
          </p>
          <ol>
            <li>
              Откройте бота для SMS в Telegram с этим же номером. Ссылку на него
              даёт тот, кто прислал вам адрес MURA.
            </li>
            <li>Нажмите Start, затем «Поделиться своим номером».</li>
            <li>Вернитесь сюда и отправьте код.</li>
          </ol>
        </div>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void run(
              "phone",
              async () => {
                const result = await api.request<S["PhoneCodeSent"]>(
                  "/account/phone",
                  "PUT",
                  { phone },
                  true,
                );
                if (!result.smsSent) {
                  closeCode();
                  setNote({
                    block: "phone",
                    text: "Код не отправлен. Скорее всего, этот номер не подключён к боту, который заменяет SMS. Выполните шаги выше и через минуту запросите код снова.",
                    error: true,
                  });
                  return;
                }
                rememberPhoneCode(session.ownerId, result.expiresAt);
                setCodeRequested(true);
                setCode("");
                setNote({
                  block: "phone",
                  text: "Код принят каналом отправки. Он придёт от бота с SMS и действует 10 минут.",
                });
              },
              "phone",
            );
          }}
        >
          <label>
            Номер телефона
            <input
              type="tel"
              autoComplete="tel"
              pattern="\+7[0-9]{10}"
              placeholder="+77011234567"
              required
              value={phone}
              disabled={busy}
              onChange={(e) => setPhone(e.target.value)}
            />
            <small>Формат: +7 и 10 цифр без пробелов.</small>
          </label>
          <button className="button secondary" disabled={busy}>
            Отправить код
          </button>
        </form>
        {codeRequested && (
          <form
            onSubmit={(e) => {
              e.preventDefault();
              const value = code;
              setCode("");
              void run(
                "phone",
                async () => {
                  await update(
                    await api.request<S["OwnerSession"]>(
                      "/account/phone/verify",
                      "POST",
                      { code: value },
                      true,
                    ),
                  );
                  closeCode();
                  setPhone("");
                  setNote({ block: "phone", text: "Номер подтверждён." });
                },
                "phoneCode",
              );
            }}
          >
            <label>
              Код из сообщения
              <input
                inputMode="numeric"
                autoComplete="one-time-code"
                pattern="[0-9]{6}"
                minLength={6}
                maxLength={6}
                value={code}
                disabled={busy}
                required
                onChange={(e) => setCode(e.target.value)}
              />
            </label>
            <button className="button primary" disabled={busy}>
              Подтвердить номер
            </button>
          </form>
        )}
        {session.phoneMasked && (
          <button
            className="button secondary"
            disabled={busy}
            onClick={() =>
              run("phone", async () => {
                await api.request("/account/phone", "DELETE", undefined, true);
                closeCode();
                await update(await api.session());
              })
            }
          >
            Удалить номер
          </button>
        )}
        {noteFor("phone")}
      </section>
    </section>
  );
}
