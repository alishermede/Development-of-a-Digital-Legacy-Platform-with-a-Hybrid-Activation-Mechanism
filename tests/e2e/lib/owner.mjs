// The owner in the cabinet: every step is done on the real pages.
import { randomBytes, randomUUID } from "node:crypto";
import { button, expectAfter, mailTo, refuseOnAlert, until, WEB } from "./stand.mjs";

const SECTIONS = { capsules: "Капсулы", people: "Близкие люди", activation: "Передача", settings: "Настройки" };

export class Owner {
  constructor(run, { name = "Тест Владелец", password = "e2e " + randomBytes(9).toString("base64url") } = {}) {
    this.run = run;
    this.name = name;
    this.password = password;
    this.email = `owner-${randomUUID().slice(0, 13)}@example.test`;
  }

  async open(url = "/") {
    this.context ??= await this.run.context("owner", { viewport: { width: 1280, height: 900 } });
    this.page ??= await this.context.newPage();
    // about:blank first: a new #fragment alone would not load the page again.
    await this.page.goto("about:blank");
    await this.page.goto(new URL(url, WEB).href);
    return this.page;
  }

  // ---- Account

  /** The registration form, the recovery key and the link from the email. */
  async register() {
    const page = await this.open();
    await button(page, "Регистрация").click();
    await page.locator('input[name="email"]').fill(this.email);
    await page.locator('input[name="password"]').fill(this.password);
    await expectAfter(page, () => button(page, "Создать аккаунт").click(), "Сохраните ключ восстановления");
    this.recoveryKey = await page.locator("code").innerText();
    await button(page, "Я сохранил ключ").click();
    const mail = await mailTo(this.email, /#confirm-email=/);
    await this.open(/https:\/\/\S+#confirm-email=[\w-]+/.exec(mail.Text)[0]);
    await expectAfter(page, () => button(page, "Подтвердить адрес").click(), "Почта подтверждена");
  }

  /** Also after a reload with a live session, when the page asks only for the password. */
  async login() {
    const page = await this.open();
    const email = page.locator('input[name="email"]');
    await email.and(page.locator(":enabled")).waitFor();
    if (await email.isEditable()) await email.fill(this.email);
    await page.locator('input[name="password"]').fill(this.password);
    await page.locator(".auth-panel form > button").last().click();
    await until("the cabinet", async () => {
      if (await page.locator(".connected-shell").count()) return true;
      await refuseOnAlert(page, "login");
    }, { timeout: 30_000 });
    await this.idle();
  }

  logout() {
    return expectAfter(this.page, () => button(this.page, "Выйти").click(), "Вы вышли из аккаунта.");
  }

  async idle() {
    await this.page.locator('button[aria-label="Обновить данные"]:enabled').waitFor();
  }

  /** Opens a section with fresh data: capsules, people, activation or settings. */
  async section(id) {
    await button(this.page.getByRole("navigation"), SECTIONS[id]).click();
    await this.idle();
    await this.page.locator('button[aria-label="Обновить данные"]').click();
    await this.idle();
    return this.page;
  }

  // ---- Settings

  async setName() {
    const page = await this.section("settings");
    await page.getByLabel("Ваше имя").fill(this.name);
    await expectAfter(page, () => button(page, "Сохранить имя").click(), "Имя сохранено");
  }

  /** this.telegram is the owner's own fake Telegram user. */
  async linkTelegram() {
    this.telegram = await this.run.person(this.name);
    const page = await this.section("settings");
    await expectAfter(page, () => button(page, "Подключить Telegram").click(), "Ссылка действует 15 минут");
    const link = new URL(await page.getByLabel("Откройте ссылку в Telegram").inputValue());
    await this.telegram.start(link.searchParams.get("start"), /привязан к вашему аккаунту/);
    await expectAfter(page, () => button(page, "Проверить привязку").click(), "Аккаунт привязан");
  }

  /** Confirms the phone number with the code from the SMS emulator. */
  async linkPhone() {
    await this.telegram.subscribeSms();
    const page = await this.section("settings");
    const after = await this.telegram.lastMessageId();
    await page.getByLabel("Номер телефона").fill(this.telegram.phone);
    await expectAfter(page, () => button(page, "Отправить код").click(), "Код принят каналом отправки");
    const sms = await this.telegram.waitMessage(/\b\d{6}\b/, { bot: "sms", after });
    await page.getByLabel("Код из сообщения").fill(/\b\d{6}\b/.exec(sms.text)[0]);
    await expectAfter(page, () => button(page, "Подтвердить номер").click(), "Номер подтверждён.");
  }

  /** Check-ins through Telegram and SMS. */
  async settings({ k, checkInIntervalDays, waitingPeriodDays }) {
    const page = await this.section("settings");
    const form = page.locator("form.activation-settings");
    await form.getByLabel("Проверять раз в, дней").fill(String(checkInIntervalDays));
    await form.getByLabel("Период ожидания, дней").fill(String(waitingPeriodDays));
    await form.getByLabel("Сколько подтверждений нужно").fill(String(k));
    for (const channel of ["Telegram", "SMS"]) await form.getByLabel(channel, { exact: true }).check();
    await expectAfter(page, () => button(form, "Сохранить настройки").click(), "Настройки сохранены.");
  }

  // ---- People

  /** Invites, accepts on the person's phone and compares the safety code. role: "Доверенное лицо" or "Получатель". */
  async addPerson(person, role) {
    const page = await this.section("people");
    await button(page.locator(".page-heading"), "Пригласить").click();
    const dialog = page.getByRole("dialog");
    await dialog.getByLabel("Имя", { exact: true }).fill(person.firstName);
    await dialog.getByLabel("Телефон").fill(person.phone);
    for (const label of ["Получатель", "Доверенное лицо"]) await dialog.getByLabel(label).setChecked(label === role);
    await expectAfter(page, () => button(dialog, "Создать приглашение").click(), "Приглашение создано");
    const link = new URL(await page.getByLabel("Ссылка приглашения").inputValue());
    await button(dialog, "Закрыть").click();

    await person.acceptInvitation(link.searchParams.get("start"));

    await this.section("people");
    const heading = page.getByRole("heading", { name: person.firstName, exact: true });
    const card = page.locator(".person-card").filter({ has: heading });
    await card.getByRole("button", { name: /Сверить код|Повторить сверку/ }).click();
    await this.typeCode(person.code);
    await card.getByText("Код сверен").waitFor();
  }

  async typeCode(code) {
    const dialog = this.page.getByRole("dialog");
    await dialog.getByLabel("Код с другого устройства").fill(code);
    await button(dialog, "Подтвердить совпадение").click();
    await this.dialogClosed("the comparison of the code");
  }

  /** Waits until the dialog closes; an error message in it is thrown. */
  dialogClosed(what) {
    const dialog = this.page.getByRole("dialog");
    return until(what, async () => {
      if (!(await dialog.count())) return true;
      await refuseOnAlert(dialog, what);
    }, { timeout: 30_000 });
  }

  // ---- Capsules and the process

  /** files: [{ name, mimeType, buffer }]. The codes must have been compared since this page was loaded. */
  async createCapsule({ title, text, files, recipients }) {
    const page = await this.section("capsules");
    await page.getByRole("button", { name: /Создать (первую )?капсулу/ }).first().click();
    const dialog = page.getByRole("dialog");
    await dialog.getByLabel("Название").fill(title);
    await dialog.getByLabel("Сообщение", { exact: true }).fill(text);
    await dialog.locator('input[type="file"]').setInputFiles(files);
    for (const person of recipients) await dialog.getByLabel(person.firstName, { exact: true }).check();
    await dialog.getByLabel("Дополнительная задержка, дней").fill("0");
    // "Who confirms": the owner approves k of n when the form asks.
    const approve = dialog.getByRole("button", { name: /^Подтвердить: / });
    if (await approve.count()) await approve.click();
    await expectAfter(page, () => button(dialog, "Сохранить капсулу").click(), "Капсула сохранена.", 60_000);
  }

  async arm() {
    const page = await this.section("activation");
    await expectAfter(page, () => button(page, "Запустить проверки").click(), "Проверки запущены.");
  }

  async cancel() {
    const page = await this.section("activation");
    await button(page, "Отменить передачу").click();
    const dialog = page.getByRole("dialog");
    await dialog.locator('input[autocomplete="current-password"]').fill(this.password);
    await button(dialog, "Подтвердить отмену").click();
    await this.dialogClosed("the cancellation");
  }

  /** Waits for a notice of the cabinet about the capsule keys. */
  waitKeyNotice(pattern) {
    const notice = this.page.locator(".key-update");
    const approve = notice.getByRole("button", { name: /^Подтвердить: \d+ из \d+$/ });
    return until(`the notice ${pattern}`, async () => {
      const text = (await notice.allInnerTexts()).join(" ").replace(/\s+/g, " ");
      if (pattern.test(text)) return text;
      if ((await approve.count()) && (await approve.isEnabled())) await approve.click();
    }, { timeout: 60_000 });
  }

  /** Compares the codes with the buttons of that notice until it asks no more; returns the names asked. */
  async compareAsked(persons) {
    const actions = this.page.locator(".key-update__actions");
    const ask = actions.getByRole("button", { name: /^Сверить код: / });
    const asked = [];
    await ask.first().waitFor();
    while (await ask.count()) {
      const label = (await ask.first().innerText()).trim();
      const name = label.replace("Сверить код: ", "");
      await ask.first().click();
      await this.typeCode(persons.find((person) => person.firstName === name).code);
      await button(actions, label).waitFor({ state: "detached" });
      asked.push(name);
    }
    return asked;
  }

  // ---- The API with the owner's session, only to read the state and to move the owner's clock

  async api(method, path) {
    const answer = await this.page.evaluate(async ([method, path]) => {
      const csrf = /(?:^|;\s*)DL_CSRF=([^;]+)/.exec(document.cookie)?.[1] ?? "";
      const headers = { Accept: "application/json" };
      if (method !== "GET") headers["X-DL-CSRF"] = decodeURIComponent(csrf);
      const response = await fetch("/api/v1" + path, { method, headers });
      return { status: response.status, body: await response.json() };
    }, [method, path]);
    if (answer.status !== 200) throw new Error(`${method} ${path}: ${answer.status} ${answer.body.code}`);
    return answer.body;
  }

  activation() {
    return this.api("GET", "/activation");
  }

  async state() {
    return (await this.activation()).state;
  }

  /** One scheduled event of this owner's process; the clock moves to its time. */
  nextEvent() {
    return this.api("POST", "/dev/owner-clock/next-event");
  }

  /** Lets the events happen one by one until the process is in a state; returns their types. */
  async eventsUntil(state) {
    const passed = [];
    while ((await this.state()) !== state) {
      const { nextEvent } = await this.api("GET", "/dev/owner-clock");
      if (!nextEvent || passed.length === 40) throw new Error(`No way to ${state}; events: ${passed.join(", ")}`);
      await this.nextEvent();
      passed.push(nextEvent.type);
    }
    return passed;
  }
}
