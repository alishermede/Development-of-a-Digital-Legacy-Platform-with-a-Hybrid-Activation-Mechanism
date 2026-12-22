import {
  createWorkspaceActivity,
  watchWorkspaceRefresh,
} from "./workspace-activity";
import { OwnerAccountPanel } from "./OwnerAccountPanel";
import { ActivationActions } from "./ActivationActions";
import { AccountSecurity } from "./AccountSecurity";
import { KeyUpdateNotice } from "./KeyUpdateNotice";
import { useKeyUpdater } from "./use-key-updater";
import { whoConfirms } from "./key-update-messages";
import { processKey } from "./process-note";
import React, { useCallback, useEffect, useRef, useState } from "react";
import {
  Plus,
  FolderLock,
  Users,
  Settings2,
  LogOut,
  RefreshCw,
  FileText,
  Upload,
  ShieldCheck,
  Send,
} from "lucide-react";
import { Dialog } from "./components/Dialog";
import { DecryptedFile } from "./components/DecryptedFile";
import { BrandMark } from "./components/BrandMark";
import { LegacyLetter } from "./components/LegacyLetter";
import { AddressBook } from "./components/AddressBook";
import { ActivationJourney } from "./components/ActivationJourney";
import { Feedback } from "./components/Feedback";
import { CopyField } from "./components/CopyField";
import {
  canResend,
  compareBlocker,
  initials,
  invitationText,
  trustChangeNotes,
} from "./person-view";
import { loadWorkspace, type AuditEvent } from "./workspace-loader";
import {
  CabinetApi,
  CabinetError,
  cabinetMessage,
  capsuleSaveBlockers,
  holderNames,
  splitText,
  splitToken,
  shareHolders,
  isKnownTimeZone,
  knownTimeZones,
  IncompleteSave,
  type Workspace,
  type Person,
  type CapsuleView,
  type SaveStage,
  type Settings,
  type Activation,
} from "./cabinet-api";
import { OwnerApi, type UnlockedOwner } from "./owner-api";
import { wipe, type CapsuleBundle } from "../../crypto-core/src/index";
import "./styles.css";
import "./motion.css";
import "./visual.css";
import "./workspace.css";
import "./workspace-refinement.css";

