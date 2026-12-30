import i18next from "i18next";
import { initReactI18next } from "react-i18next";

import setupCa from "./locales/ca/setup.json";
import setupEn from "./locales/en/setup.json";
import setupEs from "./locales/es/setup.json";

export const languages = ["en", "es", "ca"] as const;
export type Language = (typeof languages)[number];

export const languageNames = {
  ca: "Català",
  en: "English",
  es: "Español",
} satisfies Record<Language, string>;

const languageStorageKey = "minecraft-setup-manager-language";

function isLanguage(value: string | null | undefined): value is Language {
  return languages.some((language) => language === value);
}

export function browserLanguage(
  preferences: readonly string[],
  stored?: string | null,
): Language {
  for (const language of preferences) {
    const prefix = language.toLowerCase().split("-")[0];
    if (prefix === "val") return "ca";
    if (isLanguage(prefix)) return prefix;
  }
  return isLanguage(stored) ? stored : "en";
}

function getInitialLanguage() {
  if (typeof window === "undefined") {
    return "en";
  }

  const browserLanguages = [
    ...(window.navigator.languages ?? []),
    window.navigator.language,
  ];
  return browserLanguage(
    browserLanguages,
    window.localStorage.getItem(languageStorageKey),
  );
}

void i18next.use(initReactI18next).init({
  fallbackLng: "en",
  interpolation: {
    escapeValue: false,
  },
  lng: getInitialLanguage(),
  ns: ["setup"],
  defaultNS: "setup",
  resources: {
    ca: { setup: setupCa },
    en: {
      setup: setupEn,
    },
    es: {
      setup: setupEs,
    },
  },
  supportedLngs: languages,
});

i18next.on("languageChanged", (language) => {
  if (!isLanguage(language) || typeof document === "undefined") {
    return;
  }

  document.documentElement.lang = language;
  window.localStorage.setItem(languageStorageKey, language);
});

if (typeof document !== "undefined") {
  document.documentElement.lang = i18next.language;
}
