import { useCallback, useEffect, useMemo, useState } from "react";
import { useTranslation } from "react-i18next";

import { fallbackDetections } from "@/config/setup-options";
import {
  checkManualInstallation,
  detectLaunchers,
  exportDiagnostics,
  getInstallPlan,
  listSavedServers,
  redeemSetupAttestation,
  resolveServerManifest,
  selectManualProfile,
  startInstall,
  validateInstallation,
} from "@/lib/tauri";
import type {
  DiagnosticBundle,
  InstallPlan,
  InstallProgress,
  LauncherDetection,
  LauncherKind,
  ManualCheck,
  PerformanceProfileId,
  ResolvedServerManifest,
  SavedServerEntry,
  ValidationCheck,
  ValidationResult,
  WizardStepId,
} from "@/lib/types";

function errorMessage(error: unknown) {
  return error instanceof Error ? error.message : String(error);
}

export function useSetupWizard() {
  const { t } = useTranslation();
  const [step, setStep] = useState<WizardStepId>("server");
  const [savedServers, setSavedServers] = useState<SavedServerEntry[]>([]);
  const [serverAddress, setServerAddress] = useState("");
  const [setupCode, setSetupCode] = useState("");
  const [resolvedServer, setResolvedServer] =
    useState<ResolvedServerManifest | null>(null);
  const [resolveError, setResolveError] = useState<string | null>(null);
  const [isResolvingServer, setIsResolvingServer] = useState(false);
  const [detections, setDetections] =
    useState<LauncherDetection[]>(fallbackDetections);
  const [launcher, setLauncher] = useState<LauncherKind>("official");
  const [launcherError, setLauncherError] = useState<string | null>(null);
  const [profile, setProfile] = useState<PerformanceProfileId>("");
  const [plan, setPlan] = useState<InstallPlan | null>(null);
  const [planError, setPlanError] = useState<string | null>(null);
  const [isBuildingPlan, setIsBuildingPlan] = useState(false);
  const [installProgress, setInstallProgress] =
    useState<InstallProgress | null>(null);
  const [isInstalling, setIsInstalling] = useState(false);
  const [isValidating, setIsValidating] = useState(false);
  const [validationResult, setValidationResult] =
    useState<ValidationResult | null>(null);
  const [diagnostics, setDiagnostics] = useState<DiagnosticBundle | null>(null);

  const [manualResult, setManualResult] = useState<
    (ManualCheck & { receipt?: ValidationCheck }) | null
  >(null);
  const selected = resolvedServer?.documents.find((doc) =>
    doc.manifest.profiles.some((item) => item.id === profile),
  );

  const installRequest = useMemo(
    () => ({
      serverId: resolvedServer?.server.id ?? "",
      manifestFingerprint: selected?.manifestFingerprint ?? "",
      launcher,
      profile,
    }),
    [launcher, profile, resolvedServer, selected],
  );

  const refreshSavedServers = useCallback(async () => {
    try {
      setSavedServers(await listSavedServers());
    } catch (error) {
      setResolveError(errorMessage(error));
    }
  }, []);

  const refreshDetections = useCallback(async () => {
    setLauncherError(null);
    try {
      const nextDetections = await detectLaunchers();
      setDetections(nextDetections);
      setLauncher((current) => {
        const keepsCurrent = nextDetections.some(
          (item) =>
            item.kind === current &&
            item.setupSupported &&
            item.status !== "not_found",
        );
        if (keepsCurrent) {
          return current;
        }

        const detected = nextDetections.find(
          (item) => item.setupSupported && item.status === "detected",
        );
        const selectable = nextDetections.find(
          (item) => item.setupSupported && item.status !== "not_found",
        );
        return detected?.kind ?? selectable?.kind ?? current;
      });
    } catch (error) {
      setLauncherError(errorMessage(error));
      setDetections(fallbackDetections);
    }
  }, []);

  useEffect(() => {
    void refreshSavedServers();
  }, [refreshSavedServers]);

  useEffect(() => {
    if (step === "launcher") {
      void refreshDetections();
    }
  }, [refreshDetections, step]);

  function clearWork() {
    setManualResult(null);
    setPlan(null);
    setPlanError(null);
    setInstallProgress(null);
    setValidationResult(null);
    setDiagnostics(null);
  }

  function changeAddress(address: string) {
    setServerAddress(address);
    setResolveError(null);
    if (resolvedServer && address.trim() !== resolvedServer.server.address) {
      setResolvedServer(null);
      setProfile("");
      clearWork();
    }
  }

  function changeSetupCode(code: string) {
    setSetupCode(code.toUpperCase());
  }

  async function resolveServer(address = serverAddress) {
    setIsResolvingServer(true);
    setResolveError(null);
    setResolvedServer(null);
    setProfile("");
    clearWork();

    try {
      const nextResolvedServer = await resolveServerManifest({ address });
      setResolvedServer(nextResolvedServer);
      setServerAddress(nextResolvedServer.server.address);
      setLauncher(nextResolvedServer.server.selectedLauncher);
      setProfile(nextResolvedServer.server.selectedProfile);
      await refreshSavedServers();
    } catch (error) {
      setResolveError(errorMessage(error));
    } finally {
      setIsResolvingServer(false);
    }
  }

  async function buildPlan() {
    if (!selected || !profile) {
      setPlanError(t("profile.missingSelection"));
      return;
    }

    clearWork();
    setIsBuildingPlan(true);
    try {
      if (launcher === "manual") {
        await selectManualProfile(installRequest);
        setStep("manual");
        return;
      }
      const nextPlan = await getInstallPlan(installRequest);
      setPlan(nextPlan);
      setStep("install");
    } catch (error) {
      setPlanError(errorMessage(error));
    } finally {
      setIsBuildingPlan(false);
    }
  }

  async function runInstall() {
    if (!plan || isInstalling) {
      return;
    }

    setIsInstalling(true);
    setInstallProgress(null);
    setValidationResult(null);
    try {
      const progress = await startInstall(installRequest);
      setInstallProgress(progress);
      setPlan(progress.plan);
    } catch (error) {
      setInstallProgress({
        phase: "failed",
        percent: 0,
        plan,
        log: [t("install.failedLog", { message: errorMessage(error) })],
      });
    } finally {
      setIsInstalling(false);
    }
  }

  async function checkIn(gameDir?: string): Promise<ValidationCheck> {
    const check = {
      id: "setup_attestation",
      label: t("diagnostics.checks.setup_attestation.label"),
    };
    try {
      await redeemSetupAttestation({
        ...installRequest,
        challenge: setupCode,
        gameDir,
      });
      return {
        ...check,
        status: "pass",
        detail: t("diagnostics.checks.setup_attestation.detail", {
          server: selected?.manifest.displayName,
        }),
      };
    } catch (error) {
      const problem = error as { code?: string; message?: string } | null;
      const detail =
        problem?.code === "challenge_expired"
          ? t("diagnostics.checks.setup_attestation.expired")
          : t("diagnostics.checks.setup_attestation.failed", {
              message: problem?.message ?? errorMessage(error),
            });
      return { ...check, status: "fail", detail };
    }
  }

  async function runManualCheck(gameDir: string) {
    if (isValidating || !gameDir.trim() || launcher !== "manual") return;
    setIsValidating(true);
    clearWork();
    try {
      const result = await checkManualInstallation(installRequest, gameDir);
      const receipt =
        result.mismatched.length === 0 && setupCode.trim()
          ? await checkIn(gameDir)
          : undefined;
      setManualResult({ ...result, receipt });
    } catch (error) {
      setPlanError(errorMessage(error));
    } finally {
      setIsValidating(false);
    }
  }

  async function runValidation() {
    if (installProgress?.phase !== "complete" || isValidating) {
      return;
    }

    setIsValidating(true);
    try {
      const result = await validateInstallation(installRequest);
      if (result.overall === "pass" && setupCode.trim()) {
        const receipt = await checkIn();
        setValidationResult({
          overall: receipt.status,
          checks: [...result.checks, receipt],
        });
      } else {
        setValidationResult(result);
      }
    } catch (error) {
      setValidationResult({
        overall: "fail",
        checks: [
          {
            id: "local_setup",
            label: t("diagnostics.checks.local_setup.label"),
            detail: t("diagnostics.checks.local_setup.detail", {
              message: errorMessage(error),
            }),
            status: "fail",
          },
        ],
      });
    } finally {
      setIsValidating(false);
      setStep("validate");
    }
  }

  async function exportSetupDiagnostics() {
    try {
      setDiagnostics(await exportDiagnostics());
    } catch (error) {
      setDiagnostics({
        path: "",
        summary: t("done.reportFailed", { message: errorMessage(error) }),
      });
    }
  }

  function restart() {
    setStep("server");
    setServerAddress("");
    setSetupCode("");
    setResolvedServer(null);
    setProfile("");
    setResolveError(null);
    clearWork();
    void refreshSavedServers();
  }

  return {
    buildPlan,
    changeAddress,
    changeSetupCode,
    detections,
    diagnostics,
    exportSetupDiagnostics,
    installProgress,
    isBuildingPlan,
    isInstalling,
    isResolvingServer,
    isValidating,
    launcher,
    launcherError,
    manualResult,
    runManualCheck,
    manifest: selected?.manifest,
    clearWork,
    plan,
    planError,
    profile,
    refreshDetections,
    resolveError,
    resolveServer,
    resolvedServer,
    restart,
    runInstall,
    runValidation,
    savedServers,
    serverAddress,
    setupCode,
    setLauncher,
    setProfile,
    setStep,
    step,
    validationResult,
  };
}