const mock = import.meta.env.MODE === "mock";
const pageTitles: Record<string, string> = {
  capsules: "Капсулы",
  people: "Близкие люди",
  activation: "Передача",
  settings: "Настройки",
};
const pageDescriptions: Record<string, string> = {
  capsules: "Сообщения и файлы для выбранных получателей.",
  people: "Приглашения, роли и сверка ключей.",
  activation: "Проверки связи, подтверждения и история передачи.",
  settings: "Ваш аккаунт и условия передачи данных.",
};
const stateNames: Record<string, string> = {
  NOT_ARMED: "Передача не запущена",
  ACTIVE: "На связи",
  CHECK_IN_PENDING: "Ждём вашего ответа",
  AWAITING_CONFIRMATION: "Ожидаются подтверждения",
  WAITING_PERIOD: "Период ожидания",
  RELEASED: "Данные переданы",
  CANCELLED: "Передача отменена",
};
const stages: Record<SaveStage, string> = {
  encrypting: "Шифруем на устройстве",
  creating: "Создаём капсулу",
  uploading: "Загружаем зашифрованные данные",
  committing: "Подтверждаем сохранение",
};
export function ConnectedCabinet({
  api,
  owner,
  onLogout,
  onDeleted,
  onLoginAgain,
}: {
  api: OwnerApi;
  owner: UnlockedOwner;
  onLogout: () => void;
  onDeleted: () => void;
  onLoginAgain: (message: string, error?: boolean) => void;
}) {
  const [client] = useState(() => new CabinetApi(api, owner));
  const [data, setData] = useState<Workspace>();
  const [page, setPage] = useState(() => {
    const requested = location.hash.slice(1);
    return Object.prototype.hasOwnProperty.call(pageTitles, requested)
      ? requested
      : "capsules";
  });
  function navigate(next: string) {
    setMessage("");
    setMessageError(false);
    setPersonError(undefined);
    setPage(next);
    window.scrollTo({ top: 0, behavior: "auto" });
    history.replaceState(
      history.state,
      "",
      `${location.pathname}${location.search}#${next}`,
    );
  }
  const [busy, setBusy] = useState(false);
  // A password change is running: leaving the page would lose its result.
  const [stay, setStay] = useState(false);
  const [loading, setLoading] = useState(true);
  const [message, setMessage] = useState("");
  const [messageError, setMessageError] = useState(false);
  const [events, setEvents] = useState<AuditEvent[]>();
  const [activity] = useState(createWorkspaceActivity);
  useEffect(() => {
    const record = (event: Event) => activity.record(event);
    window.addEventListener("pointerdown", record, true);
    window.addEventListener("keydown", record, true);
    return () => {
      window.removeEventListener("pointerdown", record, true);
      window.removeEventListener("keydown", record, true);
    };
  }, [activity]);
  const requestVersion = useRef(0);
  const shownActivation = useRef<Activation>();
  const [refreshedAt, setRefreshedAt] = useState<Date>();
  const [create, setCreate] = useState(false);
  const [invite, setInvite] = useState(false);
  const [compare, setCompare] = useState<Person>();
  const [opened, setOpened] = useState<{
    capsule: CapsuleView;
    bundle: CapsuleBundle;
  }>();
  const [remove, setRemove] = useState<CapsuleView>();
  const [link, setLink] = useState<{ url: string; resent?: boolean }>();
  const [editPerson, setEditPerson] = useState<Person>();
  const [removePerson, setRemovePerson] = useState<Person>();
  const [personError, setPersonError] = useState<{
    id: string;
    text: string;
  }>();
  const [fixtures, setFixtures] = useState<Record<string, string>>();
  function openInvite() {
    if (!owner.session.name?.trim()) {
      navigate("settings");
      setMessageError(true);
      setMessage(
        "Сначала сохраните своё имя. Так близкие узнают, кто прислал приглашение.",
      );
      return;
    }
    setInvite(true);
  }
  const reload = useCallback(async () => {
    const version = ++requestVersion.current;
    setLoading(true);
    try {
      const result = await loadWorkspace(client, page === "activation");
      if (version !== requestVersion.current) return false;
      const { activation } = result.workspace;
      // A result of the old state may contradict the new one. A result of the action that
      // changed the state is set after this.
      if (
        shownActivation.current &&
        processKey(shownActivation.current) !== processKey(activation)
      ) {
        setMessage("");
        setMessageError(false);
      }
      shownActivation.current = activation;
      setData(result.workspace);
      setEvents(result.events);
      setRefreshedAt(new Date());
      return true;
    } catch (e) {
      if (version !== requestVersion.current) return false;
      setMessageError(true);
      setMessage(cabinetMessage(e));
      return false;
    } finally {
      if (version === requestVersion.current) setLoading(false);
    }
  }, [client, page]);
  useEffect(() => {
    void reload();
    return () => {
      requestVersion.current++;
    };
  }, [reload]);
  const {
    updater,
    state: keyUpdate,
    updating,
  } = useKeyUpdater(client, owner, () => void reload());
  useEffect(() => {
    if (data && !busy && !stay) updater?.consider(data);
  }, [updater, data, busy, stay]);
  // Changes wait for the key update; reading does not.
  const blocked = busy || updating;
  useEffect(() => {
    if (page !== "activation") return;
    return watchWorkspaceRefresh(
      activity,
      () => {
        void reload();
      },
      () => !busy && !loading && !updating,
    );
  }, [page, busy, loading, updating, reload, activity]);
  useEffect(
    () => () => {
      opened?.bundle.files.forEach((f) => wipe(f.data));
    },
    [opened],
  );
  async function run(action: () => Promise<unknown>, success?: string) {
    setBusy(true);
    setPersonError(undefined);
    setMessage("");
    setMessageError(false);
    try {
      await action();
      const refreshed = await reload();
      if (success && refreshed) setMessage(success);
    } catch (e) {
      setMessageError(true);
      setMessage(cabinetMessage(e));
    } finally {
      setBusy(false);
    }
  }
  // The pressed button disappears with its notice or message, sometimes only after several
  // renders; then focus goes to the content and not to the start of the page.
  const keepFocus = useRef(false);
  useEffect(() => {
    if (!keepFocus.current || document.querySelector('[role="dialog"]')) return;
    const frame = requestAnimationFrame(() => {
      const main = document.getElementById("workspace-content");
      const active = document.activeElement;
      if (active === document.body || active === null)
        main?.focus({ preventScroll: true });
      else if (active.closest(".key-update")) return;
      keepFocus.current = false;
    });
    return () => cancelAnimationFrame(frame);
  });
  // The button that opened the dialog may be gone, so focus would fall to the page.
  async function finishPersonChange(success: string) {
    await run(async () => {}, success);
    if (document.activeElement === document.body)
      document.getElementById("workspace-content")?.focus();
  }
  // A refusal is shown on the person's card; the list is refreshed either way.
  async function resend(person: Person) {
    await run(async () => {
      try {
        const created = await client.resendInvitation(person.id);
        setLink({ url: created.botLink, resent: true });
      } catch (e) {
        setPersonError({
          id: person.id,
          text: cabinetMessage(e, "personName"),
        });
      }
    });
  }
  async function open(capsule: CapsuleView) {
    setBusy(true);
    setMessage("");
    setMessageError(false);
    try {
      const result = await client.open(capsule.id);
      setOpened({ capsule, bundle: result.bundle });
    } catch (e) {
      setMessageError(true);
      setMessage(cabinetMessage(e));
    } finally {
      setBusy(false);
    }
  }
  return (
    <div className="shell connected-shell">
      <a className="workspace-skip" href="#workspace-content">
        К содержимому
      </a>
      <aside className="sidebar">
        <a className="brand" href="./">
          <BrandMark />
        </a>
        <nav aria-label="Разделы кабинета">
          {[
            ["capsules", "Капсулы", FolderLock],
            ["people", "Близкие люди", Users],
            ["activation", "Передача", Send],
            ["settings", "Настройки", Settings2],
          ].map(([id, label, Icon]) => {
            const Glyph = Icon as typeof FolderLock;
            return (
              <button
                key={String(id)}
                className={page === id ? "selected" : ""}
                aria-current={page === id ? "page" : undefined}
                disabled={stay}
                onClick={() => navigate(String(id))}
              >
                <Glyph size={19} aria-hidden="true" />
                {String(label)}
              </button>
            );
          })}
        </nav>
        <div className="sidebar-bottom">
          <span className="workspace-account-name">
            {owner.session.name || "Ваш аккаунт"}
          </span>
          <p className="workspace-email">{owner.session.email}</p>
          <button className="help-link" onClick={onLogout}>
            <LogOut size={18} />
            Выйти
          </button>
        </div>
      </aside>
      <div className="main-shell">
        <div className="workspace-topbar">
          <span>
            Ваше пространство{" "}
            <span className="workspace-breadcrumb">/ {pageTitles[page]}</span>
          </span>
          <span>Личный кабинет</span>
        </div>
        <main
          id="workspace-content"
          className={`workspace-page page-${page}`}
          tabIndex={-1}
        >
          {mock && (
            <p className="test-server-banner">
              Тестовый сервер. Данные хранятся только до его перезапуска.
              Уведомления не отправляются.
            </p>
          )}
          <div className="page-heading">
            <div>
              <h1>{pageTitles[page]}</h1>
              <p className="workspace-page-description">
                {pageDescriptions[page]}
              </p>
            </div>
            <div className="workspace-actions">
              <button
                className="icon-button"
                aria-label="Обновить данные"
                onClick={() => {
                  setMessage("");
                  void reload();
                }}
                disabled={loading || busy}
              >
                <RefreshCw size={19} />
              </button>
              <span className="workspace-sync" role="status">
                {loading
                  ? "Обновляем…"
                  : refreshedAt
                    ? `Обновлено в ${refreshedAt.toLocaleTimeString("ru-RU", { hour: "2-digit", minute: "2-digit", second: "2-digit" })}`
                    : ""}
              </span>
              {page === "capsules" && !!data?.capsules.length && (
                <button
                  className="button primary"
                  disabled={!data || blocked}
                  onClick={() => setCreate(true)}
                >
                  <Plus size={18} />
                  Создать капсулу
                </button>
              )}
              {page === "people" && (
                <button
                  className="button primary"
                  disabled={blocked}
                  onClick={openInvite}
                >
                  <Plus size={18} />
                  Пригласить
                </button>
              )}
            </div>
          </div>
          {message && (
            <Feedback
              error={messageError}
              onClose={() => {
                keepFocus.current = true;
                setMessage("");
              }}
            >
              {message}
            </Feedback>
          )}
          <KeyUpdateNotice
            state={keyUpdate}
            disabled={blocked}
            onRetry={() => {
              keepFocus.current = true;
              updater?.retry();
            }}
            onApprove={(token) => {
              keepFocus.current = true;
              updater?.approve(token);
            }}
            onArm={() => {
              keepFocus.current = true;
              updater?.armAgain();
            }}
            onClose={() => {
              keepFocus.current = true;
              updater?.dismiss();
            }}
            onCompare={setCompare}
            onActivation={
              page === "activation" ? undefined : () => navigate("activation")
            }
          />
          {page !== "settings" && !owner.session.name && (
            <div className="workspace-name-prompt">
              <p>Укажите имя, чтобы близкие узнали ваше приглашение.</p>
              <button
                className="button secondary"
                onClick={() => navigate("settings")}
              >
                Добавить имя
              </button>
            </div>
          )}
          {page === "settings" && (
            <OwnerAccountPanel
              paused={updating}
              api={api}
              owner={owner}
              changed={async () => {
                setMessage("");
                setMessageError(false);
                await reload();
              }}
            />
          )}
          {loading && !data && <p role="status">Загружаем данные…</p>}
          {!loading && !data && (
            <section className="empty">
              <h2>Данные недоступны</h2>
              <button className="button secondary" onClick={reload}>
                Попробовать снова
              </button>
            </section>
          )}
          {data && (
            <>
              {page === "capsules" && (
                <section className="workspace-story">
                  <div className="workspace-story__copy">
                    <span className="workspace-eyebrow">Письма и файлы</span>
                    <h2>
                      {data.capsules.length
                        ? "Ваши письма и документы"
                        : "Подготовьте письмо близким"}
                    </h2>
                    <p>Добавьте сообщение или файлы и выберите получателей.</p>
                    {!data.capsules.length && (
                      <button
                        className="button primary"
                        disabled={blocked}
                        onClick={() => setCreate(true)}
                      >
                        Создать первую капсулу
                      </button>
                    )}
                    {!!data.capsules.length && (
                      <span className="workspace-story__count">
                        Капсул в хранилище{" "}
                        <strong>{data.capsules.length}</strong>
                      </span>
                    )}
                  </div>
                  <div className="workspace-story__art">
                    <LegacyLetter />
                  </div>
                </section>
              )}
              {page === "people" && (
                <section className="workspace-story workspace-story--people">
                  <div className="workspace-story__copy">
                    <span className="workspace-eyebrow">Люди рядом</span>
                    <h2>Доверенные лица и получатели</h2>
                    <p>
                      Доверенные лица подтверждают событие. Получатели открывают
                      переданные им капсулы.
                    </p>
                    <span className="workspace-story__count">
                      Добавлено людей <strong>{data.persons.length}</strong>
                    </span>
                  </div>
                  <div className="workspace-story__art">
                    <AddressBook />
                  </div>
                </section>
              )}
              {(page === "capsules" || page === "activation") && (
                <>
                  {page === "activation" && (
                    <ActivationJourney state={data.activation.state} />
                  )}
                  <section
                    className={`workspace-activation ${page === "capsules" ? "is-compact" : ""}`}
                  >
                    <ShieldCheck size={24} />
                    <div>
                      <strong>
                        {stateNames[data.activation.state] ||
                          data.activation.state}
                      </strong>
                      {data.activation.nextCheckInAt && (
                        <p>
                          Следующая проверка:{" "}
                          {new Date(
                            data.activation.nextCheckInAt,
                          ).toLocaleString("ru-RU")}
                        </p>
                      )}
                      {data.activation.deliveryFault && (
                        <p>Есть проблема с доставкой уведомлений.</p>
                      )}
                      {data.activation.rekeyRequired && (
                        <p>
                          После отмены капсулам нужны новые ключи. Пока они не
                          обновлены, передача не начнётся.
                        </p>
                      )}
                      {data.activation.readinessIssues.length > 0 && (
                        <p>
                          Условия передачи ещё не выполнены:{" "}
                          {data.activation.readinessIssues.length}.
                        </p>
                      )}
                    </div>
                    <button
                      className="button secondary"
                      disabled={
                        blocked ||
                        !["ACTIVE", "CHECK_IN_PENDING"].includes(
                          data.activation.state,
                        )
                      }
                      onClick={() =>
                        run(() => client.checkIn(), "Ответ сохранён.")
                      }
                    >
                      Со мной всё хорошо
                    </button>
                    {page === "capsules" && (
                      <button
                        className="button secondary"
                        onClick={() => navigate("activation")}
                      >
                        Управление передачей
                      </button>
                    )}
                  </section>
                  {page === "activation" && (
                    <ActivationActions
                      api={api}
                      owner={owner}
                      state={data.activation}
                      paused={updating}
                      changed={async () => {
                        await reload();
                        return shownActivation.current;
                      }}
                      history={events}
                      refreshing={loading}
                    />
                  )}
                  {page === "capsules" && data.capsules.length > 0 && (
                    <div className="capsule-grid">
                      {data.capsules.map((c) => (
                        <article className="capsule-card" key={c.id}>
                          <button
                            className="workspace-card-open"
                            disabled={
                              busy || c.keyVersion === 0 || c.unreadable
                            }
                            onClick={() => open(c)}
                          >
                            <span className="capsule-file-mark">
                              <FileText
                                size={26}
                                strokeWidth={1.4}
                                aria-hidden="true"
                              />
                            </span>
                            <span
                              className={`status ${c.keyVersion === 0 ? "draft" : ""}`}
                            >
                              {c.keyVersion === 0
                                ? "Сохранение не завершено"
                                : c.sharesReady
                                  ? "Данные сохранены"
                                  : "Нужны доли ключа"}
                            </span>
                            <h3>{c.title}</h3>
                            <p>
                              {c.recipientIds
                                .map(
                                  (id) =>
                                    data.persons.find((p) => p.id === id)
                                      ?.name || "Получатель недоступен",
                                )
                                .join(", ")}
                            </p>
                          </button>
                          <button
                            className="text-button"
                            disabled={blocked}
                            onClick={() => setRemove(c)}
                          >
                            Удалить
                          </button>
                        </article>
                      ))}
                    </div>
                  )}
                </>
              )}
              {page === "people" && (
                <>
                  {data.persons.length === 0 && (
                    <section className="empty">
                      <h2>Пригласите близкого человека</h2>
                      <p>Назначьте доверенное лицо или получателя капсулы.</p>
                      <button
                        className="button primary"
                        disabled={blocked}
                        onClick={openInvite}
                      >
                        Создать приглашение
                      </button>
                    </section>
                  )}
                  <div className="people-grid">
                    {data.persons.map((p) => (
                      <article className="person-card" key={p.id}>
                        <div className="person-card__heading">
                          <span className="avatar large" aria-hidden="true">
                            {initials(p.name ?? "") || "?"}
                          </span>
                          <div>
                            <h3>{p.name ?? "Имя удалено"}</h3>
                            {p.phoneMasked && (
                              <p className="person-phone">{p.phoneMasked}</p>
                            )}
                          </div>
                        </div>
                        <div className="person-roles" aria-label="Роли">
                          {p.roles.map((r) => (
                            <span key={r}>
                              {r === "RECIPIENT"
                                ? "Получатель"
                                : "Доверенное лицо"}
                            </span>
                          ))}
                        </div>
                        <p
                          className={`person-invitation ${p.invitation === "ACCEPTED" ? "is-accepted" : ""}`}
                        >
                          {invitationText(p)}
                        </p>
                        {p.keyStatus === "VERIFIED" && (
                          <p className="person-key-status">
                            Код сверен
                            {!client.isCompared(p) && (
                              <small>
                                После обновления страницы сверка нужна ещё раз
                                перед записью новых данных.
                              </small>
                            )}
                          </p>
                        )}
                        {compareBlocker(p) && (
                          <p className="person-hint">{compareBlocker(p)}</p>
                        )}
                        {!client.isCompared(p) && !compareBlocker(p) && (
                          <button
                            className="button secondary"
                            disabled={blocked}
                            onClick={() => setCompare(p)}
                          >
                            {p.keyStatus === "VERIFIED"
                              ? "Повторить сверку"
                              : "Сверить код"}
                          </button>
                        )}
                        <div className="person-actions">
                          {canResend(p) && (
                            <button
                              className="text-button"
                              disabled={blocked}
                              onClick={() => void resend(p)}
                            >
                              Новая ссылка
                            </button>
                          )}
                          {p.name && p.invitation !== "DECLINED" && (
                            <button
                              className="text-button"
                              disabled={blocked}
                              onClick={() => setEditPerson(p)}
                            >
                              Изменить
                            </button>
                          )}
                          <button
                            className="text-button"
                            disabled={blocked}
                            onClick={() => setRemovePerson(p)}
                          >
                            Удалить
                          </button>
                        </div>
                        {personError?.id === p.id && (
                          <Feedback error>{personError.text}</Feedback>
                        )}
                      </article>
                    ))}
                  </div>
                </>
              )}
              {page === "settings" && (
                <SettingsForm
                  value={data.settings}
                  holders={shareHolders(data.persons).length}
                  busy={blocked}
                  save={async (value) => {
                    await client.updateSettings(value);
                    await reload();
                  }}
                />
              )}
            </>
          )}
          {page === "settings" && (
            <AccountSecurity
              api={api}
              owner={owner}
              onDeleted={onDeleted}
              onLoginAgain={onLoginAgain}
              paused={updating}
              beforeDelete={async () => updater?.stop()}
              onBusy={setStay}
            />
          )}
          {mock && (
            <details className="mock-tools">
              <summary>Проверки тестового сервера</summary>
              <button
                onClick={async () => {
                  const r = await fetch("/__mock__/fixtures");
                  setFixtures(await r.json());
                }}
              >
                Показать коды тестовых устройств
              </button>
              {fixtures && (
                <ul>
                  {Object.entries(fixtures).map(([id, code]) => (
                    <li key={id}>
                      {data?.persons.find((p) => p.id === id)?.name}: {code}
                    </li>
                  ))}
                </ul>
              )}
              <button
                onClick={async () => {
                  await fetch("/__mock__/expire", { method: "POST" });
                  await reload();
                }}
              >
                Проверить истечение сессии
              </button>
            </details>
          )}
        </main>
      </div>
      {create && data && (
        <CreateForm
          client={client}
          paused={updating}
          persons={data.persons}
          k={data.settings.k}
          onClose={() => setCreate(false)}
          refresh={reload}
          onSaved={async () => {
            setCreate(false);
            await reload();
            setMessage(
              `Капсула сохранена. ${whoConfirms({ k: data.settings.k, names: holderNames(data.persons) })}`,
            );
          }}
          onIncomplete={async () => {
            setCreate(false);
            await reload();
            setMessage(
              "Сохранение не подтверждено. Проверьте черновик в списке.",
            );
          }}
        />
      )}
      {compare && (
        <CompareForm
          client={client}
          paused={updating}
          person={compare}
          close={() => setCompare(undefined)}
          saved={async () => {
            keepFocus.current = true;
            setCompare(undefined);
            await reload();
          }}
        />
      )}
      {invite && (
        <InviteForm
          client={client}
          paused={updating}
          close={() => setInvite(false)}
          saved={async (value) => {
            setInvite(false);
            setLink({ url: value });
            await reload();
          }}
        />
      )}
      {link && (
        <Dialog
          title={
            link.resent ? "Новая ссылка приглашения" : "Приглашение создано"
          }
          onClose={() => setLink(undefined)}
        >
          <p>
            Скопируйте ссылку и передайте человеку. После закрытия она больше не
            будет показана, но вы сможете создать новую в карточке человека.
          </p>
          {link.resent && <p>Прежняя ссылка больше не действует.</p>}
          <CopyField label="Ссылка приглашения" value={link.url} />
          <p>Отправка ссылки не означает, что человек принял приглашение.</p>
        </Dialog>
      )}
      {editPerson && data && (
        <EditPersonForm
          client={client}
          paused={updating}
          person={editPerson}
          data={data}
          close={() => setEditPerson(undefined)}
          saved={async () => {
            setEditPerson(undefined);
            await finishPersonChange("Данные человека сохранены.");
          }}
        />
      )}
      {removePerson && data && (
        <RemovePersonDialog
          client={client}
          paused={updating}
          person={removePerson}
          data={data}
          close={() => setRemovePerson(undefined)}
          removed={async () => {
            setRemovePerson(undefined);
            await finishPersonChange("Человек удалён из списка.");
          }}
        />
      )}
      {opened && (
        <Dialog
          title={opened.capsule.title}
          onClose={() => setOpened(undefined)}
        >
          <p className="opened-text">{opened.bundle.text}</p>
          {opened.bundle.files.map((f, i) => (
            <DecryptedFile key={i} file={f} />
          ))}
        </Dialog>
      )}
      {remove && (
        <Dialog
          title="Удалить капсулу?"
          onClose={() => !busy && setRemove(undefined)}
        >
          <p>{remove.title}</p>
          <p>Содержимое и доли ключа будут удалены с сервера.</p>
          <button
            className="button secondary"
            disabled={busy}
            onClick={() => setRemove(undefined)}
          >
            Оставить
          </button>
          <button
            className="button primary"
            disabled={blocked}
            onClick={() =>
              run(async () => {
                await client.remove(remove.id);
                setRemove(undefined);
              }, "Капсула удалена.")
            }
          >
            Удалить капсулу
          </button>
        </Dialog>
      )}
    </div>
  );
}

