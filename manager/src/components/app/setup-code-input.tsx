import { useTranslation } from "react-i18next";

import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";

type SetupCodeInputProps = Readonly<{
  label: string;
  onChange: (code: string) => void;
  onEnter: () => void;
  readOnly: boolean;
  value: string;
}>;

export function SetupCodeInput({
  label,
  onChange,
  onEnter,
  readOnly,
  value,
}: SetupCodeInputProps) {
  const { t } = useTranslation();

  return (
    <>
      <Label htmlFor="setup-code">{label}</Label>
      <Input
        autoComplete="off"
        id="setup-code"
        maxLength={19}
        onChange={(event) => onChange(event.target.value)}
        onKeyDown={(event) => {
          if (event.key === "Enter") {
            onEnter();
          }
        }}
        placeholder={t("server.codePlaceholder")}
        readOnly={readOnly}
        spellCheck={false}
        value={value}
      />
    </>
  );
}
