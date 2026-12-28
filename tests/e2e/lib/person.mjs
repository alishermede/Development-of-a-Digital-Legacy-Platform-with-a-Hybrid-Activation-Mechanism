// A fake Telegram user: their chats with the bots, and the real Mini App on their simulated phone.
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import path from "node:path";
import { E2E } from "./run.mjs";
import { button, sleep, tg, until, WEB } from "./stand.mjs";

const THEME = {
  bg_color: "#ffffff",
  text_color: "#000000",
  hint_color: "#707579",
  link_color: "#3390ec",
  button_color: "#3390ec",
  button_text_color: "#ffffff",
  secondary_bg_color: "#f4f4f5",
};
const PHONE = {
  viewport: { width: 412, height: 915 },
  isMobile: true,
  hasTouch: true,
  userAgent:
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 " +
    "Mobile Safari/537.36 Telegram-Android/11.5.3 (Google Pixel 8; Android 14; SDK 34; HIGH)",
};

export class Person {
  constructor(run, user) {
    this.run = run;
    this.id = user.id;
    this.firstName = user.firstName;
    this.phone = user.phone;
    this.storageFile = path.join(E2E, "state", "secure", `${this.id}.json`);
    // The fake Telegram gives the same IDs after a restart: a phone starts empty.
    mkdirSync(path.dirname(this.storageFile), { recursive: true });
    writeFileSync(this.storageFile, "{}");
  }

  /** What the simulated SecureStorage of the phone holds. */
  secrets() {
    return JSON.parse(readFileSync(this.storageFile, "utf8"));
  }

  // ---- Chats

  messages(options = {}) {
    return tg("GET", `/users/${this.id}/messages?${new URLSearchParams(options)}`);
  }

  async lastMessageId() {
    return (await this.messages()).at(-1)?.id ?? 0;
  }

  waitMessage(pattern, { bot = "main", after = 0 } = {}) {
    return until(`a message ${pattern} to ${this.firstName}`, async () =>
      (await this.messages({ bot, after })).find((message) => pattern.test(message.text)));
  }

  async start(parameter, pattern, bot = "main") {
    const after = await this.lastMessageId();
    await tg("POST", `/users/${this.id}/start`, { bot, parameter });
    return this.waitMessage(pattern, { bot, after });
  }

  async shareContact(bot) {
    const after = await this.lastMessageId();
    await tg("POST", `/users/${this.id}/contact`, { bot });
    return this.waitMessage(/./, { bot, after });
  }

  async subscribeSms() {
    await this.start(undefined, /./, "sms");
    await this.shareContact("sms");
  }

  /** Presses the button of a message: returns the answer of the bot, or the address of the Mini App. */
  async press(message) {
    const { webApp, callbackQueryId } = await tg("POST", `/users/${this.id}/press`, { messageId: message.id });
    if (webApp) return webApp;
    return (await until("the answer to the button", () => tg("GET", `/answers?id=${callbackQueryId}`))).text;
  }

  /** The Mini App from the button of the last message that has one. */
  async openFromChat() {
    const last = (await this.messages({ bot: "main" })).filter((message) => message.markup?.inline_keyboard).at(-1);
    return this.openMini(await this.press(last));
  }

  /** /start with the link, the own contact, the button of the bot, the consent. this.code: the safety code. */
  async acceptInvitation(startParameter) {
    const after = await this.lastMessageId();
    await this.start(startParameter, /приглашает вас/);
    await this.shareContact("main");
    const message = await this.waitMessage(/Откройте приглашение/, { after });
    const mini = await this.openMini(await this.press(message));
    this.code = await mini.accept();
    await mini.close();
  }

  // ---- Phone

  async openMini(url = WEB + "/mini") {
    this.device ??= await this.newDevice();
    const page = await this.device.newPage();
    const { initData } = await tg("POST", `/users/${this.id}/init-data`);
    const launch = new URLSearchParams({
      tgWebAppData: initData,
      tgWebAppVersion: "9.1",
      tgWebAppPlatform: "android",
      tgWebAppThemeParams: JSON.stringify(THEME),
    });
    await page.goto(url + "#" + launch.toString().replaceAll("+", "%20"));
    const mini = new MiniApp(this, page);
    await mini.idle();
    return mini;
  }

  async newDevice() {
    const context = await this.run.context(this.firstName, PHONE);
    await context.exposeBinding("__e2eTelegram", (_, type, data) => this.telegramAnswer(type, data));
    await context.addInitScript(() => {
      window.TelegramWebviewProxy = {
        async postEvent(type, data) {
          const answer = await window.__e2eTelegram(type, data ? JSON.parse(data) : undefined);
          if (answer) window.Telegram?.WebView?.receiveEvent(answer[0], answer[1]);
        },
      };
      // The WebView of Android has no Web Share, Chrome on a desktop has.
      for (const name of ["share", "canShare"])
        Object.defineProperty(Navigator.prototype, name, { value: undefined, configurable: true });
    });
    return context;
  }

