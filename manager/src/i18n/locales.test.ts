import i18next from "i18next";
import { expect, it } from "vitest";

import "@/i18n";
import { problemText } from "@/lib/problem";
import ca from "./locales/ca/setup.json";
import en from "./locales/en/setup.json";
import es from "./locales/es/setup.json";

function texts(value: object, path = ""): Array<[string, string]> {
  return Object.entries(value as Record<string, string | object>).flatMap(
    ([key, item]) =>
      typeof item === "string"
        ? [[path + key, item] as [string, string]]
        : texts(item, `${path}${key}.`),
  );
}

function shape(value: object) {
  return texts(value)
    .map(([key, text]) => [key, (text.match(/{{\w+/g) ?? []).sort().join()])
    .sort(([left], [right]) => left.localeCompare(right));
}

it("has the same texts and values in every language", () => {
  expect(shape(es)).toEqual(shape(en));
  expect(shape(ca)).toEqual(shape(en));
});

function misspelled(value: object, wrong: RegExp) {
  return texts(value).filter(([, text]) =>
    wrong.test(text.replace(/{{.*?}}/g, "")),
  );
}

// These words are always wrong without their accent or ñ.
it("spells Spanish and Catalan with their accents", () => {
  const wrong = {
    es: /[cs]ion(?![\p{L}])|anad|codigo|direccion|(?<!\p{L})(aqui|despues|mas|aun|todavia|ultim[ao])(?!\p{L})/iu,
    ca: /[cs]io(?!\p{L})|adreca|(?<!\p{L})(codi de configuracio|mes tard|llancador)(?!\p{L})/iu,
  };
  expect(misspelled(es, wrong.es)).toEqual([]);
  expect(misspelled(ca, wrong.ca)).toEqual([]);
});

it.each([
  "address_not_found",
  "no_connection",
  "no_setup",
  "setup_unreachable",
  "launcher_not_opened",
  "download_failed",
  "mojang_download_failed",
  "files_in_use",
  "challenge_invalid",
  "challenge_expired",
  "fingerprint_mismatch",
  "profile_invalid",
  "rate_limited",
])("explains %s in the language of the player", (code) => {
  const seen = (["en", "es", "ca"] as const).map((language) =>
    problemText(
      { code, message: "Raw detail" },
      i18next.getFixedT(language),
      "SKlauncher",
    ),
  );
  expect(new Set(seen).size).toBe(3);
  for (const text of seen) {
    expect(text).not.toMatch(/Raw detail|{{|\$t|errors\./);
  }
});

it.each(["challenge_invalid", "challenge_expired", "fingerprint_mismatch"])(
  "explains %s without assuming that Minecraft showed the code",
  (code) => {
    for (const language of ["en", "es", "ca"] as const) {
      const t = i18next.getFixedT(language);
      const problem = { code, message: "Raw detail" };
      const invitation = problemText(problem, t, undefined, "invitation");
      expect(invitation).toMatch(/invita/);
      expect(invitation).not.toBe(problemText(problem, t));
    }
  },
);

it("keeps the original detail of any other problem", () => {
  const t = i18next.getFixedT("es");
  const expected = "Algo ha salido mal. Detalles: Raw detail";
  expect(problemText({ code: null, message: "Raw detail" }, t)).toBe(expected);
  expect(problemText({ code: "new", message: "Raw detail" }, t)).toBe(expected);
  expect(problemText("Raw detail", t)).toBe(expected);
});
