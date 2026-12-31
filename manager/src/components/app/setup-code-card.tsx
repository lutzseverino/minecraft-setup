import { KeyRoundIcon } from "lucide-react";
import { useTranslation } from "react-i18next";

import { AppButton } from "@/components/app/app-button";
import {
  AppCard,
  AppCardContent,
  AppCardHeader,
  AppCardTitle,
} from "@/components/app/app-card";
import { SetupCodeInput } from "@/components/app/setup-code-input";
import { StatusRow } from "@/components/app/status-row";
import type { SetupCodeResult } from "@/lib/types";

type SetupCodeCardProps = Readonly<{
  blocked: boolean;
  isSending: boolean;
  onChange: (code: string) => void;
  onSend: () => void;
  /** The rejected attempt, or null when no code was sent yet. */
  result: SetupCodeResult | null;
  value: string;
}>;

export function SetupCodeCard({
  blocked,
  isSending,
  onChange,
  onSend,
  result,
  value,
}: SetupCodeCardProps) {
  const { t } = useTranslation();
  const canSend = !blocked && !isSending && value.trim() !== "";

  return (
    <AppCard>
      <AppCardHeader>
        <AppCardTitle className="flex items-center gap-2 text-sm">
          <KeyRoundIcon className="size-4" />
          {t(result ? "code.retryTitle" : "code.lateTitle")}
        </AppCardTitle>
      </AppCardHeader>
      <AppCardContent className="grid gap-3">
        <div aria-live="assertive">
          {result && !isSending ? (
            <StatusRow label={result.message} tone="error" />
          ) : null}
        </div>
        <SetupCodeInput
          onChange={onChange}
          onEnter={() => {
            if (canSend) {
              onSend();
            }
          }}
          readOnly={isSending}
          value={value}
        />
        <AppButton
          className="justify-self-start"
          disabled={!canSend}
          onClick={onSend}
        >
          {t(isSending ? "code.sending" : "code.send")}
        </AppButton>
      </AppCardContent>
    </AppCard>
  );
}
