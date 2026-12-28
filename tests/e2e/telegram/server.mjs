// A fake Telegram: the Bot API on port 443 (as api.telegram.org) and a control API for the tests on port 8090.
// It knows only what the backend uses. Everything is kept in memory: a restart forgets the users.
import http from "node:http";
import https from "node:https";
import { createHmac, randomBytes } from "node:crypto";
import { readFileSync } from "node:fs";

const bots = {
  main: { token: process.env.MAIN_TOKEN, username: process.env.MAIN_USERNAME },
  sms: { token: process.env.SMS_TOKEN, username: "mura_e2e_sms_bot" },
};
const users = new Map();
const messages = [];
const answers = [];
const updates = { main: [], sms: [] };
const waiting = { main: new Set(), sms: new Set() };
const polledAt = {};
let lastId = 0;
const nextId = () => ++lastId;
const now = () => Math.floor(Date.now() / 1000);

class Refused extends Error {
  constructor(code, text) {
    super(text);
    this.code = code;
  }
}
function need(ok, code, text) {
  if (!ok) throw new Refused(code, text);
}

async function parameters(request) {
  const url = new URL(request.url, "http://x");
  const parts = [];
  for await (const part of request) parts.push(part);
  const text = Buffer.concat(parts).toString("utf8");
  const form = /urlencoded/.test(request.headers["content-type"] ?? "");
  const body = !text ? {} : form ? Object.fromEntries(new URLSearchParams(text)) : JSON.parse(text);
  return { ...Object.fromEntries(url.searchParams), ...body };
}
function send(response, status, value) {
  response.writeHead(status, { "Content-Type": "application/json" });
  response.end(JSON.stringify(value));
}

// ---- Bot API

const botUser = (bot) => ({
  id: Number(bots[bot].token.split(":")[0]),
  is_bot: true,
  first_name: "MURA e2e",
  username: bots[bot].username,
});
const messageView = (message) => ({
  message_id: message.id,
  date: message.date,
  text: message.text,
  chat: { id: message.user, type: "private" },
  from: botUser(message.bot),
});

function readMarkup(markup) {
  if (typeof markup === "string") markup = JSON.parse(markup);
  for (const button of (markup?.inline_keyboard ?? []).flat()) {
    need(!button.web_app || button.web_app.url.startsWith("https://"), 400, "Bad Request: Only HTTPS links are allowed");
    need(Buffer.byteLength(button.callback_data ?? "") <= 64, 400, "Bad Request: BUTTON_DATA_INVALID");
  }
  return markup;
}
function ownMessage(bot, p) {
  const found = messages.find(
    (m) => m.bot === bot && m.user === Number(p.chat_id) && m.id === Number(p.message_id),
  );
  need(found, 400, "Bad Request: message to edit not found");
  return found;
}

const methods = {
  getme: (bot) => ({
    ...botUser(bot),
    can_join_groups: false,
    can_read_all_group_messages: false,
    supports_inline_queries: false,
  }),
  async getupdates(bot, p, request) {
    polledAt[bot] = Date.now();
    const offset = Number(p.offset ?? 0);
    if (offset > 0) updates[bot] = updates[bot].filter((u) => u.update_id >= offset);
    const seconds = Math.min(Number(p.timeout ?? 0), 50);
    if (!updates[bot].length && seconds > 0) {
      await new Promise((done) => {
        const wake = () => {
          clearTimeout(timer);
          waiting[bot].delete(wake);
          request.socket.off("close", wake);
          done();
        };
        const timer = setTimeout(wake, seconds * 1000);
        waiting[bot].add(wake);
        request.socket.on("close", wake);
      });
    }
    polledAt[bot] = Date.now();
    return updates[bot].slice(0, Number(p.limit ?? 100));
  },
  sendmessage(bot, p) {
    const user = users.get(Number(p.chat_id));
    need(user, 400, "Bad Request: chat not found");
    need(user.started.includes(bot), 403, "Forbidden: bot can't initiate conversation with a user");
    need(p.text, 400, "Bad Request: message text is empty");
    need([...p.text].length <= 4096, 400, "Bad Request: message is too long");
    const message = { id: nextId(), bot, user: user.id, date: now(), text: p.text, markup: readMarkup(p.reply_markup) };
    messages.push(message);
    return messageView(message);
  },
  answercallbackquery(bot, p) {
    answers.push({ id: p.callback_query_id, text: p.text ?? null });
    return true;
  },
  editmessagetext(bot, p) {
    const message = ownMessage(bot, p);
    // The first text stays in the list too: the search of the messages must see both.
    message.earlier = [...(message.earlier ?? []), message.text];
    message.text = p.text;
    message.markup = readMarkup(p.reply_markup);
    return messageView(message);
  },
  editmessagereplymarkup(bot, p) {
    const message = ownMessage(bot, p);
    message.markup = readMarkup(p.reply_markup);
    return messageView(message);
  },
};
for (const name of ["deletewebhook", "setmycommands", "setchatmenubutton", "close", "logout"]) methods[name] = () => true;

