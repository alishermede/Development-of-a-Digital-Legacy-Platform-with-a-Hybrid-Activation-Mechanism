import React, { useState } from "react";
import { OwnerApi, type UnlockedOwner } from "./owner-api";
import { cabinetMessage } from "./cabinet-api";
import { Feedback } from "./components/Feedback";
import { MessageCircle, Smartphone } from "lucide-react";
import type { components } from "./api.generated";
type S = components["schemas"];
export function OwnerAccountPanel({
  api,
  owner,
  changed,
}: {
  api: OwnerApi;
  owner: UnlockedOwner;
  changed: () => Promise<void>;
}) {
  const [session, setSession] = useState(owner.session);
  const [name, setName] = useState(session.name ?? "");
  const [phone, setPhone] = useState(""),
    [code, setCode] = useState("");
  const [link, setLink] = useState(""),
    [codeRequested, setCodeRequested] = useState(false);
  const [busy, setBusy] = useState(false),
    [message, setMessage] = useState("");
  const [messageError, setMessageError] = useState(false);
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
  async function run(action: () => Promise<void>) {
    setBusy(true);
    setMessage("");
    setMessageError(false);
    try {
      await action();
    } catch (e) {
      setMessageError(true);
      setMessage(cabinetMessage(e));
    } finally {
      setBusy(false);
    }
  }
  return (
    <section
      className="workspace-form account-panel"
      aria-label="Аккаунт и каналы связи"
    >
      {message && <Feedback error={messageError}>{message}</Feedback>}
      <div className="account-profile">
        <div className="account-profile__heading">
          <h2>Профиль</h2>
          <p>Это имя увидят люди, которых вы приглашаете.</p>
        </div>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void run(async () => {
              await update(
                await api.request<S["OwnerSession"]>(
                  "/account",
                  "PATCH",
                  { name: name.trim() },
                  true,
                ),
              );
              setNameSaved(true);
            });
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
            run(async () => {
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
            })
          }
        >
          Подключить Telegram
        </button>
        {link && (
          <div>
            <label>
              Откройте ссылку в Telegram
              <input readOnly value={link} />
            </label>
            <button
              className="button secondary"
              onClick={() =>
                run(async () => {
                  await update(await api.session());
                  setLink("");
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
              run(async () => {
                await api.request(
                  "/account/telegram-link",
                  "DELETE",
                  undefined,
                  true,
                );
                await update(await api.session());
              })
            }
          >
            Отвязать Telegram
          </button>
        )}
      </section>
      <section className="channel-card">
        <div className="channel-card__heading">
          <h3>SMS</h3>
          <span>
            <Smartphone size={19} strokeWidth={1.5} aria-hidden="true" />
          </span>
        </div>
        <p>{session.phoneMasked ?? "Номер не подтверждён"}</p>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void run(async () => {
              const result = await api.request<S["PhoneCodeSent"]>(
                "/account/phone",
                "PUT",
                { phone },
                true,
              );
              setCodeRequested(true);
              setCode("");
              setMessage(
                result.smsSent
                  ? "Код принят каналом отправки. Проверьте сообщения."
                  : "Канал не подтвердил отправку кода. Проверьте подключение эмулятора SMS.",
              );
            });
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
              void run(async () => {
                await update(
                  await api.request<S["OwnerSession"]>(
                    "/account/phone/verify",
                    "POST",
                    { code: value },
                    true,
                  ),
                );
                setCodeRequested(false);
                setPhone("");
                setMessage("Номер подтверждён.");
              });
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
              run(async () => {
                await api.request("/account/phone", "DELETE", undefined, true);
                await update(await api.session());
              })
            }
          >
            Удалить номер
          </button>
        )}
      </section>
    </section>
  );
}