function CreateForm({
  client,
  paused,
  persons,
  k,
  refresh,
  onClose,
  onSaved,
  onIncomplete,
}: {
  client: CabinetApi;
  /** The capsule keys are being updated: nothing can be saved. */
  paused: boolean;
  persons: Person[];
  k: number;
  refresh: () => Promise<unknown>;
  onClose: () => void;
  onSaved: () => Promise<void>;
  onIncomplete: () => Promise<void>;
}) {
  const [title, setTitle] = useState(""),
    [text, setText] = useState(""),
    [files, setFiles] = useState<File[]>([]);
  const [recipients, setRecipients] = useState<string[]>([]);
  const trustees = shareHolders(persons);
  const blockers = capsuleSaveBlockers(persons, k, recipients, (p) =>
    client.isCompared(p),
  );
  const [delay, setDelay] = useState(0),
    [busy, setBusy] = useState(false),
    [stage, setStage] = useState<SaveStage>(),
    [error, setError] = useState("");
  const people = (
    role: "RECIPIENT" | "TRUSTED_PERSON",
    ids: string[],
    setIds: (v: string[]) => void,
  ) =>
    persons
      .filter((p) => p.roles.includes(role))
      .map((p) => (
        <label className="checkbox" key={p.id}>
          <input
            type="checkbox"
            disabled={busy}
            checked={ids.includes(p.id)}
            onChange={(e) =>
              setIds(
                e.target.checked
                  ? [...ids, p.id]
                  : ids.filter((id) => id !== p.id),
              )
            }
          />
          {p.name}
        </label>
      ));
  return (
    <Dialog title="Новая капсула" wide onClose={() => !busy && onClose()}>
      <form
        className="workspace-form"
        onSubmit={async (e) => {
          e.preventDefault();
          setBusy(true);
          setError("");
          try {
            await client.create(
              {
                title,
                text,
                files,
                recipientIds: recipients,
                releaseDelayDays: delay,
                split: splitToken(persons, k),
              },
              setStage,
            );
            await onSaved();
          } catch (e) {
            if (e instanceof IncompleteSave) await onIncomplete();
            else {
              setError(cabinetMessage(e));
              if (e instanceof CabinetError && e.code === "SPLIT_CHANGED")
                await refresh();
            }
          } finally {
            setBusy(false);
          }
        }}
      >
        <label>
          Название
          <input
            required
            maxLength={80}
            value={title}
            disabled={busy}
            onChange={(e) => setTitle(e.target.value)}
          />
        </label>
        <label>
          Сообщение
          <textarea
            rows={4}
            value={text}
            disabled={busy}
            onChange={(e) => setText(e.target.value)}
          />
        </label>
        <label className="file-picker">
          <Upload size={23} strokeWidth={1.5} aria-hidden="true" />
          <span>
            <strong>Добавить файлы</strong>
            <small>Сообщение и вложения — до 50 МБ</small>
          </span>
          <input
            type="file"
            aria-label="Файлы"
            multiple
            disabled={busy}
            onChange={(e) => setFiles(Array.from(e.target.files || []))}
          />
        </label>
        {files.length > 0 && (
          <ul className="selected-files">
            {files.map((file, i) => (
              <li key={i}>
                <FileText size={16} aria-hidden="true" />
                <span>{file.name}</span>
                <small>{(file.size / 1024).toFixed(0)} КБ</small>
              </li>
            ))}
          </ul>
        )}
        <fieldset>
          <legend>Получатели</legend>
          {persons.some((p) => p.roles.includes("RECIPIENT")) ? (
            people("RECIPIENT", recipients, setRecipients)
          ) : (
            <p>Получателей пока нет.</p>
          )}
        </fieldset>
        <details className="capsule-details">
          <summary>
            {trustees.length >= k
              ? `Подтверждений нужно: ${splitText(k, holderNames(persons))}`
              : `Доверенных лиц: ${trustees.length} · Подтверждений нужно: ${k}`}
          </summary>
          <p>
            Доверенные лица общие для всех капсул. Каждое из них получит долю
            ключа.
          </p>
        </details>
        <label>
          Дополнительная задержка, дней
          <input
            type="number"
            min={0}
            max={365}
            required
            value={delay}
            disabled={busy}
            onChange={(e) => setDelay(Number(e.target.value))}
          />
          <small>После общего периода ожидания.</small>
        </label>
        {error && <p role="alert">{error}</p>}
        {busy && stage && <p role="status">{stages[stage]}…</p>}
        {!busy && blockers.length > 0 && (
          <div className="capsule-save-hint" id="capsule-save-hint" role="note">
            <strong>Сохранить пока нельзя:</strong>
            <ul>
              {blockers.map((reason) => (
                <li key={reason}>{reason}</li>
              ))}
            </ul>
          </div>
        )}
        <button
          className="button primary"
          aria-describedby={blockers.length ? "capsule-save-hint" : undefined}
          disabled={busy || paused || blockers.length > 0}
        >
          Сохранить капсулу
        </button>
      </form>
    </Dialog>
  );
}

