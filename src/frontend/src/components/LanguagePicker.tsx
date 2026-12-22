import { rememberLanguage } from "../mini-language";
import { localStore } from "../web-storage";
import { useTranslation } from "react-i18next";
export function LanguagePicker() {
  const { i18n } = useTranslation();
  return (
    <label className="language-picker">
      <span className="sr-only">Тіл / Язык</span>
      <select
        aria-label="Тіл / Язык"
        value={i18n.language}
        onChange={(e) => {
          void i18n.changeLanguage(e.target.value);
          document.documentElement.lang = e.target.value;
          rememberLanguage(e.target.value, localStore());
        }}
      >
        <option value="ru">Русский</option>
        <option value="kk">Қазақша</option>
      </select>
    </label>
  );
}
