import { invitationFromUrl, keyCheckFromUrl } from "./mini-launch";
import {
  init,
  retrieveLaunchParams,
  retrieveRawInitData,
  secureStorage,
  miniApp,
  viewport,
} from "@tma.js/sdk-react";
import { sdkTelegramApp } from "./telegram-sdk";
import type { TelegramApp } from "./telegram";
import { AppRoot, Button } from "@telegram-apps/telegram-ui";
import "@telegram-apps/telegram-ui/dist/styles.css";
import i18n, { tr } from "./i18n";
import { startLanguage } from "./mini-language";
import { localStore } from "./web-storage";
import { keepToken } from "./kept-token";
import { useTranslation } from "react-i18next";
import { LanguagePicker } from "./components/LanguagePicker";
import React, { useState } from "react";
import { createRoot } from "react-dom/client";
import { ShieldCheck, LockKeyhole } from "lucide-react";
import { probe, supported } from "./telegram";
import "./styles.css";
import "@fontsource-variable/golos-text";
import "./visual.css";
import "./mini.css";
import "./mini-design.css";
import "./editorial-design.css";
import { BrandMark } from "./components/BrandMark";
import { MiniConnected } from "./MiniConnected";
import type { SdkStorage } from "./telegram-sdk";
const launchInvitation = invitationFromUrl(location.href);
if (new URL(location.href).searchParams.has("invitation"))
  history.replaceState(history.state, "", launchInvitation.cleanUrl);
const launchKeyCheck = keyCheckFromUrl(location.href);
if (new URL(location.href).searchParams.has("key-check"))
  history.replaceState(history.state, "", launchKeyCheck.cleanUrl);