function CompareForm({
  client,
  paused,
  person,
  close,
  saved,
}: {
  client: CabinetApi;
  /** The capsule keys are being updated: nothing can be saved. */
  paused: boolean;
  person: Person;
  close: () => void;
  saved: () => Promise<void>;
}) {
  const [code, setCode] = useState(""),
    [busy, setBusy] = useState(false),
    [error, setError] = useState("");
  return (
    <Dialog
      title={`Код безопасности: ${person.name}`}
      onClose={() => !busy && close()}
    >
      <p>
        Попросите человека прочитать код со своего устройства по телефону или
        лично. Не используйте код из присланной ссылки.
      </p>
      <p>
        В Mini App человек нажимает «Проверить ключ» и читает вам 12 цифр. Это
        отпечаток его ключа, а не одноразовый пароль.
      </p>
      <form
        onSubmit={async (e) => {
          e.preventDefault();
          setBusy(true);
          try {
            await client.comparePerson(person, code);
            await saved();
          } catch (e) {
            setError(cabinetMessage(e));
          } finally {
            setBusy(false);
          }
        }}
      >
        <label>
          Код с другого устройства
          <input
            required
            inputMode="numeric"
            autoComplete="off"
            value={code}
            disabled={busy}
            onChange={(e) => setCode(e.target.value)}
          />
        </label>
        {error && <p role="alert">{error}</p>}
        <button
          className="button primary"
          disabled={busy || paused || code.replace(/[\s-]/g, "").length !== 12}
        >
          Подтвердить совпадение
        </button>
      </form>
    </Dialog>
  );
}

