import { PlusIcon, RefreshCwIcon, ServerIcon } from "lucide-react";
import { useTranslation } from "react-i18next";

import { AppButton } from "@/components/app/app-button";
import {
  AppCard,
  AppCardContent,
  AppCardHeader,
  AppCardTitle,
} from "@/components/app/app-card";
import { ScreenShell } from "@/components/app/screen-shell";
import { SetupCodeInput } from "@/components/app/setup-code-input";
import { StatusRow } from "@/components/app/status-row";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import type { SavedServerEntry } from "@/lib/types";

type ServerScreenProps = Readonly<{
  address: string;
  error: string | null;
  isResolving: boolean;
  onAddressChange: (address: string) => void;
  onSetupCodeChange: (code: string) => void;
  onContinue: () => void;
  onSelectSavedServer: (server: SavedServerEntry) => void;
  savedServers: SavedServerEntry[];
  setupCode: string;
}>;

export function ServerScreen({
  address,
  error,
  isResolving,
  onAddressChange,
  onSetupCodeChange,
  onContinue,
  onSelectSavedServer,
  savedServers,
  setupCode,
}: ServerScreenProps) {
  const { t } = useTranslation();
  const canContinue = !isResolving && address.trim() !== "";

  function continueIfReady() {
    if (canContinue) {
      onContinue();
    }
  }

  return (
    <ScreenShell
      actions={
        <AppButton disabled={!canContinue} onClick={onContinue}>
          {isResolving ? t("server.checking") : t("common.continue")}
        </AppButton>
      }
      eyebrow={t("server.eyebrow")}
      lead={t("server.lead")}
      notice={
        error ? (
          <StatusRow
            detail={error}
            label={t("server.errorLabel")}
            tone="error"
          />
        ) : null
      }
      title={t("server.title")}
    >
      <div className="grid gap-4">
        <AppCard>
          <AppCardHeader>
            <AppCardTitle className="flex items-center gap-2 text-sm">
              <PlusIcon className="size-4" />
              {t("server.addTitle")}
            </AppCardTitle>
          </AppCardHeader>
          <AppCardContent className="grid gap-2">
            <Label htmlFor="server-address">{t("server.addressLabel")}</Label>
            <Input
              autoComplete="off"
              id="server-address"
              onChange={(event) => onAddressChange(event.target.value)}
              onKeyDown={(event) => {
                if (event.key === "Enter") {
                  continueIfReady();
                }
              }}
              placeholder={t("server.addressPlaceholder")}
              readOnly={isResolving}
              value={address}
            />
            <p className="text-sm text-muted-foreground">{t("server.help")}</p>
            <div className="mt-3 grid gap-2 border-t-2 border-[var(--bevel-line)] pt-4">
              <SetupCodeInput
                label={t("server.codeLabel")}
                onChange={onSetupCodeChange}
                onEnter={continueIfReady}
                readOnly={isResolving}
                value={setupCode}
              />
              <p className="text-sm text-muted-foreground">
                {t("server.codeHelp")}
              </p>
            </div>
          </AppCardContent>
        </AppCard>

        {savedServers.length > 0 ? (
          <AppCard>
            <AppCardHeader>
              <AppCardTitle className="flex items-center gap-2 text-sm">
                <ServerIcon className="size-4" />
                {t("server.savedTitle")}
              </AppCardTitle>
            </AppCardHeader>
            <AppCardContent className="grid gap-2">
              {savedServers.map((server) => (
                <button
                  className="mc-inset grid grid-cols-[1fr_auto] items-center gap-3 bg-[var(--slot)] p-3 text-left text-sm"
                  disabled={isResolving}
                  key={server.id}
                  onClick={() => onSelectSavedServer(server)}
                  type="button"
                >
                  <span>
                    <span className="block font-medium">
                      {server.displayName}
                    </span>
                    <span className="mt-1 block text-muted-foreground">
                      {server.address}
                    </span>
                  </span>
                  <RefreshCwIcon className="size-4 text-muted-foreground" />
                </button>
              ))}
            </AppCardContent>
          </AppCard>
        ) : null}
      </div>
    </ScreenShell>
  );
}
