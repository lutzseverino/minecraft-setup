import type { TFunction } from "i18next";
import { HammerIcon, PlayIcon } from "lucide-react";
import { useTranslation } from "react-i18next";

import { AppButton } from "@/components/app/app-button";
import {
  AppCard,
  AppCardContent,
  AppCardHeader,
  AppCardTitle,
} from "@/components/app/app-card";
import { ScreenShell } from "@/components/app/screen-shell";
import { StatusRow } from "@/components/app/status-row";
import { launcherOptions } from "@/config/setup-options";
import type {
  InstallPlan,
  ServerUpdateStatus,
  SetupActionPreview,
} from "@/lib/types";

type InstallScreenProps = Readonly<{
  error: string | null;
  isAppUpdating: boolean;
  isInstalled: boolean;
  isInstalling: boolean;
  isUpToDate: boolean;
  onInstall: () => void;
  plan: InstallPlan | null;
  sendsCode: boolean;
}>;

export function InstallScreen({
  error,
  isAppUpdating,
  isInstalled,
  isInstalling,
  isUpToDate,
  onInstall,
  plan,
  sendsCode,
}: InstallScreenProps) {
  const { t } = useTranslation();
  const unsupportedActions =
    plan?.actions.filter((action) => action.status === "not_implemented") ?? [];
  const lead = t(isUpToDate ? "install.upToDateLead" : "install.lead");

  function buttonText() {
    if (isUpToDate) {
      return t(isInstalling ? "install.checking" : "common.continue");
    }
    return t(isInstalling ? "install.running" : "install.run");
  }

  return (
    <ScreenShell
      actions={
        <AppButton
          disabled={
            !plan ||
            unsupportedActions.length > 0 ||
            isInstalling ||
            isAppUpdating
          }
          onClick={onInstall}
        >
          <PlayIcon data-icon="inline-start" />
          {buttonText()}
        </AppButton>
      }
      eyebrow={t("install.eyebrow")}
      lead={sendsCode ? `${lead} ${t("install.sendsCode")}` : lead}
      notice={
        error ? (
          <StatusRow
            detail={error}
            label={t("install.errorLabel")}
            tone="error"
          />
        ) : null
      }
      title={t(isUpToDate ? "install.upToDateTitle" : "install.title")}
    >
      <div className="grid gap-4">
        {plan ? (
          <StatusRow
            detail={t("install.choice", {
              launcher: t(launcherOptions[plan.launcher].labelKey),
              profile: plan.profileLabel,
            })}
            label={plan.serverName}
            meta={t(statusKey(plan.updateStatus, isUpToDate))}
            tone="info"
          />
        ) : null}
        {unsupportedActions.length > 0 ? (
          <StatusRow
            detail={t("install.unsupported.detail")}
            label={t("install.unsupported.label")}
            tone="warning"
          />
        ) : null}
        <AppCard>
          <AppCardHeader>
            <AppCardTitle className="flex items-center gap-2 text-sm">
              <HammerIcon className="size-4" />
              {t("install.cardTitle")}
            </AppCardTitle>
          </AppCardHeader>
          <AppCardContent className="grid gap-2">
            {plan?.actions.map((action) => (
              <StatusRow
                detail={actionDetail(action, plan, t)}
                key={action.id}
                label={actionLabel(action, t)}
                meta={t(actionMetaKey(action))}
                tone={actionTone(action, isInstalled)}
              />
            ))}
          </AppCardContent>
        </AppCard>
      </div>
    </ScreenShell>
  );
}

function statusKey(status: ServerUpdateStatus, isUpToDate: boolean) {
  if (status === "new_setup") {
    return "server.status.newSetup";
  }

  // The same setup still changes files for another launcher or profile.
  return isUpToDate
    ? "server.status.upToDate"
    : "server.status.updateAvailable";
}

function actionTone(action: SetupActionPreview, hasRun: boolean) {
  if (action.status === "not_implemented") {
    return "warning";
  }

  return hasRun ? "success" : "idle";
}

function actionMetaKey(action: SetupActionPreview) {
  if (action.status === "not_implemented" && action.intent === "verify") {
    return "install.actionStatus.notImplemented";
  }

  if (action.intent === "verify") {
    return "install.actionStatus.verify";
  }

  if (action.intent === "update") {
    return "install.actionStatus.update";
  }

  if (action.intent === "remove") {
    return "install.actionStatus.remove";
  }

  return "install.actionStatus.add";
}

function actionLabel(action: SetupActionPreview, t: TFunction) {
  return t(`install.actions.${action.kind}.label`, {
    subject: action.subject,
  });
}

function actionDetail(
  action: SetupActionPreview,
  plan: InstallPlan,
  t: TFunction,
) {
  const detail = t(`install.actions.${action.kind}.detail`, {
    subject: action.subject,
    target: action.target ? t(`install.targets.${action.target}`) : undefined,
  });
  const resource = plan.resources.find((item) => item.id === action.resourceId);

  if (action.kind !== "sync_resource" || !resource) {
    return detail;
  }

  if (resource.source.kind === "modrinth") {
    return `${detail} ${t("install.resourceSource.modrinth", {
      project: resource.source.project,
      version: resource.source.version,
    })}`;
  }

  return `${detail} ${t("install.resourceSource.direct", {
    hash: hashLabel(resource.hashes),
    host: new URL(resource.source.url).host,
  })}`;
}

function hashLabel(hashes: InstallPlan["resources"][number]["hashes"]) {
  const hash = hashes.sha512 ?? hashes.sha256;
  const algorithm = hashes.sha512 ? "SHA-512" : "SHA-256";

  return hash ? `${algorithm} ${hash.slice(0, 12)}...` : algorithm;
}