function InviteForm({
  client,
  paused,
  close,
  saved,
}: {
  client: CabinetApi;
  /** The capsule keys are being updated: nothing can be saved. */
  paused: boolean;
  close: () => void;
  saved: (link: string) => Promise<void>;
}) {
  const [name, setName] = useState(""),
    [phone, setPhone] = useState(""),
    [recipient, setRecipient] = useState(true),
    [trustee, setTrustee] = useState(false),
    [busy, setBusy] = useState(false),
    [error, setError] = useState("");
  return (
    <Dialog title="Пригласить человека" onClose={() => !busy && close()}>
      <form
        onSubmit={async (e) => {
          e.preventDefault();
          setBusy(true);
          try {
            const r = await client.invite({
              name: name.trim(),
              phone,
              roles: [
                ...(recipient ? ["RECIPIENT" as const] : []),
                ...(trustee ? ["TRUSTED_PERSON" as const] : []),
              ],
            });
            await saved(r.botLink);
          } catch (e) {
            setError(cabinetMessage(e, "personName"));
          } finally {
            setBusy(false);
          }
        }}
      >
        <label>
          Имя
          <input
            required
            maxLength={80}
            disabled={busy}
            value={name}
            onChange={(e) => setName(e.target.value)}
          />
        </label>
        <label>
          Телефон
          <input
            type="tel"
            pattern="\+7[0-9]{10}"
            placeholder="+77010000000"
            required
            disabled={busy}
            value={phone}
            onChange={(e) => setPhone(e.target.value)}
          />
          <small>Формат: +7 и 10 цифр без пробелов.</small>
        </label>
        <RoleFields
          recipient={recipient}
          trustee={trustee}
          setRecipient={setRecipient}
          setTrustee={setTrustee}
          busy={busy}
        />
        <p>Человек сам принимает приглашение и даёт согласие.</p>
        {error && <p role="alert">{error}</p>}
        <button
          className="button primary"
          disabled={busy || paused || (!recipient && !trustee)}
        >
          Создать приглашение
        </button>
      </form>
    </Dialog>
  );
}

