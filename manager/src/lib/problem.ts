import type { TFunction } from "i18next";

/**
 * Failed commands reject with a message and, for known problems, a code. The
 * context picks `errors.<code>_<context>` when that text exists.
 */
export function problemText(
  error: unknown,
  t: TFunction,
  launcher?: string,
  context?: string,
) {
  const { code, message = String(error) } = (error ?? {}) as {
    code?: string | null;
    message?: string;
  };
  const other = t("errors.other", { message });

  return code
    ? t(`errors.${code}`, { defaultValue: other, launcher, context })
    : other;
}
