import {
  ArrowLeftIcon,
  ClipboardCheckIcon,
  FileDownIcon,
  KeyRoundIcon,
  PlayIcon,
  RotateCcwIcon,
} from "lucide-react";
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
import { launcherOptions } from "@/config/setup-options";
import type {
  InstallPlan,
  SetupCodeResult,
  ValidationCheck,
  ValidationResult,
} from "@/lib/types";

type DoneScreenProps = Readonly<{
  codeResult: SetupCodeResult | null;
  isAppUpdating: boolean;
  isSendingCode: boolean;
  onBackToSteps: () => void;
  onExportReport: () => void;
  onRestart: () => void;
  onSendCode: () => void;
  onSetupCodeChange: (code: string) => void;
  plan: InstallPlan;
  report: Readonly<{ failed: boolean; detail: string }> | null;
  result: ValidationResult;
  setupCode: string;
}>;

const checkTone = {
  pass: "success",
  warning: "warning",
  fail: "error",
} as const;

export function DoneScreen({
  codeResult,
  isAppUpdating,
  isSendingCode,
  onBackToSteps,
  onExportReport,
  onRestart,
  onSendCode,
  onSetupCodeChange,
  plan,
  report,
  result,
  setupCode,
}: DoneScreenProps) {
  const { t } = useTranslation();
  const isReady = result.overall !== "fail";
  const codeFailed = codeResult?.accepted === false;
  const canSendCode =
    !isAppUpdating && !isSendingCode && setupCode.trim() !== "";
  // A problem must not hide below the checks that passed.
  const checks = [...result.checks].sort(
    (a, b) => Number(b.status === "fail") - Number(a.status === "fail"),
  );

  function title() {
    if (!isReady) {
      return t("done.notReady");
    }
    if (codeResult) {
      return t(codeFailed ? "code.rejected" : "code.acceptedTitle");
    }
    return t("done.ready");
  }

  function lead() {
    if (!isReady) {
      const repair = t("done.notReadyLead");
      return setupCode.trim() ? `${repair} ${t("done.codeNotSent")}` : repair;
    }
    if (codeFailed) {
      return t("done.onlyCodeLead");
    }
    return codeResult
      ? `${t("done.ready")} ${t("done.readyLead")}`
      : t("done.readyLead");
  }

  return (
    <ScreenShell
      actions={
        <>
          {isReady ? null : (
            <AppButton onClick={onBackToSteps}>
              <ArrowLeftIcon data-icon="inline-start" />
              {t("done.backToSteps")}
            </AppButton>
          )}
          <AppButton onClick={onExportReport} variant="outline">
            <FileDownIcon data-icon="inline-start" />
            {t("done.export")}
          </AppButton>
          <AppButton
            disabled={isSendingCode}
            onClick={onRestart}
            variant="secondary"
          >
            <RotateCcwIcon data-icon="inline-start" />
            {t("done.startOver")}
          </AppButton>
        </>
      }
      eyebrow={t("done.eyebrow")}
      lead={lead()}
      notice={
        report ? (
          <StatusRow
            detail={report.detail}
            label={t(report.failed ? "done.reportFailed" : "done.reportSaved")}
            tone={report.failed ? "error" : "success"}
          />
        ) : null
      }
      title={title()}
    >
      <div className="grid gap-4">
        {isReady && codeFailed ? (
          <AppCard>
            <AppCardHeader>
              <AppCardTitle className="flex items-center gap-2 text-sm">
                <KeyRoundIcon className="size-4" />
                {t("code.retryTitle")}
              </AppCardTitle>
            </AppCardHeader>
            <AppCardContent className="grid gap-3">
              <div aria-live="assertive">
                {isSendingCode ? null : (
                  <StatusRow label={codeResult.message} tone="error" />
                )}
              </div>
              <SetupCodeInput
                label={t("code.label")}
                onChange={onSetupCodeChange}
                onEnter={() => {
                  if (canSendCode) {
                    onSendCode();
                  }
                }}
                readOnly={isSendingCode}
                value={setupCode}
              />
              <AppButton
                className="justify-self-start"
                disabled={!canSendCode}
                onClick={onSendCode}
              >
                {t(isSendingCode ? "code.sending" : "code.send")}
              </AppButton>
            </AppCardContent>
          </AppCard>
        ) : null}
        {isReady && !codeFailed ? (
          <AppCard>
            <AppCardHeader>
              <AppCardTitle className="flex items-center gap-2 text-sm">
                <PlayIcon className="size-4" />
                {t("done.nextTitle")}
              </AppCardTitle>
            </AppCardHeader>
            <AppCardContent className="grid gap-2 text-base leading-7">
              <p>{nextStep()}</p>
              <p className="text-muted-foreground">{t("done.reopen")}</p>
            </AppCardContent>
          </AppCard>
        ) : null}
        <AppCard>
          <AppCardHeader>
            <AppCardTitle className="flex items-center gap-2 text-sm">
              <ClipboardCheckIcon className="size-4" />
              {t("done.checksTitle")}
            </AppCardTitle>
          </AppCardHeader>
          <AppCardContent className="grid gap-2">
            {checks.map((check) => (
              <StatusRow
                detail={checkDetail(check)}
                key={check.id}
                label={t(`checks.${check.id}.label`, {
                  defaultValue: check.label,
                })}
                tone={checkTone[check.status]}
              />
            ))}
          </AppCardContent>
        </AppCard>
      </div>
    </ScreenShell>
  );

  function nextStep() {
    const entry = plan.actions.find(
      (action) => action.kind === "write_server_entry",
    );

    return t(entry ? "done.next" : "done.nextWithoutEntry", {
      launcher: t(launcherOptions[plan.launcher].labelKey),
      profile: plan.launcherProfileName,
      server: entry ? entry.subject : plan.serverAddress,
    });
  }

  function checkDetail(check: ValidationCheck) {
    // Failed checks carry backend text; the hook already translated its own.
    if (check.status === "fail") {
      return check.id === "local_setup"
        ? check.detail
        : t("errors.check", { message: check.detail });
    }

    return t(`checks.${check.id}.detail`, { defaultValue: check.detail });
  }
}