function RoleFields({
  recipient,
  trustee,
  setRecipient,
  setTrustee,
  busy,
}: {
  recipient: boolean;
  trustee: boolean;
  setRecipient: (v: boolean) => void;
  setTrustee: (v: boolean) => void;
  busy: boolean;
}) {
  return (
    <fieldset>
      <legend>Роли</legend>
      <label className="checkbox">
        <input
          type="checkbox"
          disabled={busy}
          checked={recipient}
          onChange={(e) => setRecipient(e.target.checked)}
        />
        Получатель
      </label>
      <label className="checkbox">
        <input
          type="checkbox"
          disabled={busy}
          checked={trustee}
          onChange={(e) => setTrustee(e.target.checked)}
        />
        Доверенное лицо
      </label>
      {!recipient && !trustee && (
        <p className="field-error">Выберите хотя бы одну роль.</p>
      )}
    </fieldset>
  );
}

function EditPersonForm({
  client,
  paused,
  person,
  data,
  close,
  saved,
}: {
  client: CabinetApi;
  /** The capsule keys are being updated: nothing can be saved. */
  paused: boolean;
  person: Person;
  data: Workspace;
  close: () => void;
  saved: () => Promise<void>;
}) {
  const [name, setName] = useState(person.name ?? ""),
    [recipient, setRecipient] = useState(person.roles.includes("RECIPIENT")),
    [trustee, setTrustee] = useState(person.roles.includes("TRUSTED_PERSON")),
    [busy, setBusy] = useState(false),
    [error, setError] = useState("");
  const roles = [
    ...(recipient ? ["RECIPIENT" as const] : []),
    ...(trustee ? ["TRUSTED_PERSON" as const] : []),
  ];
  const rolesChanged =
    roles.length !== person.roles.length ||
    roles.some((r) => !person.roles.includes(r));
  const wasTrustee = person.roles.includes("TRUSTED_PERSON");
  const notes =
    trustee === wasTrustee
      ? []
      : trustChangeNotes(data, person, trustee ? "gained" : "lost");
  return (
    <Dialog title="Изменить данные человека" onClose={() => !busy && close()}>
      <form
        onSubmit={async (e) => {
          e.preventDefault();
          setBusy(true);
          setError("");
          try {
            await client.updatePerson(person.id, {
              ...(name.trim() !== person.name ? { name: name.trim() } : {}),
              ...(rolesChanged ? { roles } : {}),
            });
            await saved();
          } catch (e) {
            setError(cabinetMessage(e, "personEdit"));
          } finally {
            setBusy(false);
          }
        }}
      >
        <label>
          Имя
          <input
            required
            maxLength={80}
            disabled={busy}
            value={name}
            onChange={(e) => setName(e.target.value)}
          />
        </label>
        <RoleFields
          recipient={recipient}
          trustee={trustee}
          setRecipient={setRecipient}
          setTrustee={setTrustee}
          busy={busy}
        />
        {notes.map((note) => (
          <p key={note}>{note}</p>
        ))}
        {error && <Feedback error>{error}</Feedback>}
        <button
          className="button primary"
          disabled={
            busy ||
            paused ||
            !name.trim() ||
            !roles.length ||
            (!rolesChanged && name.trim() === person.name)
          }
        >
          Сохранить
        </button>
      </form>
    </Dialog>
  );
}

