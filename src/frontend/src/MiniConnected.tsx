import React, { useEffect, useState } from "react";
import {
  MiniApi,
  MiniClient,
  MiniKeyStore,
  miniMessage,
  type MiniMe,
  type Invitation,
  type ReceivedCapsule,
} from "./mini-api";
import type { SdkStorage } from "./telegram-sdk";
import { wipe, type CapsuleBundle } from "../../crypto-core/src/index";
import {
  ShieldCheck,
  RefreshCw,
  Mail,
  FolderLock,
  Info,
  CircleHelp,
  Check,
  X,
  Download,
} from "lucide-react";
import { CapsuleArtwork } from "./components/CapsuleArtwork";
export function MiniConnected({
  initData,
  storage,
}: {
  initData: string;
  storage: SdkStorage;
}) {
  const [api] = useState(() => new MiniApi(initData));
  const [client] = useState(
    () => new MiniClient(api, new MiniKeyStore(storage)),
  );
  const [me, setMe] = useState<MiniMe>();
  const [invitation, setInvitation] = useState<Invitation>();
  const [capsules, setCapsules] = useState<ReceivedCapsule[]>([]);
  const [consent, setConsent] = useState(false),
    [busy, setBusy] = useState(false),
    [message, setMessage] = useState(""),
    [code, setCode] = useState(""),
    [expired, setExpired] = useState(false);
  const [opened, setOpened] = useState<{
    title: string;
    bundle: CapsuleBundle;
    invalidShares: number;
  }>();
  const [ownerToConfirm, setOwnerToConfirm] = useState<string>();
  const [keyHelp, setKeyHelp] = useState(false);
  const [token, setToken] = useState(() => {
    const value = new URLSearchParams(initData).get("start_param") ?? "";
    return /^inv_[A-Za-z0-9_-]{1,256}$/.test(value) ? value.slice(4) : "";
  });
  useEffect(() => {
    api.onExpired = () => {
      setExpired(true);
      setMe(undefined);
      setOpened(undefined);
      setCode("");
    };
    return () => {
      api.onExpired = undefined;
    };
  }, [api]);
  useEffect(
    () => () => {
      opened?.bundle.files.forEach((f) => wipe(f.data));
    },
    [opened],
  );
  useEffect(() => {
    function hideSensitiveContent() {
      setOpened(undefined);
      setCode("");
      setOwnerToConfirm(undefined);
    }
    function onVisibilityChange() {
      if (document.visibilityState === "hidden") hideSensitiveContent();
    }
    document.addEventListener("visibilitychange", onVisibilityChange);
    window.addEventListener("pagehide", hideSensitiveContent);
    return () => {
      document.removeEventListener("visibilitychange", onVisibilityChange);
      window.removeEventListener("pagehide", hideSensitiveContent);
    };
  }, []);
  async function load(inviteToken = token) {
    const current = await api.me();
    setMe(current);
    if (inviteToken) setInvitation(await api.invitation(inviteToken));
    setCapsules(
      current.roles.some((r) => r.roles.includes("RECIPIENT"))
        ? await api.capsules()
        : [],
    );
  }
  async function run(action: () => Promise<void>, success?: string) {
    setBusy(true);
    setMessage("");
    try {
      await action();
      if (success) setMessage(success);
    } catch (error) {
      setMessage(miniMessage(error));
    } finally {
      setBusy(false);
    }
  }
  useEffect(() => {
    void run(load);
  }, []);
  function download(file: CapsuleBundle["files"][number]) {
    const url = URL.createObjectURL(
      new Blob([file.data], { type: "application/octet-stream" }),
    );
    const a = document.createElement("a");
    a.href = url;
    a.download = file.name.replace(/[\\/]/g, "_");
    a.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }
  return (
    <section className="mini-connected" aria-busy={busy}>
      <div className="mini-actions">
        <h1>Для близких</h1>
        <button
          aria-label="Обновить"
          disabled={busy || expired}
          onClick={() => run(load)}
        >
          <RefreshCw size={20} />
        </button>
      </div>
      {message && (
        <div className="mini-message" role="status">
          <Info size={18} aria-hidden="true" />
          <p>{message}</p>
        </div>
      )}
      {expired ? (
        <p>Откройте приложение заново через бота.</p>
      ) : (
        <>
          {busy && !me && <p role="status">Подключаемся…</p>}
          {!busy && !me && (
            <button onClick={() => run(load)}>Повторить подключение</button>
          )}
          {me && (
            <>
              {token && invitation && (
                <section className="mini-card">
                  <span className="mini-icon">
                    <Mail size={22} />
                  </span>
                  <h2>Приглашение от {invitation.ownerName}</h2>
                  <p>
                    {invitation.roles
                      .map((r) =>
                        r === "RECIPIENT" ? "Получатель" : "Доверенное лицо",
                      )
                      .join(", ")}
                  </p>
                  {!invitation.phoneVerified && (
                    <p>
                      Вернитесь в бот и отправьте свой контакт кнопкой в
                      сообщении.
                    </p>
                  )}
                  <label className="mini-consent">
                    <input
                      type="checkbox"
                      checked={consent}
                      disabled={busy}
                      onChange={(e) => setConsent(e.target.checked)}
                    />
                    Согласен участвовать и передать владельцу мой публичный ключ
                  </label>
                  <button
                    disabled={busy || !consent || !invitation.phoneVerified}
                    onClick={() =>
                      run(async () => {
                        const value = await client.accept(token, consent, "ru");
                        setCode(value);
                        setToken("");
                        setInvitation(undefined);
                        await load("");
                      }, "Приглашение принято. Сверьте код с владельцем лично или по телефону.")
                    }
                  >
                    <Check size={18} aria-hidden="true" />
                    Принять приглашение
                  </button>
                  <button
                    className="mini-secondary"
                    disabled={busy}
                    onClick={() =>
                      run(async () => {
                        await api.decline(token);
                        setToken("");
                        setInvitation(undefined);
                        setMe(await api.me());
                      }, "Приглашение отклонено.")
                    }
                  >
                    <X size={18} aria-hidden="true" />
                    Отклонить
                  </button>
                </section>
              )}
              <section className="mini-card">
                <span className="mini-icon">
                  <ShieldCheck size={22} />
                </span>
                <h2>Ключ устройства</h2>
                <p>
                  {me.keyStatus === "LOST"
                    ? "Ключ отмечен как потерянный"
                    : me.keyStatus === "NONE"
                      ? "Ключ ещё не зарегистрирован"
                      : "Ключ зарегистрирован"}
                </p>
                <button
                  disabled={
                    busy || me.keyStatus === "NONE" || me.keyStatus === "LOST"
                  }
                  onClick={() =>
                    run(async () => {
                      await client.checkKey();
                      setCode(await client.code());
                    }, "Ключ подтверждён сервером.")
                  }
                >
                  <ShieldCheck size={18} aria-hidden="true" />
                  Проверить ключ
                </button>
                {code && (
                  <>
                    <p>Код безопасности</p>
                    <output className="mini-safety">{code}</output>
                    <p className="mini-hint">
                      Сверьте с владельцем лично или по телефону.
                    </p>
                  </>
                )}
                <div className="mini-key-help">
                  <button
                    className="mini-help-toggle"
                    type="button"
                    aria-expanded={keyHelp}
                    aria-controls="mini-key-help-text"
                    onClick={() => setKeyHelp(!keyHelp)}
                  >
                    <CircleHelp size={18} aria-hidden="true" />
                    <span>Если ключ потеряется</span>
                  </button>
                  {keyHelp && (
                    <p id="mini-key-help-text">
                      Доступ к старым долям может быть утрачен. Замена ключа
                      требует повторной сверки с владельцем.
                    </p>
                  )}
                </div>
              </section>
              {me.roles
                .filter((r) => r.roles.includes("TRUSTED_PERSON"))
                .map((role) => (
                  <section className="mini-card" key={role.ownerId}>
                    <h2>{role.ownerName}</h2>
                    {role.status === "CONFIRMATION_REQUESTED" ? (
                      <>
                        <p>
                          Владелец не ответил на проверки. Подтвердите событие,
                          только если знаете, что оно произошло.
                        </p>
                        <button
                          disabled={busy}
                          onClick={() => setOwnerToConfirm(role.ownerId)}
                        >
                          Подтвердить событие
                        </button>
                      </>
                    ) : role.status === "CONFIRMED" ? (
                      <>
                        <p>Ваше подтверждение записано.</p>
                        <button
                          disabled={busy}
                          onClick={() =>
                            run(async () => {
                              await api.withdraw(role.ownerId);
                              await load();
                            }, "Подтверждение отозвано.")
                          }
                        >
                          Отозвать подтверждение
                        </button>
                      </>
                    ) : (
                      <p>Сейчас подтверждение не требуется.</p>
                    )}
                    {ownerToConfirm === role.ownerId && (
                      <div className="mini-confirm">
                        <p>
                          Ваши доли будут зашифрованы для получателей и
                          отправлены с подписью вашего ключа.
                        </p>
                        <button
                          disabled={busy}
                          onClick={() =>
                            run(async () => {
                              await client.confirm(role.ownerId);
                              setOwnerToConfirm(undefined);
                              await load();
                            }, "Подтверждение записано.")
                          }
                        >
                          Я подтверждаю событие
                        </button>
                        <button
                          className="mini-secondary"
                          disabled={busy}
                          onClick={() => setOwnerToConfirm(undefined)}
                        >
                          Назад
                        </button>
                      </div>
                    )}
                  </section>
                ))}
              <section className="mini-card">
                <div className="mini-section-heading">
                  <span className="mini-icon">
                    <FolderLock size={22} />
                  </span>
                  <h2>Капсулы</h2>
                  <span className="mini-count">{capsules.length}</span>
                </div>
                {!capsules.length && (
                  <div className="mini-empty">
                    <div className="mini-empty-art">
                      <CapsuleArtwork category="Личное сообщение" />
                    </div>
                    <h3>Пока нет капсул</h3>
                    <p>Они появятся здесь после передачи.</p>
                  </div>
                )}
                {capsules.map((c) => (
                  <div key={c.id}>
                    <h3>От {c.ownerName}</h3>
                    {c.status === "SCHEDULED" ? (
                      <p>Период ожидания ещё не завершён.</p>
                    ) : (
                      <button
                        disabled={busy}
                        onClick={() =>
                          run(async () => {
                            const value = await client.open(c.id);
                            if (document.visibilityState === "hidden") {
                              value.bundle.files.forEach((f) => wipe(f.data));
                              return;
                            }
                            setOpened(value);
                          })
                        }
                      >
                        Открыть капсулу
                      </button>
                    )}
                  </div>
                ))}
              </section>
              {opened && (
                <section className="mini-card" aria-label="Открытая капсула">
                  <h2>{opened.title}</h2>
                  <p className="mini-plaintext">{opened.bundle.text}</p>
                  {opened.bundle.files.map((f, i) => (
                    <button key={i} onClick={() => download(f)}>
                      <Download size={18} aria-hidden="true" />
                      {f.name}
                    </button>
                  ))}
                  {opened.invalidShares > 0 && (
                    <p>
                      При восстановлении обнаружены неподходящие доли:{" "}
                      {opened.invalidShares}.
                    </p>
                  )}
                  <button
                    className="mini-secondary"
                    onClick={() => setOpened(undefined)}
                  >
                    Закрыть капсулу
                  </button>
                </section>
              )}
            </>
          )}
        </>
      )}
    </section>
  );
}
