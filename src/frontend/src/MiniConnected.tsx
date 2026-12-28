import { dateText } from "./date-text";
import { tr } from "./i18n";
import { useTranslation } from "react-i18next";
import React, { useEffect, useState, useRef } from "react";
import {
  MiniApi,
  MiniClient,
  MiniKeyStore,
  MiniError,
  CapsuleNotOpened,
  isFinal,
  miniMessage,
  type MiniMe,
  type Invitation,
  type ReceivedCapsule,
} from "./mini-api";
import { ApiError } from "./owner-api";
import { dropToken } from "./kept-token";
import type { SdkStorage } from "./telegram-sdk";
import { wipe, type CapsuleBundle } from "../../crypto-core/src/index";
import {
  ShieldCheck,
  RefreshCw,
  Mail,
  FolderLock,
  Info,
  CircleHelp,
} from "lucide-react";
import { MiniKeyCheck, keyFault, type KeyCheck } from "./MiniKeyCheck";
import { LegacyLetter } from "./components/LegacyLetter";
import { DecryptedFile } from "./components/DecryptedFile";
/** The remainder of a replacement is damaged: the key itself is still to be checked. */
function onlyDamagedRemainder(error: unknown) {
  if (!(error instanceof MiniError) || error.message !== "KEY_CORRUPT")
    throw error;
}
export function MiniConnected({
  initData,
  storage,
  invitationToken,
  keyCheck: checkAtLaunch = false,
  close,
}: {
  /** The bot asked for a key check: its result is shown, and then the app closes. */
  keyCheck?: boolean;
  /** Missing in a client that cannot close the Mini App. */
  close?: () => void;
  invitationToken: string;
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
  // Owners whose waiting period has begun: the confirmation cannot be withdrawn.
  const [final, setFinal] = useState<Set<string>>(new Set());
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
  const visibilityEpoch = useRef(0);
  const actionOrigin = useRef<HTMLButtonElement | null>(null);
  const focusKeyAfterLoad = useRef(false);
  useEffect(() => {
    if (!busy && focusKeyAfterLoad.current) {
      focusKeyAfterLoad.current = false;
      keyButton.current?.focus();
    }
  }, [busy]);
  const keyButton = useRef<HTMLButtonElement>(null);
  const confirmationPanel = useRef<HTMLDivElement>(null);
  const openedPanel = useRef<HTMLElement>(null);
  useEffect(() => {
    if (opened) openedPanel.current?.focus();
  }, [opened]);
  const [ownerToConfirm, setOwnerToConfirm] = useState<string>();
  useEffect(() => {
    if (ownerToConfirm) confirmationPanel.current?.focus();
  }, [ownerToConfirm]);
  const [reportPrompt, setReportPrompt] = useState<string>();
  const [lossPrompt, setLossPrompt] = useState(false);
  const lossPanel = useRef<HTMLDivElement>(null);
  const [showLoss, setShowLoss] = useState(false);
  useEffect(() => {
    if (!showLoss) return;
    setShowLoss(false);
    lossPanel.current?.focus();
    lossPanel.current?.scrollIntoView({ block: "center" });
  }, [showLoss]);
  const checkOnLoad = useRef(checkAtLaunch);
  // Every opening counts as a check (FR-CRY-10); without the button of the bot it is silent.
  const silentCheckDue = useRef(!checkAtLaunch);
  // Changes with a loss or a replacement: the result of an older check says nothing any more.
  const keyEpoch = useRef(0);
  const [keyCheck, setKeyCheck] = useState<KeyCheck>();
  // What became of a capsule that did not open; shown next to its button.
  const [capsuleNote, setCapsuleNote] = useState<{
    id: string;
    text: string;
  }>();
  const [declinePrompt, setDeclinePrompt] = useState<string>();
  const [keyHelp, setKeyHelp] = useState(false);
  const [token, setToken] = useState(invitationToken);
  function forgetInvitation() {
    dropToken("mura_invitation");
    setToken("");
    setInvitation(undefined);
    setConsent(false);
  }
  const [refreshFailed, setRefreshFailed] = useState(false);
  const [blockedCount, setBlockedCount] = useState(0);
  const [storageDiagnostic, setStorageDiagnostic] = useState<string>();
  const [storageBlocked, setStorageBlocked] = useState(false);
  useEffect(() => {
    api.onExpired = () => {
      visibilityEpoch.current++;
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
      visibilityEpoch.current++;
      setOpened(undefined);
      setCode("");
      setOwnerToConfirm(undefined);
      setReportPrompt(undefined);
    }
    function onVisibilityChange() {
      if (document.visibilityState === "hidden") hideSensitiveContent();
    }
    document.addEventListener("visibilitychange", onVisibilityChange);
    window.addEventListener("pagehide", hideSensitiveContent);
    return () => {
      visibilityEpoch.current++;
      document.removeEventListener("visibilitychange", onVisibilityChange);
      window.removeEventListener("pagehide", hideSensitiveContent);
    };
  }, []);
  async function load(inviteToken = token) {
    setStorageBlocked(false);
    const current = await api.me();
    setRefreshFailed(false);
    setMe(current);
    let invitationError: unknown;
    let usedInvitation = false;
    if (inviteToken) {
      try {
        setInvitation(await api.invitation(inviteToken));
      } catch (error) {
        if (!(error instanceof ApiError) || ![410, 422].includes(error.status))
          throw error;
        forgetInvitation();
        // The server refuses a cut or changed token before it looks for the invitation.
        if (error.status === 422)
          invitationError = new MiniError("INVITATION_DAMAGED");
        // After an acceptance the same button of the bot opens an already used link.
        else if (current.roles.length) usedInvitation = true;
        else invitationError = error;
      }
    }
    const reconciled = client.reconcileKey(current);
    if (silentCheckDue.current) {
      silentCheckDue.current = false;
      void checkSilently(current, reconciled);
    }
    await reconciled;
    setCapsules(
      current.roles.some((r) => r.roles.includes("RECIPIENT"))
        ? await api.capsules()
        : [],
    );
    setFinal(await api.finalConfirmations(current));
    if (invitationError) throw invitationError;
    if (usedInvitation)
      setMessage(
        "Эта ссылка уже использована или устарела. Если вы приняли приглашение, ничего делать не нужно.",
      );
  }
  /** Shows only that the key itself is unusable; the screen does not wait for the result. */
  async function checkSilently(current: MiniMe, reconciled: Promise<unknown>) {
    const epoch = keyEpoch.current;
    try {
      await reconciled.catch(onlyDamagedRemainder);
      if (current.keyStatus === "NONE" || current.keyStatus === "LOST") return;
      await client.proveKey(current);
    } catch (error) {
      if (keyFault(error) && epoch === keyEpoch.current)
        setKeyCheck({ status: "failed", error });
    }
  }
  /** Never registers, replaces or reports a key: the person does that in the key section. */
  async function runKeyCheck(): Promise<KeyCheck> {
    try {
      const current = await api.me();
      await client.reconcileKey(current).catch(onlyDamagedRemainder);
      if (current.keyStatus === "LOST") return { status: "lost" };
      if (current.keyStatus === "NONE") return { status: "none" };
      await client.checkKey();
      return { status: "passed" };
    } catch (error) {
      return { status: "failed", error };
    }
  }
  async function checkAndLoad() {
    setKeyCheck({ status: "running" });
    const result = await runKeyCheck();
    // A pass starts the countdown, so first the person's requests must be on the screen.
    if (result.status !== "passed") setKeyCheck(result);
    try {
      await load();
      if (result.status === "passed") setKeyCheck(result);
    } catch (error) {
      if (result.status === "passed") setKeyCheck({ ...result, stay: true });
      // The card already names the problem, for example no connection.
      if (result.status !== "failed" || keyFault(result.error)) throw error;
    }
  }
  /** Opens the panel in which the person confirms, with the task of now. */
  async function askToConfirm(ownerId: string) {
    const task = await api.task(ownerId);
    if (task.afterRelease) throw new MiniError("TASK_CHANGED");
    setBlockedCount(
      new Set(task.blockedRecipients.map((r) => r.recipientId)).size,
    );
    setOwnerToConfirm(ownerId);
  }
  /** The report asks everybody; this person then confirms like the others (FR-ACT-17). */
  async function reportEvent(ownerId: string) {
    try {
      await api.reportEvent(ownerId);
    } catch (error) {
      // Enough persons confirmed already: that is no error for this person.
      if (error instanceof ApiError && error.code === "WAITING_PERIOD")
        throw new MiniError("ENOUGH_CONFIRMATIONS");
      throw error;
    }
    setReportPrompt(undefined);
    await load();
    await askToConfirm(ownerId);
  }
  async function run(action: () => Promise<void>, success?: string) {
    setBusy(true);
    setMessage("");
    setCapsuleNote(undefined);
    setKeyCheck((c) => (c?.status === "passed" ? { ...c, stay: true } : c));
    setStorageDiagnostic(undefined);
    try {
      await action();
      if (success) setMessage(success);
    } catch (error) {
      setMessage(miniMessage(error));
      setStorageDiagnostic(
        error instanceof MiniError ? error.diagnostic : undefined,
      );
      if (
        error instanceof MiniError &&
        ["KEY_CORRUPT", "KEY_RESTORE_REQUIRED"].includes(error.message)
      )
        setStorageBlocked(true);
    } finally {
      setBusy(false);
    }
  }
  useEffect(() => {
    // A second run of this effect (StrictMode) does not check again.
    const check = checkOnLoad.current;
    checkOnLoad.current = false;
    void run(check ? checkAndLoad : load);
  }, []);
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
      <div
        className={message ? "mini-message" : "sr-only"}
        role="status"
        aria-atomic="true"
      >
        {message && (
          <>
            <Info size={18} aria-hidden="true" />
            <div>
              <p>{tr(message)}</p>
              {storageDiagnostic && (
                <small>
                  {tr("Код:")} {storageDiagnostic}
                </small>
              )}
            </div>
          </>
        )}
      </div>
      {refreshFailed && (
        <p role="status">
          {tr(
            "Действие выполнено, но обновить экран не удалось. Нажмите «Обновить», чтобы проверить состояние.",
          )}
        </p>
      )}
      {expired ? (
        <p>{tr("Откройте приложение заново через бота.")}</p>
      ) : (
        <>
          {keyCheck && (
            <MiniKeyCheck
              check={keyCheck}
              busy={busy}
              canReport={
                !!me && me.keyStatus !== "NONE" && me.keyStatus !== "LOST"
              }
              waiting={
                !!(token && invitation) ||
                !!me?.roles.some((r) =>
                  ["CONFIRMATION_REQUESTED", "SHARE_REQUESTED"].includes(
                    r.status,
                  ),
                )
              }
              close={checkAtLaunch ? close : undefined}
              onRetry={() => run(checkAndLoad)}
              onLost={() => {
                setLossPrompt(true);
                setShowLoss(true);
              }}
            />
          )}
          {busy && !me && <p role="status">{tr("Подключаемся…")}</p>}
          {!busy && !me && keyCheck?.status !== "failed" && (
            <button onClick={() => run(load)}>
              {tr("Повторить подключение")}
            </button>
          )}
          {me && (
            <>
              {token && invitation && (
                <section className="mini-card mini-invitation">
                  <div className="mini-card-heading">
                    <span className="mini-icon">
                      <Mail size={22} aria-hidden="true" />
                    </span>
                    <h2>{tr("Вас приглашают")}</h2>
                  </div>
                  <p>
                    {tr("Кто приглашает:")}{" "}
                    <strong>{invitation.ownerName}</strong>
                  </p>
                  <p className="mini-role">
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
                    <span>
                      {tr(
                        "Согласен участвовать и передать владельцу мой публичный ключ",
                      )}
                    </span>
                  </label>
                  <button
                    disabled={
                      busy ||
                      storageBlocked ||
                      !consent ||
                      !invitation.phoneVerified
                    }
                    onClick={() =>
                      run(async () => {
                        const epoch = visibilityEpoch.current;
                        const value = await client.accept(
                          token,
                          consent,
                          i18n.language === "kk" ? "kk" : "ru",
                        );
                        if (
                          epoch === visibilityEpoch.current &&
                          document.visibilityState !== "hidden"
                        )
                          setCode(value);
                        forgetInvitation();
                        try {
                          await load("");
                        } catch {
                          setRefreshFailed(true);
                        }
                        focusKeyAfterLoad.current = true;
                      }, "Приглашение принято. Сверьте код с владельцем лично или по телефону.")
                    }
                  >
                    {tr("Принять приглашение")}
                  </button>
                  <button
                    className="mini-secondary"
                    disabled={busy}
                    onClick={() =>
                      run(async () => {
                        await api.decline(token);
                        forgetInvitation();
                        setMe(await api.me());
                      }, "Приглашение отклонено.")
                    }
                  >
                    {tr("Отклонить")}
                  </button>
                </section>
              )}
              <section className="mini-card mini-key">
                <div className="mini-card-heading">
                  <span className="mini-icon">
                    <ShieldCheck size={22} aria-hidden="true" />
                  </span>
                  <h2>{tr("Ваш ключ")}</h2>
                </div>
                <p className="mini-hint">
                  {tr(
                    "Ключ подтверждает ваши действия в MURA. Сам ключ не нужно копировать или отправлять владельцу.",
                  )}
                </p>
                <p>
                  {me.keyStatus === "LOST"
                    ? tr("Ключ отмечен как потерянный")
                    : me.keyStatus === "NONE"
                      ? tr("Ключ ещё не зарегистрирован")
                      : tr("Ключ зарегистрирован")}
                </p>
                <button
                  ref={keyButton}
                  disabled={
                    busy || me.keyStatus === "NONE" || me.keyStatus === "LOST"
                  }
                  onClick={() =>
                    run(async () => {
                      const epoch = visibilityEpoch.current;
                      await client.checkKey();
                      const value = await client.code();
                      setKeyCheck(undefined);
                      if (
                        epoch === visibilityEpoch.current &&
                        document.visibilityState !== "hidden"
                      )
                        setCode(value);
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
                      {tr(
                        "Прочитайте эти 12 цифр владельцу лично или по телефону. Это постоянный отпечаток ключа, а не код входа из аутентификатора.",
                      )}
                    </p>
                  </>
                )}
                {me.keyStatus !== "NONE" && me.keyStatus !== "LOST" && (
                  <button
                    className="mini-secondary"
                    disabled={busy}
                    onClick={() => setLossPrompt(!lossPrompt)}
                  >
                    {tr("Сообщить о потере ключа")}
                  </button>
                )}
                {lossPrompt && (
                  <div
                    className="mini-confirm"
                    ref={lossPanel}
                    tabIndex={-1}
                    role="group"
                    aria-label={tr("Потеря ключа")}
                  >
                    <p>
                      {tr(
                        "Старый ключ больше не будет приниматься. Владельцам придётся сверить новый код и обновить доли. Старые данные могут стать недоступны.",
                      )}
                    </p>
                    <button
                      disabled={busy}
                      onClick={() =>
                        run(async () => {
                          keyEpoch.current++;
                          await client.reportLost();
                          setCode("");
                          setLossPrompt(false);
                          setKeyCheck(undefined);
                          await load();
                        }, "Потеря ключа отмечена. Теперь можно зарегистрировать новый ключ.")
                      }
                    >
                      {tr("Подтвердить потерю")}
                    </button>
                    <button
                      className="mini-secondary"
                      disabled={busy}
                      onClick={() => setLossPrompt(false)}
                    >
                      {tr("Назад")}
                    </button>
                  </div>
                )}
                {me.keyStatus === "LOST" && (
                  <>
                    <p>
                      {tr(
                        "Новый ключ сохранится на этом устройстве. После регистрации сверьте новый код с каждым владельцем.",
                      )}
                    </p>
                    <button
                      disabled={busy}
                      onClick={() =>
                        run(async () => {
                          const epoch = visibilityEpoch.current;
                          keyEpoch.current++;
                          const value = await client.replaceLostKey();
                          if (
                            epoch === visibilityEpoch.current &&
                            document.visibilityState !== "hidden"
                          )
                            setCode(value);
                          await load();
                        }, "Новый ключ зарегистрирован. Нужна повторная сверка с владельцами.")
                      }
                    >
                      {tr("Создать и зарегистрировать новый ключ")}
                    </button>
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
                  <p id="mini-key-help-text" hidden={!keyHelp}>
                    {tr(
                      "Доступ к старым долям может быть утрачен. Замена ключа требует повторной сверки с владельцем.",
                    )}
                  </p>
                </div>
              </section>
              {me.roles.map((role) => (
                <section className="mini-card" key={role.ownerId}>
                  <h2>{role.ownerName}</h2>
                  {role.status === "SHARE_REQUESTED" ? (
                    <>
                      <p>
                        {tr(
                          "Получатель не смог открыть уже переданную капсулу (отправитель: {{name}}): подходящих частей ключа не хватило. Нужна ваша часть.",
                          { name: role.ownerName },
                        )}
                      </p>
                      <p>
                        {tr(
                          "Это не подтверждение события. Получатели и сроки не изменятся, но с вашей частью капсула может открыться. Решать вам. Если владелец на связи, не передавайте свою часть и сообщите ему.",
                        )}
                      </p>
                      <button
                        disabled={busy}
                        onClick={() =>
                          run(async () => {
                            await client.sendNewShare(role.ownerId);
                            try {
                              await load();
                            } catch {
                              setRefreshFailed(true);
                            }
                          }, "Часть ключа передана. Бот сообщит получателю.")
                        }
                      >
                        {tr("Передать часть ключа")}
                      </button>
                    </>
                  ) : role.roles.includes("TRUSTED_PERSON") &&
                    role.status === "CONFIRMATION_REQUESTED" ? (
                    <>
                      <p>
                        {tr(
                          "Нужно ваше подтверждение: владелец не ответил на проверки, или другое доверенное лицо сообщило о событии. Подтвердите, только если знаете, что оно произошло.",
                        )}
                      </p>
                      <button
                        disabled={busy}
                        onClick={(event) => {
                          actionOrigin.current = event.currentTarget;
                          void run(() => askToConfirm(role.ownerId));
                        }}
                      >
                        {tr("Подтвердить событие")}
                      </button>
                    </>
                  ) : role.status === "CONFIRMED" && final.has(role.ownerId) ? (
                    <>
                      <p>{tr("Ваше подтверждение записано.")}</p>
                      <p>
                        {tr(
                          "Отозвать его уже нельзя: идёт период ожидания перед передачей.",
                        )}
                      </p>
                      <p>
                        {tr(
                          "Если владелец на связи, сразу попросите его открыть кабинет, раздел «Передача», и нажать «Отменить передачу».",
                        )}
                      </p>
                    </>
                  ) : role.status === "CONFIRMED" ? (
                    <>
                      <p>{tr("Ваше подтверждение записано.")}</p>
                      <button
                        disabled={busy}
                        onClick={() =>
                          run(async () => {
                            try {
                              const task = await api.task(role.ownerId);
                              await api.withdraw(
                                role.ownerId,
                                task.activationId,
                              );
                            } catch (error) {
                              // The waiting period began meanwhile: the card explains what to do.
                              if (isFinal(error)) await load();
                              throw error instanceof MiniError &&
                                error.message === "NO_SHARES"
                                ? new MiniError("NO_SHARES_TO_WITHDRAW")
                                : error;
                            }
                            await load();
                          }, "Подтверждение отозвано.")
                        }
                      >
                        {tr("Отозвать подтверждение")}
                      </button>
                    </>
                  ) : (
                    <>
                      <p>{tr("Сейчас подтверждение не требуется.")}</p>
                      {role.roles.includes("TRUSTED_PERSON") &&
                        role.status === "ACCEPTED" && (
                          <button
                            className="mini-secondary"
                            disabled={busy}
                            aria-expanded={reportPrompt === role.ownerId}
                            onClick={() => setReportPrompt(role.ownerId)}
                          >
                            {tr("Сообщить о событии")}
                          </button>
                        )}
                    </>
                  )}
                  {reportPrompt === role.ownerId && (
                    <div
                      className="mini-confirm"
                      role="group"
                      aria-label={tr("Сообщить о событии")}
                    >
                      <p>
                        {tr(
                          "Сообщайте, только если знаете, что с владельцем случилось что-то серьёзное. Ждать пропущенных проверок не нужно.",
                        )}
                      </p>
                      <p>
                        {tr(
                          "Владелец сразу получит уведомление и сможет всё отменить. Остальных доверенных лиц мы попросим подтвердить событие. Когда подтверждений хватит, начнётся период ожидания.",
                        )}
                      </p>
                      <button
                        disabled={busy}
                        onClick={(event) => {
                          actionOrigin.current = event.currentTarget;
                          void run(
                            () => reportEvent(role.ownerId),
                            "Сообщение создано, запросы доверенным лицам отправляются. Теперь подтвердите событие сами.",
                          );
                        }}
                      >
                        {tr("Да, сообщить")}
                      </button>
                      <button
                        className="mini-secondary"
                        disabled={busy}
                        onClick={() => setReportPrompt(undefined)}
                      >
                        {tr("Назад")}
                      </button>
                    </div>
                  )}
                  {role.status === "CONFIRMATION_REQUESTED" &&
                    ownerToConfirm === role.ownerId && (
                    <div
                      className="mini-confirm"
                      ref={confirmationPanel}
                      tabIndex={-1}
                      role="group"
                      aria-label={tr("Подтвердить событие")}
                      onKeyDown={(event) => {
                        if (event.key === "Escape" && !busy) {
                          setOwnerToConfirm(undefined);
                          actionOrigin.current?.focus();
                        }
                      }}
                    >
                      {blockedCount > 0 && (
                        <p>
                          {tr(
                            "Получателей без доступного ключа: {{count}}. Они не получат данные в этой активации. Остальные получатели продолжат участие.",
                            { count: blockedCount },
                          )}
                        </p>
                      )}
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
                        onClick={() => {
                          setOwnerToConfirm(undefined);
                          actionOrigin.current?.focus();
                        }}
                      >
                        {tr("Назад")}
                      </button>
                    </div>
                  )}
                  <button
                    className="mini-secondary"
                    disabled={busy}
                    onClick={() => setDeclinePrompt(role.ownerId)}
                  >
                    {tr("Отказаться от участия")}
                  </button>
                  {declinePrompt === role.ownerId && (
                    <div
                      className="mini-confirm"
                      role="group"
                      aria-label={tr("Отказ от участия")}
                    >
                      <p>
                        {tr(
                          "Все ваши роли у этого владельца будут прекращены. Владелец получит уведомление. Это не удалит скачанные ранее данные.",
                        )}
                      </p>
                      <button
                        disabled={busy}
                        onClick={() =>
                          run(async () => {
                            await client.declineRole(role.ownerId);
                            setDeclinePrompt(undefined);
                            await load();
                          }, "Участие прекращено.")
                        }
                      >
                        {tr("Подтвердить отказ")}
                      </button>
                      <button
                        className="mini-secondary"
                        disabled={busy}
                        onClick={() => setDeclinePrompt(undefined)}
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
                      <LegacyLetter />
                    </div>
                    <h3>{tr("Пока нет капсул")}</h3>
                    <p>{tr(
                        "Здесь видны капсулы, которые вам уже передали. Получить их можно, только если до передачи владелец сверил ваш код безопасности.",
                      )}</p>
                  </div>
                )}
                {capsules.map((c) => (
                  <div key={c.id}>
                    <h3>
                      {tr("Отправитель:")} {c.ownerName}
                    </h3>
                    {c.status === "SCHEDULED" ? (
                      <p>
                        {c.availableFrom
                          ? tr("Будет доступна {{date}}", {
                              date: dateText(c.availableFrom, i18n.language),
                            })
                          : tr("Капсула откроется позже.")}
                      </p>
                    ) : (
                      <button
                        disabled={busy}
                        onClick={(event) => {
                          actionOrigin.current = event.currentTarget;
                          const epoch = visibilityEpoch.current;
                          void run(async () => {
                            const value = await client
                              .open(c.id)
                              .catch((error) => {
                                if (!(error instanceof CapsuleNotOpened))
                                  throw error;
                                setCapsuleNote({
                                  id: c.id,
                                  text: miniMessage(error),
                                });
                              });
                            if (!value) return;
                            if (
                              document.visibilityState === "hidden" ||
                              epoch !== visibilityEpoch.current
                            ) {
                              value.bundle.files.forEach((f) => wipe(f.data));
                              return;
                            }
                            setOpened(value);
                          });
                        }}
                      >
                        {tr("Открыть капсулу")}
                      </button>
                    )}
                    <div
                      className={
                        capsuleNote?.id === c.id ? "mini-message" : "sr-only"
                      }
                      role="status"
                    >
                      {capsuleNote?.id === c.id && (
                        <>
                          <Info size={18} aria-hidden="true" />
                          <p>{tr(capsuleNote.text)}</p>
                        </>
                      )}
                    </div>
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
                    <DecryptedFile key={i} file={f} />
                  ))}
                  {opened.invalidShares > 0 && (
                    <p>
                      {tr("При восстановлении обнаружены неподходящие доли:")}{" "}
                      {opened.invalidShares}.
                    </p>
                  )}
                  <button
                    className="mini-secondary"
                    onClick={() => {
                      setOpened(undefined);
                      actionOrigin.current?.focus();
                    }}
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