function RemovePersonDialog({
  client,
  paused,
  person,
  data,
  close,
  removed,
}: {
  client: CabinetApi;
  /** The capsule keys are being updated: nothing can be saved. */
  paused: boolean;
  person: Person;
  data: Workspace;
  close: () => void;
  removed: () => Promise<void>;
}) {
  const [busy, setBusy] = useState(false),
    [error, setError] = useState("");
  return (
    <Dialog title="Удалить человека?" onClose={() => !busy && close()}>
      <p className="person-name">
        <strong>{person.name ?? "Имя удалено"}</strong>
        {person.phoneMasked ? `, ${person.phoneMasked}` : ""}
      </p>
      {person.invitation === "SENT" && (
        <p>Ссылка приглашения перестанет действовать.</p>
      )}
      {trustChangeNotes(data, person, "lost").map((note) => (
        <p key={note}>{note}</p>
      ))}
      {person.roles.includes("RECIPIENT") && (
        <p>
          Если человек указан получателем капсулы, удалить его нельзя, пока эта
          капсула есть.
        </p>
      )}
      {error && <Feedback error>{error}</Feedback>}
      <div className="dialog-actions">
        <button className="button secondary" disabled={busy} onClick={close}>
          Оставить
        </button>
        <button
          className="button primary"
          disabled={busy || paused}
          onClick={async () => {
            setBusy(true);
            setError("");
            try {
              await client.deletePerson(person.id);
              await removed();
            } catch (e) {
              setError(cabinetMessage(e));
            } finally {
              setBusy(false);
            }
          }}
        >
          Удалить
        </button>
      </div>
    </Dialog>
  );
}

