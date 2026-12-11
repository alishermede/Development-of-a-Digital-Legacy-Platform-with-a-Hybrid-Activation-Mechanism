import { policyReady } from "./domain";
import { tr } from "./i18n";
import { useTranslation } from "react-i18next";
import { LanguagePicker } from "./components/LanguagePicker";
import { Dialog } from "./components/Dialog";
import { Settings } from "./components/Settings";
import { Wizard } from "./components/Wizard";
import { people } from "./people";
import React, { useEffect, useRef, useState } from "react";
import { createRoot } from "react-dom/client";
import {
  Bell,
  Check,
  ChevronDown,
  CircleHelp,
  Clock3,
  FileText,
  FolderLock,
  Heart,
  LayoutDashboard,
  Leaf,
  LockKeyhole,
  Menu,
  Plus,
  Search,
  Settings2,
  ShieldCheck,
  Upload,
  Users,
  X,
  AlertTriangle,
  Activity,
  Send,
  CalendarDays,
} from "lucide-react";
import {
  Capsule,
  Policy,
  cancelRelease,
  initialPolicy,
  policyErrors,
  releaseDelayErrors,
  seedCapsules,
} from "./domain";
import "./styles.css";
import "./motion.css";
const phases = {
  notarmed: "Ожидает принятия приглашений",
  draft: "Черновик",
  active: "Готова к передаче",
  waiting: "Период ожидания",
  paused: "Выдача приостановлена",
};
const nav = [
  { id: "overview", label: "Обзор", icon: LayoutDashboard },
  { id: "capsules", label: "Капсулы", icon: FolderLock },
  { id: "people", label: "Близкие люди", icon: Users },
  { id: "activity", label: "Активность", icon: Activity },
  { id: "settings", label: "Настройки", icon: Settings2 },
];
function App() {
  useTranslation();
  const [page, setPage] = useState("overview"),
    [mobile, setMobile] = useState(false),
    [capsules, setCapsules] = useState(seedCapsules),
    [policy, setPolicy] = useState(initialPolicy),
    [accountPhase, setAccountPhase] = useState<"active" | "waiting" | "paused">(
      "active",
    ),
    [query, setQuery] = useState(""),
    [filter, setFilter] = useState("all"),
    [wizard, setWizard] = useState(false),
    [detail, setDetail] = useState<string | null>(null),
    [cancel, setCancel] = useState(false),
    [cancelText, setCancelText] = useState(""),
    [notice, setNotice] = useState(""),
    [help, setHelp] = useState(false),
    [checked, setChecked] = useState(false),
    [notifications, setNotifications] = useState(false);
  const [events, setEvents] = useState([
    {
      title: "Капсула «Самое важное для семьи» обновлена",
      date: "Сегодня, 10:42",
      icon: "capsule",
    },
    {
      title: "Алия приняла ваше приглашение",
      date: "5 ноября, 16:20",
      icon: "person",
    },
    {
      title: "Проверка активности пройдена",
      date: "4 ноября, 09:00",
      icon: "check",
    },
  ]);
  const flash = (s: string) => setNotice(s);
  useEffect(() => {
    if (!notice) return;
    const timer = setTimeout(() => setNotice(""), 4500);
    return () => clearTimeout(timer);
  }, [notice]);
  const addEvent = (title: string) =>
    setEvents((old) => [
      { title, date: "Только что (демо)", icon: "check" },
      ...old,
    ]);
  const navigate = (id: string) => {
    setPage(id);
    setMobile(false);
    setQuery("");
    setFilter("all");
  };
  const acceptedCount = people
    .slice(0, policy.trustedCount)
    .filter((p) => p.accepted).length;
  const displayPhase = policyReady(policy, acceptedCount)
    ? accountPhase
    : ("notarmed" as const);
  const rawSelected = capsules.find((c) => c.id === detail);
  const selected = rawSelected
    ? {
        ...rawSelected,
        phase:
          rawSelected.phase === "draft" ? ("draft" as const) : displayPhase,
      }
    : undefined;
  const visible = capsules.filter(
    (c) =>
      (filter === "all" ||
        (c.phase === "draft" ? "draft" : displayPhase) === filter) &&
      `${c.title} ${c.recipient}`.toLowerCase().includes(query.toLowerCase()),
  );
  const checkin = () => {
    if (checked) return;
    setChecked(true);
    addEvent("Демонстрационная проверка активности пройдена");
    flash(tr("checkinSaved", { days: policy.interval }));
  };
  return (
    <div className="shell">
      <aside className={`sidebar ${mobile ? "open" : ""}`}>
        <a
          className="brand"
          href="#"
          onClick={(e) => {
            e.preventDefault();
            navigate("overview");
          }}
        >
          <span className="brand-symbol">
            <Leaf size={27} />
          </span>
          MURA
        </a>
        <div className="workspace">
          <span className="avatar small">{tr("АС")}</span>
          <div>
            {" " + tr("Личный кабинет")}
            <small>{tr("Демо-аккаунт")}</small>
          </div>
          <ChevronDown size={15} />
        </div>

        <nav>
          {nav.map((n) => (
            <button
              key={n.id}
              className={page === n.id ? "selected" : ""}
              aria-current={page === n.id ? "page" : undefined}
              onClick={() => navigate(n.id)}
            >
              <n.icon size={19} />
              <span>{tr(n.label)}</span>
              {n.id === "capsules" && (
                <span className="nav-count">{capsules.length}</span>
              )}
            </button>
          ))}
        </nav>
        <div className="sidebar-bottom">
          <button className="help-link" onClick={() => setHelp(true)}>
            <CircleHelp size={18} />
            {" " + tr("Как работает MURA") + " "}
          </button>
          <div className="profile">
            <span className="avatar">{tr("АС")}</span>
            <div>
              {" " + tr("Айбын Самат")}
              <small>{tr("Владелец пространства")}</small>
            </div>
          </div>
        </div>
      </aside>
      {mobile && <div className="nav-scrim" onClick={() => setMobile(false)} />}
      <div className="main-shell">
        <header className="topbar">
          <div className="breadcrumb">
            <button
              className="icon-button menu-toggle"
              aria-label={tr("Открыть меню")}
              onClick={() => setMobile(true)}
            >
              <Menu />
            </button>
            <span>{tr("Моё пространство")}</span>
            <span className="slash">/</span>
            <strong>{tr(nav.find((n) => n.id === page)?.label ?? "")}</strong>
          </div>
          <div className="top-actions">
            <LanguagePicker />
            <span className="demo-pill">{" " + tr("Демо") + " "}</span>
            <button
              className="icon-button notification-button"
              aria-label={tr("Уведомления")}
              onClick={() => setNotifications(true)}
            >
              <Bell size={20} />
            </button>
            <span className="avatar small">{tr("АС")}</span>
          </div>
        </header>
        <main key={page} className="page-view">
          <div className="demo-banner">
            <span>
              {" " +
                tr(
                  "Демо без подключения к серверу. Изменения сбрасываются при перезагрузке.",
                ) +
                " "}
            </span>
          </div>
          <div className="page-heading">
            <div>
              <h1>
                {page === "overview"
                  ? tr("Обзор")
                  : page === "capsules"
                    ? tr("Капсулы")
                    : page === "people"
                      ? tr("Близкие люди")
                      : page === "activity"
                        ? tr("История действий")
                        : tr("Настройки")}
              </h1>
              <p>
                {page === "overview"
                  ? tr("Капсулы, получатели и условия передачи")
                  : page === "capsules"
                    ? tr("Файлы и сообщения, которые вы хотите передать")
                    : page === "people"
                      ? tr(
                          "Выберите, кто получит капсулы и кто сможет подтвердить событие.",
                        )
                      : page === "activity"
                        ? tr(
                            "Изменения капсул, ответы на проверки и приглашения",
                          )
                        : tr("Частота проверок, уведомления и время на отмену")}
              </p>
            </div>
            {(page === "overview" || page === "capsules") && (
              <button
                className="button primary"
                onClick={() => setWizard(true)}
              >
                <Plus size={18} />
                {" " + tr("Создать капсулу") + " "}
              </button>
            )}
          </div>
          {page === "overview" && (
            <>
              <section className={`hero ${checked ? "checkin-complete" : ""}`}>
                <div className="hero-copy">
                  <div className="hero-label">{tr("Проверка активности")}</div>
                  <h2>{checked ? tr("Ответ записан") : tr("Вы на связи?")}</h2>
                  <p>
                    {checked
                      ? tr(
                          "Следующая проверка появится через выбранный интервал.",
                        )
                      : tr(
                          "Отметьтесь, чтобы подтвердить, что передавать капсулы пока не нужно.",
                        )}
                  </p>
                  <span className="hero-footnote">
                    {tr("В демо ответ сохраняется до перезагрузки страницы")}
                  </span>
                </div>
                <div className="checkin-action">
                  <button
                    className="button primary checkin-button"
                    onClick={checkin}
                    disabled={checked}
                  >
                    <span className="checkin-symbol" aria-hidden="true">
                      {checked ? <Check size={18} /> : <Heart size={18} />}
                    </span>
                    {checked ? tr("Вы отметились") : tr("Со мной всё хорошо")}
                  </button>
                  <span>
                    {tr("Интервал проверки:") + " "}
                    {policy.interval}
                    {" " + tr("дней")}
                  </span>
                  <button
                    className="text-button"
                    onClick={() => navigate("settings")}
                  >
                    {tr("Изменить интервал")}
                  </button>
                </div>
              </section>
              <div className="stats">
                <div>
                  <span className="stat-icon">
                    <FolderLock />
                  </span>
                  <div>
                    <small>{tr("Капсулы")}</small>
                    <strong>
                      {capsules.length}
                      <span>
                        {capsules.filter((c) => c.phase === "draft").length}
                        {" " + tr("в черновиках") + " "}
                      </span>
                    </strong>
                  </div>
                </div>
                <div>
                  <span className="stat-icon">
                    <Users />
                  </span>
                  <div>
                    <small>{tr("Доверенные лица")}</small>
                    <strong>
                      {acceptedCount}
                      <span>
                        {tr("из") + " "}
                        {policy.trustedCount}
                        {" " + tr("приняли приглашение")}
                      </span>
                    </strong>
                  </div>
                </div>
                <div>
                  <span className="stat-icon">
                    <ShieldCheck />
                  </span>
                  <div>
                    <small>{tr("Условия передачи")}</small>
                    <strong>
                      {policy.threshold}
                      {" " + tr("из") + " "}
                      {policy.trustedCount}
                      <span>
                        {tr("Ожидание:") + " "}
                        {policy.waiting}
                        {" " + tr("дней")}
                      </span>
                    </strong>
                  </div>
                </div>
              </div>
            </>
          )}
          {(page === "overview" || page === "capsules") && (
            <>
              <div className="section-heading">
                <div>
                  <h2>
                    {page === "overview"
                      ? tr("Ваши капсулы")
                      : tr("Список капсул")}{" "}
                    <span>{capsules.length}</span>
                  </h2>
                  <p>
                    {tr(
                      "Выберите капсулу, чтобы посмотреть содержимое и получателя.",
                    )}
                  </p>
                </div>
                {page === "overview" ? (
                  <button
                    className="text-button"
                    onClick={() => navigate("capsules")}
                  >
                    {" " + tr("Все капсулы") + " "}
                  </button>
                ) : (
                  <div className="tools">
                    <label className="search">
                      <Search size={16} />
                      <input
                        aria-label={tr("Поиск капсул")}
                        placeholder={tr("Найти капсулу")}
                        value={query}
                        onChange={(e) => setQuery(e.target.value)}
                      />
                    </label>
                    <select
                      aria-label={tr("Статус капсул")}
                      value={filter}
                      onChange={(e) => setFilter(e.target.value)}
                    >
                      <option value="all">{tr("Все статусы")}</option>
                      <option value="active">{tr("Готовые")}</option>
                      <option value="draft">{tr("Черновики")}</option>
                      <option value="waiting">{tr("Ожидание")}</option>
                      <option value="paused">{tr("Приостановленные")}</option>
                    </select>
                  </div>
                )}
              </div>
              <div className="capsule-grid">
                {(page === "overview" ? capsules.slice(0, 3) : visible).map(
                  (c) => (
                    <button
                      className={`capsule-card ${c.color}`}
                      key={c.id}
                      onClick={() => setDetail(c.id)}
                    >
                      <div className="card-top">
                        <span className="card-icon">
                          {c.category === "Личное сообщение" ? (
                            <Heart size={22} />
                          ) : c.category === "Деловые доступы" ? (
                            <FolderLock size={22} />
                          ) : (
                            <FileText size={22} />
                          )}
                        </span>
                      </div>
                      <span
                        className={`status ${c.phase === "draft" ? "draft" : displayPhase}`}
                      >
                        <span />
                        {tr(
                          phases[c.phase === "draft" ? "draft" : accountPhase],
                        )}
                      </span>
                      <h3>{c.title}</h3>
                      <p>{tr(c.category)}</p>
                      <div className="card-rule" />
                      <div className="card-recipient">
                        <span className="avatar tiny">{c.initials}</span>
                        <div>
                          <small>{tr("Для получателя")}</small>
                          <strong>{c.recipient}</strong>
                        </div>
                      </div>
                    </button>
                  ),
                )}
              </div>
              {page === "capsules" && visible.length === 0 && (
                <div className="empty">
                  <Search />
                  <h3>{tr("Капсул пока не найдено")}</h3>
                  <p>{tr("Попробуйте другое название или измените фильтр.")}</p>
                  <button
                    className="button secondary"
                    onClick={() => {
                      setQuery("");
                      setFilter("all");
                    }}
                  >
                    {" " + tr("Сбросить поиск") + " "}
                  </button>
                </div>
              )}
            </>
          )}
          {page === "overview" && (
            <div className="lower-grid">
              <section className="activity-panel">
                <div className="section-heading compact">
                  <h2>{tr("Последние события")}</h2>
                  <button
                    className="text-button"
                    onClick={() => navigate("activity")}
                  >
                    {" " + tr("История") + " "}
                  </button>
                </div>
                {events.slice(0, 3).map((e, i) => (
                  <div className="event" key={i}>
                    <span className="event-icon">
                      {e.icon === "person" ? (
                        <Users size={17} />
                      ) : e.icon === "capsule" ? (
                        <FolderLock size={17} />
                      ) : (
                        <Check size={17} />
                      )}
                    </span>
                    <div>
                      <strong>{e.title}</strong>
                      <small>{e.date}</small>
                    </div>
                  </div>
                ))}
              </section>
              <section className="how-panel">
                <h2>{tr("Перед передачей")}</h2>
                <p>
                  {tr(
                    "Если вы не отвечаете, система запрашивает подтверждения у доверенных лиц.",
                  )}
                </p>
                <dl className="transfer-summary">
                  <div>
                    <dt>{tr("Нужно подтверждений")}</dt>
                    <dd>
                      {policy.threshold}
                      {" " + tr("из") + " "}
                      {policy.trustedCount}
                    </dd>
                  </div>
                  <div>
                    <dt>{tr("Время на отмену")}</dt>
                    <dd>
                      {policy.waiting}
                      {" " + tr("дней")}
                    </dd>
                  </div>
                </dl>
                <button className="text-button" onClick={() => setHelp(true)}>
                  {tr("Подробнее о передаче")}
                </button>
              </section>
            </div>
          )}
          {page === "people" && (
            <>
              <section className="info-strip">
                <ShieldCheck />
                <div>
                  <strong>
                    {" " +
                      tr(
                        "Доверенное лицо подтверждает событие. Получатель получает капсулу.",
                      ) +
                      " "}
                  </strong>
                  <p>
                    {" " +
                      tr(
                        "Совмещать роли можно. Для готовности нужны минимум",
                      )}{" "}
                    {policy.threshold}
                    {" " + tr("согласившихся доверенных лица.") + " "}
                  </p>
                </div>
              </section>
              <div className="people-grid">
                {people.map((p) => (
                  <article className="person-card" key={p.name}>
                    <span className="avatar large">{p.initials}</span>
                    <h3>{p.name}</h3>
                    <p>{tr(p.role)}</p>
                    <span
                      className={`status ${p.accepted ? "active" : "draft"}`}
                    >
                      <span />
                      {p.accepted
                        ? tr("Приглашение принято")
                        : tr("Ожидает ответа")}
                    </span>
                    {!p.accepted && (
                      <button
                        className="text-button"
                        onClick={() =>
                          flash(
                            "Демо: отправка приглашений будет доступна после подключения сервера.",
                          )
                        }
                      >
                        <Send size={15} />
                        {" " + tr("Напомнить о приглашении") + " "}
                      </button>
                    )}
                  </article>
                ))}
              </div>
              <p className="muted legal-note">
                {" " +
                  tr(
                    "Показаны вымышленные люди. Ввод и отправка реальных контактов будут доступны после подключения согласий и серверного протокола приглашений.",
                  ) +
                  " "}
              </p>
            </>
          )}
          {page === "activity" && (
            <section className="activity-panel full">
              <div className="section-heading compact">
                <h2>{tr("Журнал пространства")}</h2>
                <span className="muted">{tr("Демонстрационная сессия")}</span>
              </div>
              {events.map((e, i) => (
                <div className="event" key={i}>
                  <span className="event-icon">
                    <Check size={17} />
                  </span>
                  <div>
                    <strong>{e.title}</strong>
                    <small>{e.date}</small>
                  </div>
                </div>
              ))}
            </section>
          )}
          {page === "settings" && (
            <Settings
              policy={policy}
              onSave={(p) => {
                setPolicy(p);
                flash("Настройки применены в демо-сессии.");
                addEvent("Условия передачи обновлены");
              }}
            />
          )}
          <footer>
            <span>
              <Leaf size={14} />
              MURA
            </span>
            <button onClick={() => setHelp(true)}>
              {" " + tr("О безопасности") + " "}
            </button>
            <span>© 2026 MURA</span>
          </footer>
        </main>
      </div>
      {wizard && (
        <Wizard
          policy={policy}
          onClose={() => setWizard(false)}
          onCreate={(c) => {
            setCapsules((old) => [c, ...old]);
            setWizard(false);
            addEvent("Создана демонстрационная капсула «" + c.title + "»");
            flash("Капсула добавлена в демо-сессию.");
            navigate("capsules");
          }}
        />
      )}
      {selected && (
        <Dialog
          title={selected.title}
          onClose={() => {
            setDetail(null);
            setCancel(false);
            setCancelText("");
          }}
        >
          <span className={`status ${selected.phase}`}>
            <span />
            {tr(phases[selected.phase])}
          </span>
          <div className="detail-body">
            <p className="muted">
              {tr(selected.category)}, {selected.date}
            </p>
            <p>{selected.note}</p>
            <div className="detail-row">
              <span>{tr("Получатель")}</span>
              <strong>{selected.recipient}</strong>
            </div>
            <div className="detail-row">
              <span>{tr("Подтверждения")}</span>
              <strong>
                {policy.threshold}
                {" " + tr("из") + " "}
                {policy.trustedCount}
                {" " + tr("доверенных лиц") + " "}
              </strong>
            </div>
            <div className="detail-row">
              <span>{tr("Ожидание до выдачи")}</span>
              <strong>
                {policy.waiting}
                {" " + tr("дней")}
              </strong>
            </div>
            <div className="detail-row">
              <span>{tr("Задержка капсулы после ожидания")}</span>
              <strong>
                {selected.releaseDelay}
                {" " + tr("дней")}
              </strong>
            </div>
            {selected.files.map((f, i) => (
              <div className="file-row" key={i}>
                <FileText size={18} />
                {f}
                <span>{tr("Демо")}</span>
              </div>
            ))}
          </div>
          <div className="info-strip small-info">
            <LockKeyhole size={18} />
            <p>
              {" " +
                tr(
                  "Содержимое показано как демо. Криптографическая защита и реальная выдача ещё не реализованы.",
                ) +
                " "}
            </p>
          </div>
          {selected.phase === "waiting" || selected.phase === "paused" ? (
            <>
              <div className="warning">
                <AlertTriangle size={18} />
                <p>
                  {selected.phase === "paused"
                    ? tr("Все каналы недоступны. Выдача приостановлена.")
                    : tr(
                        "Начался период ожидания. Владелец может отменить процесс до окончательной выдачи.",
                      )}
                </p>
              </div>
              {cancel ? (
                <div className="cancel-form">
                  <label>
                    {" " +
                      tr("Введите ОТМЕНИТЬ для подтверждения демо-действия") +
                      " "}
                    <input
                      autoFocus
                      value={cancelText}
                      onChange={(e) => setCancelText(e.target.value)}
                    />
                  </label>
                  <button
                    className="button danger"
                    disabled={cancelText !== "ОТМЕНИТЬ"}
                    onClick={() => {
                      cancelRelease(selected);
                      setAccountPhase("active");
                      setCancel(false);
                      setCancelText("");
                      addEvent("Демонстрационный процесс выдачи отменён");
                      flash(
                        "Демо-процесс отменён. Реальный сервер не вызывался.",
                      );
                    }}
                  >
                    {" " + tr("Подтвердить отмену") + " "}
                  </button>
                </div>
              ) : (
                <button
                  className="button danger"
                  onClick={() => setCancel(true)}
                >
                  {" " + tr("Отменить процесс передачи") + " "}
                </button>
              )}
            </>
          ) : (
            <div className="demo-controls">
              <span>{tr("Посмотреть состояния процесса аккаунта")}</span>
              <button
                className="button secondary"
                disabled={
                  selected.phase === "draft" ||
                  !policyReady(policy, acceptedCount)
                }
                onClick={() => setAccountPhase("waiting")}
              >
                {" " + tr("Демо: период ожидания") + " "}
              </button>
              <button
                className="text-button"
                disabled={
                  selected.phase === "draft" ||
                  !policyReady(policy, acceptedCount)
                }
                onClick={() => setAccountPhase("paused")}
              >
                {" " + tr("Демо: сбой уведомлений") + " "}
              </button>
            </div>
          )}
        </Dialog>
      )}
      {help && (
        <Dialog
          title={tr("Как работает передача")}
          onClose={() => setHelp(false)}
        >
          <div className="help-steps">
            {[
              [
                "01",
                "Вы остаётесь на связи",
                tr("helpCheckin", { days: policy.interval }),
              ],
              [
                "02",
                "Близкие подтверждают событие",
                tr("helpTrustees", { count: policy.threshold }),
              ],
              [
                "03",
                "У вас есть время отменить",
                tr("helpWaiting", { days: policy.waiting }),
              ],
            ].map(([n, t, d]) => (
              <div key={n}>
                <span>{n}</span>
                <section>
                  <h3>{tr(t)}</h3>
                  <p>{d}</p>
                </section>
              </div>
            ))}
          </div>
          <p className="warning plain">
            {" " +
              tr(
                "Эти правила описывают проектируемую систему. Сейчас доступна только демонстрация интерфейса; она не доказывает безопасность механизма.",
              ) +
              " "}
          </p>
        </Dialog>
      )}
      {notifications && (
        <Dialog
          title={tr("Уведомления")}
          onClose={() => setNotifications(false)}
        >
          <div className="event">
            <span className="event-icon">
              <CalendarDays size={18} />
            </span>
            <div>
              <strong>
                {tr("Следующая проверка через") + " "}
                {policy.interval}
                {" " + tr("дней")}
              </strong>
              <small>{tr("Пример уведомления. Отправка не подключена")}</small>
            </div>
          </div>
          <div className="event">
            <span className="event-icon">
              <Users size={18} />
            </span>
            <div>
              <strong>{tr("Марат ещё не принял приглашение")}</strong>
              <small>{tr("Демонстрационный статус")}</small>
            </div>
          </div>
        </Dialog>
      )}
      {notice && (
        <div role="status" className="toast">
          <Check size={18} />
          {tr(notice)}
          <button
            aria-label={tr("Скрыть уведомление")}
            onClick={() => setNotice("")}
          >
            <X size={16} />
          </button>
        </div>
      )}
    </div>
  );
}
createRoot(document.getElementById("root")!).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>,
);
