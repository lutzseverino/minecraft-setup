import { useTranslation } from "react-i18next";

import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";

type SetupCodeInputProps = Readonly<{
  onChange: (code: string) => void;
  onEnter: () => void;
  readOnly: boolean;
  value: string;
}>;

export function SetupCodeInput({
  onChange,
  onEnter,
  readOnly,
  value,
}: SetupCodeInputProps) {
  const { t } = useTranslation();

  return (
    <>
      <Label htmlFor="setup-code">{t("code.label")}</Label>
      <Input
        aria-describedby="setup-code-help"
        autoComplete="off"
        id="setup-code"
        // An invitation code has 23 characters. Leave room for pasted spaces.
        maxLength={32}
        onChange={(event) => onChange(event.target.value)}
        onKeyDown={(event) => {
          if (event.key === "Enter") {
            onEnter();
          }
        }}
        readOnly={readOnly}
        spellCheck={false}
        value={value}
      />
      <p className="text-sm text-muted-foreground" id="setup-code-help">
        {t("code.help")}
      </p>
    </>
  );
}
