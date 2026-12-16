import { tr } from "./i18n";
import { useTranslation } from "react-i18next";
import React, { useEffect, useState, useRef } from "react";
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
  const { i18n } = useTranslation();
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
  const openedPanel = useRef<HTMLElement>(null);
  useEffect(() => {
    if (opened) openedPanel.current?.focus();
  }, [opened]);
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
    <section className="mini-connected">
      <div className="mini-actions">
        <h1>{tr("Для близких")}</h1>
        <button
          aria-label={tr("Обновить")}
          aria-busy={busy}
          disabled={busy || expired}
          onClick={() => run(load)}
        >
          <RefreshCw size={20} aria-hidden="true" />
        </button>
      </div>
      {message && (
        <div className="mini-message" role="status">
          <Info size={18} aria-hidden="true" />
          <p>{tr(message)}</p>
        </div>
      )}
      {expired ? (
        <p>{tr("Откройте приложение заново через бота.")}</p>
      ) : (
        <>
          {busy && !me && <p role="status">{tr("Подключаемся…")}</p>}
          {!busy && !me && (
            <button onClick={() => run(load)}>
              {tr("Повторить подключение")}
            </button>
          )}
          {me && (
            <>
              {token && invitation && (
                <section className="mini-card">
                  <span className="mini-icon">
                    <Mail size={22} aria-hidden="true" />
                  </span>
                  <h2>
                    {tr("Приглашение от")} {invitation.ownerName}
                  </h2>
                  <p>
                    {invitation.roles
                      .map((r) =>
                        r === "RECIPIENT"
                          ? tr("Получатель")
                          : tr("Доверенное лицо"),
                      )
                      .join(", ")}
                  </p>
                  {!invitation.phoneVerified && (
                    <p>
                      {tr(
                        "Вернитесь в бот и отправьте свой контакт кнопкой в сообщении.",
                      )}
                    </p>
                  )}
                  <label className="mini-consent">
                    <input
                      type="checkbox"
                      checked={consent}
                      disabled={busy}
                      onChange={(e) => setConsent(e.target.checked)}
                    />
                    {tr(
                      "Согласен участвовать и передать владельцу мой публичный ключ",
                    )}
                  </label>
                  <button
                    disabled={busy || !consent || !invitation.phoneVerified}
                    onClick={() =>
                      run(async () => {
                        const value = await client.accept(
                          token,
                          consent,
                          i18n.language === "kk" ? "kk" : "ru",
                        );
                        setCode(value);
                        setToken("");
                        setInvitation(undefined);
                        await load("");
                      }, "Приглашение принято. Сверьте код с владельцем лично или по телефону.")
                    }
                  >
                    <Check size={18} aria-hidden="true" />
                    {tr("Принять приглашение")}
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
                    {tr("Отклонить")}
                  </button>
                </section>
              )}
              <section className="mini-card">
                <span className="mini-icon">
                  <ShieldCheck size={22} aria-hidden="true" />
                </span>
                <h2>{tr("Ключ устройства")}</h2>
                <p>
                  {me.keyStatus === "LOST"
                    ? tr("Ключ отмечен как потерянный")
                    : me.keyStatus === "NONE"
                      ? tr("Ключ ещё не зарегистрирован")
                      : tr("Ключ зарегистрирован")}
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
                  {tr("Проверить ключ")}
                </button>
                {code && (
                  <>
                    <p>{tr("Код безопасности")}</p>
                    <output
                      className="mini-safety"
                      aria-label={tr("Код безопасности")}
                    >
                      {code}
                    </output>
                    <p className="mini-hint">
                      {tr("Сверьте с владельцем лично или по телефону.")}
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
                    <span>{tr("Если ключ потеряется")}</span>
                  </button>
                  {keyHelp && (
                    <p id="mini-key-help-text">
                      {tr(
                        "Доступ к старым долям может быть утрачен. Замена ключа требует повторной сверки с владельцем.",
                      )}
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
                          {tr(
                            "Владелец не ответил на проверки. Подтвердите событие, только если знаете, что оно произошло.",
                          )}
                        </p>
                        <button
                          disabled={busy}
                          onClick={() => setOwnerToConfirm(role.ownerId)}
                        >
                          {tr("Подтвердить событие")}
                        </button>
                      </>
                    ) : role.status === "CONFIRMED" ? (
                      <>
                        <p>{tr("Ваше подтверждение записано.")}</p>
                        <button
                          disabled={busy}
                          onClick={() =>
                            run(async () => {
                              await api.withdraw(role.ownerId);
                              await load();
                            }, "Подтверждение отозвано.")
                          }
                        >
                          {tr("Отозвать подтверждение")}
                        </button>
                      </>
                    ) : (
                      <p>{tr("Сейчас подтверждение не требуется.")}</p>
                    )}
                    {ownerToConfirm === role.ownerId && (
                      <div className="mini-confirm">
                        <p>
                          {tr(
                            "Ваши доли будут зашифрованы для получателей и отправлены с подписью вашего ключа.",
                          )}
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
                          {tr("Я подтверждаю событие")}
                        </button>
                        <button
                          className="mini-secondary"
                          disabled={busy}
                          onClick={() => setOwnerToConfirm(undefined)}
                        >
                          {tr("Назад")}
                        </button>
                      </div>
                    )}
                  </section>
                ))}
              <section className="mini-card">
                <div className="mini-section-heading">
                  <span className="mini-icon">
                    <FolderLock size={22} aria-hidden="true" />
                  </span>
                  <h2>{tr("Капсулы")}</h2>
                  <span className="mini-count">{capsules.length}</span>
                </div>
                {!capsules.length && (
                  <div className="mini-empty">
                    <div className="mini-empty-art">
                      <CapsuleArtwork category="Личное сообщение" />
                    </div>
                    <h3>{tr("Пока нет капсул")}</h3>
                    <p>{tr("Они появятся здесь после передачи.")}</p>
                  </div>
                )}
                {capsules.map((c) => (
                  <div key={c.id}>
                    <h3>
                      {tr("От")} {c.ownerName}
                    </h3>
                    {c.status === "SCHEDULED" ? (
                      <p>{tr("Период ожидания ещё не завершён.")}</p>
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
                        {tr("Открыть капсулу")}
                      </button>
                    )}
                  </div>
                ))}
              </section>
              {opened && (
                <section
                  className="mini-card"
                  aria-label={tr("Открытая капсула")}
                  tabIndex={-1}
                  ref={openedPanel}
                >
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
                      {tr("При восстановлении обнаружены неподходящие доли:")}{" "}
                      {opened.invalidShares}.
                    </p>
                  )}
                  <button
                    className="mini-secondary"
                    onClick={() => setOpened(undefined)}
                  >
                    {tr("Закрыть капсулу")}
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