const invitationToken = keepToken("mura_invitation", launchInvitation.token);
let liveStorage: SdkStorage | undefined;
let app: TelegramApp | undefined;
let sdkReady = false;
let closeApp: (() => void) | undefined;
try {
  const launch = retrieveLaunchParams();
  init({ acceptCustomStyles: false });
  app = sdkTelegramApp(
    launch.tgWebAppPlatform,
    launch.tgWebAppVersion,
    retrieveRawInitData() ?? "",
    secureStorage.setItem.isAvailable() &&
      secureStorage.getItem.isAvailable() &&
      secureStorage.deleteItem.isAvailable()
      ? secureStorage
      : undefined,
  );
  if (miniApp.ready.isAvailable()) miniApp.ready();
  if (viewport.expand.isAvailable()) viewport.expand();
  if (miniApp.close.isAvailable()) closeApp = () => miniApp.close();
  sdkReady = true;
  if (supported(app))
    liveStorage = {
      setItem: (key, value) =>
        withStorageTimeout(secureStorage.setItem(key, value)),
      getItem: (key) => withStorageTimeout(secureStorage.getItem(key)),
      deleteItem: (key) => withStorageTimeout(secureStorage.deleteItem(key)),
    };
} catch {
  /* Browser preview has no Telegram launch parameters. */
}
const language = startLanguage(app?.initData ?? "", localStore());
void i18n.changeLanguage(language);
document.documentElement.lang = language;
app?.ready();
app?.expand();
if (import.meta.env.MODE === "mock") {
  const values = new Map<string, string>();
  liveStorage = {
    async getItem(key) {
      return { value: values.get(key) ?? null };
    },
    async setItem(key, value) {
      values.set(key, value);
    },
    async deleteItem(key) {
      values.delete(key);
    },
  };
}
function withStorageTimeout<T>(operation: Promise<T>): Promise<T> {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error("STORAGE_TIMEOUT")), 10000);
    operation.then(
      (value) => {
        clearTimeout(timer);
        resolve(value);
      },
      () => {
        clearTimeout(timer);
        reject(new Error("STORAGE_UNAVAILABLE"));
      },
    );
  });
}
function Mini() {
  useTranslation();
  const [status, setStatus] = useState("Проверка ещё не запускалась.");
  const [busy, setBusy] = useState(false);
  async function check() {
    if (!app || busy) return;
    setBusy(true);
    setStatus("Проверяем запись, чтение и удаление…");
    try {
      await probe(app, crypto.randomUUID());
      setStatus(
        "Запись, чтение и удаление прошли. Это проверка API на устройстве, а не аудит защиты ключей.",
      );
    } catch (e) {
      setStatus(e instanceof Error ? e.message : "Проверка не завершена.");
    } finally {
      setBusy(false);
    }
  }
  return (
    <main className="mini-shell">
      <a className="mini-skip" href="#mini-content">
        {tr("Перейти к содержимому")}
      </a>
      <header className="mini-brand">
        <a className="mini-home" href="./" aria-label="MURA">
          <BrandMark />
        </a>
        <LanguagePicker />
      </header>
      {import.meta.env.MODE === "mock" && (
        <details className="mini-demo">
          <summary>{tr("Тестовый режим")}</summary>
          <p>
            {tr(
              "Telegram и SecureStorage заменены тестовым сервером и памятью страницы. Не вводите личные данные.",
            )}
          </p>
        </details>
      )}
      <div id="mini-content" tabIndex={-1}>
        {(app?.initData || import.meta.env.MODE === "mock") && liveStorage ? (
          <MiniConnected
            invitationToken={
              import.meta.env.MODE === "mock" ? "token" : invitationToken
            }
            initData={
              import.meta.env.MODE === "mock"
                ? "fixture&start_param=inv_token"
                : app!.initData
            }
            storage={liveStorage}
            keyCheck={launchKeyCheck.keyCheck}
            close={closeApp}
          />
        ) : (
          <>
            <section className="mini-hero">
              <span>Telegram Mini App</span>
              <h1>{tr("Капсулы для близких")}</h1>
              <p>
                {tr(
                  "Приглашения, подтверждения события и капсулы, которые вам передали.",
                )}
              </p>
              <ShieldCheck size={48} strokeWidth={1.2} />
            </section>
            <section className="mini-card">
              <div className="mini-card-heading">
                <span className="mini-icon">
                  <LockKeyhole size={20} aria-hidden="true" />
                </span>
                <h2>{tr("Запуск через Telegram")}</h2>
              </div>
              <p>
                {sdkReady && app?.initData
                  ? tr(
                      "Для работы с капсулами нужен Telegram для Android или iOS с поддержкой хранилища ключей.",
                    )
                  : tr(
                      "Откройте приложение через бота Telegram. В браузере доступен предварительный просмотр.",
                    )}
              </p>
            </section>
            <details className="mini-card mini-compat">
              <summary>{tr("Проверка совместимости")}</summary>
              <p>
                {supported(app)
                  ? tr("Можно проверить работу с безвредным тестовым маркером.")
                  : tr(
                      "Для проверки нужен Telegram для Android или iOS с поддержкой SecureStorage.",
                    )}
              </p>
              <Button
                size="l"
                stretched
                disabled={!sdkReady || !supported(app) || busy}
                onClick={check}
              >
                {busy ? tr("Проверяем…") : tr("Проверить хранилище")}
              </Button>
              <p role="status" aria-live="polite">
                {tr(status)}
              </p>
            </details>
          </>
        )}
      </div>
      <footer>
        {app?.initData && liveStorage
          ? tr("Ключ хранится в SecureStorage этого устройства.")
          : tr("Прототип. Реальные данные и ключи не используются")}
        <br />
        <a className="mini-owner-link" href="./connected.html">
          <span>{tr("Кабинет владельца")}</span>
        </a>
      </footer>
    </main>
  );
}
createRoot(document.getElementById("root")!).render(
  <React.StrictMode>
    <AppRoot
      appearance="light"
      platform={app?.platform === "ios" ? "ios" : "base"}
    >
      <Mini />
    </AppRoot>
  </React.StrictMode>,
);
