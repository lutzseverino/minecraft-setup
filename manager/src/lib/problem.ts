import type { TFunction } from "i18next";

/** Failed commands reject with a message and, for known problems, a code. */
export function problemText(error: unknown, t: TFunction, launcher?: string) {
  const { code, message = String(error) } = (error ?? {}) as {
    code?: string | null;
    message?: string;
  };
  const other = t("errors.other", { message });

  return code ? t(`errors.${code}`, { defaultValue: other, launcher }) : other;
}
