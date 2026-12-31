import { useTranslation } from "react-i18next";

import { AppTooltipProvider } from "@/components/app/app-tooltip";
import { AppUpdater } from "@/components/app/app-updater";
import { Stepper, StepperStep } from "@/components/app/stepper";
import { manualSteps, wizardSteps } from "@/config/setup-options";
import { useAppUpdater } from "@/hooks/use-app-updater";
import { useSetupWizard } from "@/hooks/use-setup-wizard";
import "@/i18n";
import { DoneScreen } from "@/screens/done-screen";
import { InstallScreen } from "@/screens/install-screen";
import { LauncherScreen } from "@/screens/launcher-screen";
import { ManualScreen } from "@/screens/manual-screen";
import { ProfileScreen } from "@/screens/profile-screen";
import { ServerScreen } from "@/screens/server-screen";

export default function App() {
  const { t } = useTranslation();
  const wizard = useSetupWizard();
  const updater = useAppUpdater();
  const manual = wizard.launcher === "manual";
  const steps = manual ? manualSteps : wizardSteps;
  const currentStepIndex = steps.findIndex((item) => item.id === wizard.step);
  const setupIsMutating = wizard.isInstalling || wizard.isValidating;

  return (
    <AppTooltipProvider>
      <div className="min-h-screen">
        <main className="mx-auto flex min-h-screen w-full max-w-7xl flex-col gap-8 px-4 py-6 sm:px-6 lg:px-8">
          <AppUpdater controller={updater} updateBlocked={setupIsMutating} />
          <header className="border-b-2 border-b-[var(--bevel-line)] pb-6">
            <Stepper aria-label={t("steps.ariaLabel")}>
              {steps.map((item, index) => (
                <StepperStep
                  disabled={
                    index > currentStepIndex ||
                    setupIsMutating ||
                    wizard.isBuildingPlan
                  }
                  key={item.id}
                  label={t(item.labelKey)}
                  number={index + 1}
                  onClick={() => {
                    if (index <= currentStepIndex) {
                      wizard.setStep(item.id);
                    }
                  }}
                  state={
                    index < currentStepIndex
                      ? "complete"
                      : index === currentStepIndex
                        ? "current"
                        : "upcoming"
                  }
                />
              ))}
            </Stepper>
          </header>

          {wizard.step === "server" ? (
            <ServerScreen
              address={wizard.serverAddress}
              error={wizard.resolveError}
              isResolving={wizard.isResolvingServer}
              onAddressChange={wizard.changeAddress}
              onSetupCodeChange={wizard.changeSetupCode}
              onContinue={() => void wizard.resolveServer()}
              onSelectSavedServer={(server) => {
                void wizard.resolveServer(server.address);
              }}
              savedServers={wizard.savedServers}
              setupCode={wizard.setupCode}
            />
          ) : null}
          {wizard.step === "launcher" ? (
            <LauncherScreen
              detections={wizard.detections}
              error={wizard.launcherError}
              launcher={wizard.launcher}
              onContinue={() => wizard.setStep("profile")}
              onRefresh={wizard.refreshDetections}
              onSelect={wizard.setLauncher}
            />
          ) : null}
          {wizard.step === "profile" ? (
            <ProfileScreen
              error={wizard.planError}
              isBuilding={wizard.isBuildingPlan}
              onContinue={wizard.buildPlan}
              onProfileChange={wizard.setProfile}
              profile={wizard.profile}
              profiles={
                wizard.resolvedServer?.documents.flatMap(
                  (doc) => doc.manifest.profiles,
                ) ?? []
              }
              manual={manual}
              server={wizard.manifest}
            />
          ) : null}
          {wizard.step === "manual" && wizard.manifest ? (
            <ManualScreen
              manifest={wizard.manifest}
              busy={wizard.isValidating || updater.isUpdating}
              error={wizard.planError}
              result={wizard.manualResult}
              codeResult={wizard.codeResult}
              isSendingCode={wizard.isValidating}
              offersCode={wizard.offersCode}
              setupCode={wizard.setupCode}
              onCheck={wizard.runManualCheck}
              onChange={wizard.clearWork}
              onRestart={wizard.restart}
              onSendCode={(folder) => void wizard.sendCode(folder)}
              onSetupCodeChange={wizard.changeSetupCode}
            />
          ) : null}
          {wizard.step === "install" ? (
            <InstallScreen
              error={wizard.installError}
              isAppUpdating={updater.isUpdating}
              isInstalled={wizard.isInstalled}
              isInstalling={wizard.isInstalling}
              isUpToDate={wizard.isUpToDate}
              onInstall={wizard.runInstall}
              plan={wizard.plan}
              sendsCode={wizard.setupCode.trim() !== ""}
            />
          ) : null}
          {wizard.step === "done" && wizard.plan && wizard.validationResult ? (
            <DoneScreen
              codeResult={wizard.codeResult}
              isAppUpdating={updater.isUpdating}
              isSendingCode={wizard.isValidating}
              offersCode={wizard.offersCode}
              onBackToSteps={() => wizard.setStep("install")}
              onExportReport={() => void wizard.exportReport()}
              onRestart={wizard.restart}
              onSendCode={() => void wizard.sendCode()}
              onSetupCodeChange={wizard.changeSetupCode}
              plan={wizard.plan}
              report={wizard.report}
              result={wizard.validationResult}
              setupCode={wizard.setupCode}
            />
          ) : null}
        </main>
      </div>
    </AppTooltipProvider>
  );
}