  /** What the Telegram app answers to an event of the page; the file of this person is their SecureStorage. */
  telegramAnswer(type, data) {
    const req_id = data?.req_id;
    const stored = existsSync(this.storageFile) ? this.secrets() : {};
    switch (type) {
      case "web_app_secure_storage_get_key":
        return ["secure_storage_key_received", { req_id, value: stored[data.key] ?? null }];
      case "web_app_secure_storage_save_key":
        if (data.value === null) delete stored[data.key];
        else stored[data.key] = data.value;
        writeFileSync(this.storageFile, JSON.stringify(stored));
        return ["secure_storage_key_saved", { req_id }];
      case "web_app_request_theme":
        return ["theme_changed", { theme_params: THEME }];
      case "web_app_request_viewport":
        return ["viewport_changed", { width: 412, height: 915, is_expanded: true, is_state_stable: true }];
      case "web_app_request_safe_area":
        return ["safe_area_changed", { top: 0, bottom: 0, left: 0, right: 0 }];
      case "web_app_request_content_safe_area":
        return ["content_safe_area_changed", { top: 0, bottom: 0, left: 0, right: 0 }];
      case "web_app_open_popup":
        return ["popup_closed", { button_id: data.buttons?.[0]?.id ?? "" }];
      case "web_app_invoke_custom_method":
        return ["custom_method_invoked", { req_id, error: "UNKNOWN_METHOD" }];
    }
  }
}

class MiniApp {
  constructor(person, page) {
    this.person = person;
    this.page = page;
  }

  /** Waits until the page does not work; its refresh button is busy meanwhile. */
  async idle() {
    const ready = this.page.locator('.mini-actions button[aria-busy="false"]').or(this.page.locator(".mini-hero"));
    await until("the Mini App", () => ready.count(), { timeout: 30_000 });
  }

  async message() {
    return (await this.page.locator(".mini-message").allInnerTexts()).join(" ");
  }

  async tap(name, expected = "", scope = this.page) {
    await button(scope, name).click();
    await this.idle();
    const message = await this.message();
    if (!message.includes(expected))
      throw new Error(`${this.person.firstName}, "${name}": wanted "${expected}", got "${message}"`);
  }

  /** Accepts the invitation and returns the safety code. */
  async accept() {
    await this.page.getByLabel("Согласен участвовать").check();
    await this.tap("Принять приглашение", "Приглашение принято.");
    return this.page.locator("output.mini-safety").innerText();
  }

  async confirm(ownerName) {
    const heading = this.page.getByRole("heading", { name: ownerName, exact: true });
    const card = this.page.locator("section.mini-card").filter({ has: heading });
    await this.tap("Подтвердить событие", "", card);
    await this.tap("Я подтверждаю событие", "Подтверждение записано.", card);
  }

  /** How many capsules can be opened now. */
  openable() {
    return button(this.page, "Открыть капсулу").count();
  }

  /** Opens the only released capsule and saves its files. */
  async openCapsule() {
    const panel = this.page.getByRole("region", { name: "Открытая капсула" });
    // The clock of Docker Desktop may step back by a second or two; a capsule released just now is then
    // "scheduled" again, or its content is refused with 403. Two more attempts, no more.
    for (let attempt = 0; attempt < 3 && !(await panel.count()); attempt++) {
      if (attempt) {
        this.person.run.log("the capsule is not available yet (clock of the containers), again in 2 s");
        await sleep(2000);
        await this.tap("Обновить");
      }
      if (!(await this.openable())) continue;
      await button(this.page, "Открыть капсулу").click();
      await until("the opened capsule or a refusal", async () => (await panel.count()) || (await this.message()), {
        timeout: 60_000,
      });
    }
    if (!(await panel.count())) throw new Error(`The capsule did not open: ${await this.message()}`);
    const files = [];
    for (const file of await panel.locator(".decrypted-file").all()) {
      const [download] = await Promise.all([
        this.page.waitForEvent("download"),
        button(file, "Сохранить файл").click(),
      ]);
      files.push({ name: await file.locator("strong").innerText(), bytes: readFileSync(await download.path()) });
    }
    return {
      title: await panel.getByRole("heading").first().innerText(),
      text: await panel.locator(".mini-plaintext").innerText(),
      files,
    };
  }

  close() {
    return this.page.close();
  }
}
