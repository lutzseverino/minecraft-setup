import { useCallback, useEffect, useMemo, useState } from "react";
import { useTranslation } from "react-i18next";

import { fallbackDetections, launcherOptions } from "@/config/setup-options";
import { problemText } from "@/lib/problem";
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
  InstallPlan,
  InstallPlanRequest,
  LauncherDetection,
  LauncherKind,
  ManualCheck,
  PerformanceProfileId,
  ResolvedServerManifest,
  SavedServerEntry,
  SetupCodeResult,
  ValidationResult,
  WizardStepId,
} from "@/lib/types";

type Report = Readonly<{ failed: boolean; detail: string }>;

function mostRecentlyUsed(servers: SavedServerEntry[]) {
  return servers.reduce<SavedServerEntry | undefined>(
    (latest, server) =>
      latest && latest.lastCheckedAt >= server.lastCheckedAt ? latest : server,
    undefined,
  );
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
  const [installError, setInstallError] = useState<string | null>(null);
  const [isInstalled, setIsInstalled] = useState(false);
  const [isInstalling, setIsInstalling] = useState(false);
  const [isValidating, setIsValidating] = useState(false);
  const [validationResult, setValidationResult] =
    useState<ValidationResult | null>(null);
  const [codeResult, setCodeResult] = useState<SetupCodeResult | null>(null);
  const [report, setReport] = useState<Report | null>(null);

  const [manualResult, setManualResult] = useState<
    (ManualCheck & { receipt?: SetupCodeResult }) | null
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
      const servers = await listSavedServers();
      setSavedServers(servers);
      // Never replace what the player is typing.
      setServerAddress(
        (current) => current || (mostRecentlyUsed(servers)?.address ?? ""),
      );
    } catch (error) {
      setResolveError(problemText(error, t));
    }
  }, [t]);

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
      setLauncherError(problemText(error, t));
      setDetections(fallbackDetections);
    }
  }, [t]);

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
    clearSetupResult();
  }

  function clearSetupResult() {
    setInstallError(null);
    setIsInstalled(false);
    setValidationResult(null);
    setCodeResult(null);
    setReport(null);
  }

  function launcherProblem(error: unknown) {
    return problemText(error, t, t(launcherOptions[launcher].labelKey));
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
      const { documents, server } = nextResolvedServer;
      setResolvedServer(nextResolvedServer);
      setServerAddress(server.address);
      setLauncher(server.selectedLauncher);
      setProfile(server.selectedProfile);
      await refreshSavedServers();

      const document = documents.find((doc) =>
        doc.manifest.profiles.some(
          (item) => item.id === server.selectedProfile,
        ),
      );
      const wasInstalled =
        server.installedManifestVersion !== null &&
        server.selectedLauncher !== "manual";
      if (!wasInstalled || !document) {
        setStep("launcher");
        return;
      }
      await openSteps({
        serverId: server.id,
        manifestFingerprint: document.manifestFingerprint,
        launcher: server.selectedLauncher,
        profile: server.selectedProfile,
      });
    } catch (error) {
      setResolveError(problemText(error, t));
    } finally {
      setIsResolvingServer(false);
    }
  }

  async function openSteps(request: InstallPlanRequest) {
    setPlan(await getInstallPlan(request));
    setStep("install");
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
      await openSteps(installRequest);
    } catch (error) {
      setPlanError(launcherProblem(error));
    } finally {
      setIsBuildingPlan(false);
    }
  }

  // One press sets up, checks the result and sends the code, if there is one.
  async function runInstall() {
    if (!plan || isInstalling) {
      return;
    }

    clearSetupResult();
    setIsInstalling(true);
    try {
      const progress = await startInstall(installRequest);
      setPlan(progress.plan);
      setIsInstalled(true);
      const result = await checkSetup();
      setValidationResult(result);
      if (result.overall === "pass" && setupCode.trim()) {
        setCodeResult(await checkIn());
      }
      setStep("done");
    } catch (error) {
      setInstallError(launcherProblem(error));
    } finally {
      setIsInstalling(false);
    }
  }

  async function checkSetup(): Promise<ValidationResult> {
    try {
      return await validateInstallation(installRequest);
    } catch (error) {
      return {
        overall: "fail",
        checks: [
          {
            id: "local_setup",
            label: t("checks.local_setup.label"),
            detail: launcherProblem(error),
            status: "fail",
          },
        ],
      };
    }
  }

  async function checkIn(gameDir?: string): Promise<SetupCodeResult> {
    try {
      await redeemSetupAttestation({
        ...installRequest,
        challenge: setupCode,
        gameDir,
      });
      // A code works once, so running setup again must not send it again.
      setSetupCode("");
      return {
        accepted: true,
        message: t("code.accepted", {
          server: selected?.manifest.displayName,
        }),
      };
    } catch (error) {
      return { accepted: false, message: launcherProblem(error) };
    }
  }

  async function sendCode() {
    if (isValidating || !setupCode.trim()) {
      return;
    }

    setIsValidating(true);
    setCodeResult(await checkIn());
    setIsValidating(false);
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
      setPlanError(launcherProblem(error));
    } finally {
      setIsValidating(false);
    }
  }

  async function exportReport() {
    try {
      const { path } = await exportDiagnostics();
      setReport({ failed: false, detail: path });
    } catch (error) {
      setReport({ failed: true, detail: problemText(error, t) });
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
    codeResult,
    detections,
    exportReport,
    installError,
    isBuildingPlan,
    isInstalled,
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
    report,
    resolveError,
    resolveServer,
    resolvedServer,
    restart,
    runInstall,
    savedServers,
    sendCode,
    serverAddress,
    setupCode,
    setLauncher,
    setProfile,
    setStep,
    step,
    validationResult,
  };
}