function SettingsForm({
  value,
  holders,
  busy: pageBusy,
  save,
}: {
  value: Settings;
  /** Trusted persons with VERIFIED keys: the process needs at least k of them. */
  holders: number;
  busy: boolean;
  save: (v: Settings) => Promise<void>;
}) {
  const [draft, setDraft] = useState(value);
  const [saving, setSaving] = useState(false);
  const [note, setNote] = useState<{ text: string; error?: boolean }>();
  const [zones] = useState(knownTimeZones);
  // A refresh with the same saved values keeps what the owner is typing.
  const saved = JSON.stringify(value);
  useEffect(() => setDraft(JSON.parse(saved) as Settings), [saved]);
  const busy = pageBusy || saving;
  const edit = (next: Settings) => {
    setDraft(next);
    setNote(undefined);
  };
  const zoneUnknown = !!draft.timeZone && !isKnownTimeZone(draft.timeZone);
  return (
    <form
      className="workspace-form activation-settings"
      onSubmit={async (e) => {
        e.preventDefault();
        setSaving(true);
        setNote(undefined);
        try {
          await save(draft);
          setNote({ text: "Настройки сохранены." });
        } catch (error) {
          setNote({ text: cabinetMessage(error, "settings"), error: true });
        } finally {
          setSaving(false);
        }
      }}
    >
      <h2>Условия передачи</h2>
      <p>Когда проверять связь и сколько подтверждений ждать.</p>
      <label>
        Проверять раз в, дней
        <input
          type="number"
          min={1}
          max={180}
          required
          value={draft.checkInIntervalDays}
          disabled={busy}
          onChange={(e) =>
            edit({ ...draft, checkInIntervalDays: Number(e.target.value) })
          }
        />
      </label>
      <label>
        Время проверки
        <input
          type="time"
          required
          value={draft.checkInTime}
          disabled={busy}
          onChange={(e) => edit({ ...draft, checkInTime: e.target.value })}
        />
      </label>
      <label>
        Часовой пояс
        <input
          required
          list="time-zones"
          autoComplete="off"
          aria-invalid={zoneUnknown || undefined}
          aria-describedby="time-zone-note"
          value={draft.timeZone}
          disabled={busy}
          onChange={(e) => edit({ ...draft, timeZone: e.target.value })}
        />
        <small
          id="time-zone-note"
          className={zoneUnknown ? "field-error" : undefined}
        >
          {zoneUnknown
            ? "Неизвестный часовой пояс. Выберите из списка, например Asia/Almaty."
            : "Название из списка, например Asia/Almaty."}
        </small>
        <datalist id="time-zones">
          {zones.map((z) => (
            <option key={z} value={z} />
          ))}
        </datalist>
      </label>
      <label>
        Период ожидания, дней
        <input
          type="number"
          min={1}
          max={60}
          required
          value={draft.waitingPeriodDays}
          disabled={busy}
          onChange={(e) =>
            edit({ ...draft, waitingPeriodDays: Number(e.target.value) })
          }
        />
      </label>
      <label>
        Сколько подтверждений нужно
        <input
          type="number"
          min={1}
          max={5}
          required
          value={draft.k}
          disabled={busy}
          aria-describedby={draft.k > holders ? "k-note" : undefined}
          onChange={(e) => edit({ ...draft, k: Number(e.target.value) })}
        />
        {draft.k > holders && (
          <small id="k-note">
            Доверенных лиц со сверенными ключами сейчас {holders}. Пока их
            меньше, проверки связи не работают.
          </small>
        )}
      </label>
      <fieldset>
        <legend>Каналы проверки связи</legend>
        {(["TELEGRAM", "SMS"] as const).map((channel) => (
          <label className="checkbox" key={channel}>
            <input
              type="checkbox"
              disabled={busy}
              checked={draft.channels.includes(channel)}
              onChange={(e) =>
                edit({
                  ...draft,
                  channels: e.target.checked
                    ? [...draft.channels, channel]
                    : draft.channels.filter((c) => c !== channel),
                })
              }
            />
            {channel === "TELEGRAM" ? "Telegram" : "SMS"}
          </label>
        ))}
        {!draft.channels.length && (
          <p className="field-error">Выберите хотя бы один канал связи.</p>
        )}
      </fieldset>
      {note && <Feedback error={note.error}>{note.text}</Feedback>}
      <button
        className="button primary"
        disabled={busy || !draft.channels.length || zoneUnknown}
      >
        Сохранить настройки
      </button>
    </form>
  );
}
