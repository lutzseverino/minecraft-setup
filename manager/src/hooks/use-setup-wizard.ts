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

const isInvitationCode = (code: string) =>
  code.replace(/[\s-]/g, "").length === 20;

type Report = Readonly<{ failed: boolean; detail: string }>;

function mostRecentlyUsed(servers: SavedServerEntry[]) {
  return servers.reduce<SavedServerEntry | undefined>(
    (latest, server) =>
      latest && latest.lastCheckedAt >= server.lastCheckedAt ? latest : server,
    undefined,
  );
}

// A server that was never set up is saved with a default, not with a choice.
function savedLauncher(server: SavedServerEntry) {
  return server.installedManifestVersion !== null ||
    server.selectedLauncher === "manual"
    ? server.selectedLauncher
    : null;
}

// SKlauncher shares the folder of the official launcher, so finding both says
// nothing about which one the player uses. Only a single find selects itself.
function selectedLauncher(
  detections: LauncherDetection[],
  chosen: LauncherKind | null,
) {
  const status = (kind: LauncherKind) =>
    detections.find((item) => item.kind === kind)?.status;
  if (chosen && status(chosen) !== "not_found") {
    return chosen;
  }

  const launchers = detections.filter((item) => item.kind !== "manual");
  const found = launchers.filter((item) => item.status === "detected");
  if (found.length === 1) {
    return found[0].kind;
  }
  return launchers.every((item) => item.status === "not_found")
    ? "manual"
    : null;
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
  const [chosenLauncher, setChosenLauncher] = useState<LauncherKind | null>(
    null,
  );
  const launcher = selectedLauncher(detections, chosenLauncher);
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
  // Someone new to a server may finish without having sent their code.
  const [awaitsCode, setAwaitsCode] = useState(false);
  const [report, setReport] = useState<Report | null>(null);

  const [manualResult, setManualResult] = useState<ManualCheck | null>(null);
  const selected = resolvedServer?.documents.find((doc) =>
    doc.manifest.profiles.some((item) => item.id === profile),
  );

  const installRequest = useMemo(
    (): InstallPlanRequest | null =>
      resolvedServer && selected && launcher
        ? {
            serverId: resolvedServer.server.id,
            manifestFingerprint: selected.manifestFingerprint,
            launcher,
            profile,
          }
        : null,
    [launcher, profile, resolvedServer, selected],
  );

  // An up-to-date plan only checks if the launcher and profile are the same.
  const saved = savedServers.find((item) => item.id === plan?.serverId);
  const isUpToDate =
    plan?.updateStatus === "up_to_date" &&
    plan.launcher === saved?.selectedLauncher &&
    plan.profile === saved.selectedProfile;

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
      setDetections(await detectLaunchers());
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

  function launcherProblem(error: unknown, context?: string) {
    return problemText(
      error,
      t,
      launcher ? t(launcherOptions[launcher].labelKey) : undefined,
      context,
    );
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
      setChosenLauncher(savedLauncher(server));
      setProfile(server.selectedProfile);
      setAwaitsCode(server.installedManifestVersion === null);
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
    if (!installRequest) {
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
    if (!plan || !installRequest || isInstalling) {
      return;
    }

    clearSetupResult();
    setIsInstalling(true);
    try {
      const progress = await startInstall(installRequest);
      setPlan(progress.plan);
      setIsInstalled(true);
      await refreshSavedServers();
      const result = await checkSetup(installRequest);
      setValidationResult(result);
      if (result.overall === "pass" && setupCode.trim()) {
        setCodeResult(await checkIn(installRequest));
      }
      setStep("done");
    } catch (error) {
      setInstallError(launcherProblem(error));
    } finally {
      setIsInstalling(false);
    }
  }

  async function checkSetup(
    request: InstallPlanRequest,
  ): Promise<ValidationResult> {
    try {
      return await validateInstallation(request);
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

  async function checkIn(
    request: InstallPlanRequest,
    gameDir?: string,
  ): Promise<SetupCodeResult> {
    const isInvitation = isInvitationCode(setupCode);
    try {
      await redeemSetupAttestation({
        ...request,
        challenge: setupCode,
        gameDir,
      });
      // The server has what it needs, so running setup again must not send it.
      setSetupCode("");
      setAwaitsCode(false);
      return {
        accepted: true,
        message: t("code.accepted", {
          server: selected?.manifest.displayName,
        }),
        next: isInvitation ? t("code.typeAgain") : undefined,
      };
    } catch (error) {
      return {
        accepted: false,
        message: launcherProblem(
          error,
          isInvitation ? "invitation" : undefined,
        ),
      };
    }
  }

  async function sendCode(gameDir?: string) {
    if (!installRequest || isValidating || !setupCode.trim()) {
      return;
    }

    setIsValidating(true);
    setCodeResult(await checkIn(installRequest, gameDir));
    setIsValidating(false);
  }

  async function runManualCheck(gameDir: string) {
    if (
      isValidating ||
      !gameDir.trim() ||
      installRequest?.launcher !== "manual"
    )
      return;
    setIsValidating(true);
    clearWork();
    try {
      const result = await checkManualInstallation(installRequest, gameDir);
      if (result.mismatched.length === 0 && setupCode.trim()) {
        setCodeResult(await checkIn(installRequest, gameDir));
      }
      setManualResult(result);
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
    isUpToDate,
    isValidating,
    launcher,
    launcherError,
    manualResult,
    offersCode: awaitsCode && !codeResult,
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
    setLauncher: setChosenLauncher,
    setProfile,
    setStep,
    step,
    validationResult,
  };
}