const telegramCertificate = {
  key: readFileSync("/e2e/certs/telegram.key"),
  cert: readFileSync("/e2e/certs/telegram.pem"),
};
https
  .createServer(telegramCertificate, async (request, response) => {
    const [, token, method = ""] = /^\/bot([^/]+)\/([A-Za-z]+)/.exec(decodeURIComponent(request.url)) ?? [];
    const bot = Object.keys(bots).find((name) => bots[name].token === token);
    try {
      need(bot, 401, "Unauthorized");
      const run = methods[method.toLowerCase()];
      need(run, 404, "Not Found: method not found");
      send(response, 200, { ok: true, result: await run(bot, await parameters(request), request) });
    } catch (error) {
      const code = error.code >= 400 ? error.code : 500;
      if (code === 404 || code === 500) console.error("Bot API:", method, error.message);
      send(response, code, { ok: false, error_code: code, description: error.message });
    }
  })
  .listen(443);

// ---- Control API

const userView = (user) => ({
  id: user.id,
  is_bot: false,
  first_name: user.firstName,
  username: "user_" + user.id,
  language_code: "ru",
});
function push(bot, content) {
  updates[bot].push({ update_id: nextId(), ...content });
  for (const wake of [...waiting[bot]]) wake();
}
function pushMessage(bot, user, content) {
  const chat = { id: user.id, type: "private", first_name: user.firstName };
  push(bot, { message: { message_id: nextId(), date: now(), chat, from: userView(user), ...content } });
}
/** initData as Telegram makes it, signed with the invented token of the main bot. */
function initData(user) {
  const fields = {
    query_id: "AA" + randomBytes(16).toString("base64url"),
    user: JSON.stringify({ ...userView(user), allows_write_to_pm: true }).replaceAll("/", "\\/"),
    auth_date: String(now()),
    signature: randomBytes(64).toString("base64url"),
  };
  const key = createHmac("sha256", "WebAppData").update(bots.main.token).digest();
  const check = Object.keys(fields).sort().map((name) => `${name}=${fields[name]}`).join("\n");
  const hash = createHmac("sha256", key).update(check).digest("hex");
  return new URLSearchParams({ ...fields, hash }).toString().replaceAll("+", "%20");
}

const routes = [
  ["GET", /^\/health$/, () => ({
    polling: Object.keys(polledAt).filter((bot) => Date.now() - polledAt[bot] < 60000).sort(),
  })],
  ["POST", /^\/users$/, (_, p) => {
    const id = 7000000001 + users.size;
    const phone = "+7700000" + String(users.size + 1).padStart(4, "0");
    const user = { id, firstName: p.firstName, phone, started: [] };
    users.set(id, user);
    return user;
  }],
  ["POST", /^\/users\/(\d+)\/start$/, (user, p) => {
    if (!user.started.includes(p.bot)) user.started.push(p.bot);
    const text = "/start" + (p.parameter ? " " + p.parameter : "");
    pushMessage(p.bot, user, { text, entities: [{ type: "bot_command", offset: 0, length: 6 }] });
    return {};
  }],
  ["POST", /^\/users\/(\d+)\/contact$/, (user, p) => {
    const contact = { phone_number: user.phone.slice(1), first_name: user.firstName, user_id: user.id };
    pushMessage(p.bot, user, { contact });
    return {};
  }],
  // Presses the first inline button: a callback goes to the bot, a Mini App button returns its address.
  ["POST", /^\/users\/(\d+)\/press$/, (user, p) => {
    const message = messages.find((m) => m.id === p.messageId && m.user === user.id);
    const button = message?.markup?.inline_keyboard?.[0]?.[0];
    need(button, 404, "no such message or button");
    if (button.web_app) return { webApp: button.web_app.url };
    const id = String(randomBytes(6).readUIntBE(0, 6));
    push(message.bot, {
      callback_query: {
        id,
        from: userView(user),
        chat_instance: String(user.id),
        data: button.callback_data,
        message: { ...messageView(message), reply_markup: message.markup },
      },
    });
    return { callbackQueryId: id };
  }],
  ["GET", /^\/users\/(\d+)\/messages$/, (user, p) =>
    messages.filter((m) => m.user === user.id && m.id > Number(p.after ?? 0) && (!p.bot || m.bot === p.bot))],
  ["GET", /^\/messages$/, () => messages],
  ["GET", /^\/answers$/, (_, p) => answers.find((answer) => answer.id === p.id) ?? null],
  ["POST", /^\/users\/(\d+)\/init-data$/, (user) => ({ initData: initData(user) })],
];
http
  .createServer(async (request, response) => {
    const path = new URL(request.url, "http://x").pathname;
    try {
      for (const [method, pattern, run] of routes) {
        const match = method === request.method && pattern.exec(path);
        if (!match) continue;
        const user = match[1] && users.get(Number(match[1]));
        need(!match[1] || user, 404, "no such user");
        return send(response, 200, run(user, await parameters(request)));
      }
      send(response, 404, { error: "no such route" });
    } catch (error) {
      send(response, error.code >= 400 ? error.code : 500, { error: error.message });
    }
  })
  .listen(8090);
process.on("SIGTERM", () => process.exit(0));
