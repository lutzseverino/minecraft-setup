import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from "@testing-library/react";
import i18next from "i18next";
import { afterEach, beforeEach, expect, it, vi } from "vitest";

import App from "@/App";
import * as tauri from "@/lib/tauri";
import type {
  LauncherDetection,
  LauncherKind,
  SavedServerEntry,
} from "@/lib/types";

const fresh = await tauri.resolveServerManifest({
  address: "play.example.com",
});
const installed: SavedServerEntry = {
  ...fresh.server,
  installedManifestVersion: "demo.0",
  lastCheckedAt: "2026-12-30T10:00:00Z",
  lastInstalledAt: "2026-12-30T10:00:00Z",
  selectedLauncher: "sklauncher",
};

beforeEach(async () => {
  await i18next.changeLanguage("es");
});

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

const button = (name: string) => screen.getByRole("button", { name });
const codeLabel = "Código de invitación o de Minecraft";
const heading = (name: string) => screen.findByRole("heading", { name });
const type = (label: string | RegExp, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });

function returning(server = installed) {
  vi.spyOn(tauri, "listSavedServers").mockResolvedValue([server]);
  vi.spyOn(tauri, "resolveServerManifest").mockResolvedValue({
    ...fresh,
    server,
    updateStatus: "update_available",
  });
}

async function openSteps(code = "") {
  returning();
  render(<App />);
  await screen.findByDisplayValue(installed.address);
  if (code) type(/^Código/, code);
  fireEvent.click(button("Continuar"));
  await heading("Revisa los pasos.");
}

it.each([/^Dirección/, /^Código/])(
  "gets the setup and moves on with Enter in %s",
  async (label) => {
    const resolve = vi.spyOn(tauri, "resolveServerManifest");
    render(<App />);
    fireEvent.keyDown(screen.getByLabelText(label), { key: "Enter" });
    expect(resolve).not.toHaveBeenCalled();
    type(/^Dirección/, "play.example.com");
    expect(button("Continuar")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Obtener lista" })).toBeNull();
    document.documentElement.scrollTop = 300;
    fireEvent.keyDown(screen.getByLabelText(label), { key: "Enter" });
    await heading("Elige tu launcher.");
    expect(resolve).toHaveBeenCalledOnce();
    expect(document.documentElement.scrollTop).toBe(0);
  },
);

it("fills in the server used last and keeps what the player typed", async () => {
  const older = {
    ...installed,
    address: "old.example.com",
    id: "old",
    lastCheckedAt: "2026-11-01T10:00:00Z",
  };
  const list = vi
    .spyOn(tauri, "listSavedServers")
    .mockResolvedValue([older, installed]);
  render(<App />);
  await screen.findByDisplayValue(installed.address);
  cleanup();

  render(<App />);
  type(/^Dirección/, "new.example.com");
  await screen.findByRole("button", { name: /old\.example\.com/ });
  expect(list).toHaveBeenCalledTimes(2);
  expect(screen.getByDisplayValue("new.example.com")).toBeTruthy();
});

it("shows a wrong address beside the button and in Spanish", async () => {
  vi.spyOn(tauri, "resolveServerManifest").mockRejectedValue({
    code: "address_not_found",
    message: "The server address could not be found.",
  });
  render(<App />);
  type(/^Dirección/, "nope.example.com");
  fireEvent.click(button("Continuar"));
  await screen.findByText(/No se encuentra esa dirección/);
  expect(screen.queryByText(/could not be found/)).toBeNull();
});

it("takes a returning player to the steps with the last choices", async () => {
  const plan = vi.spyOn(tauri, "getInstallPlan");
  await openSteps();
  expect(plan).toHaveBeenCalledExactlyOnceWith({
    launcher: "sklauncher",
    manifestFingerprint: fresh.documents[0].manifestFingerprint,
    profile: "balanced",
    serverId: installed.id,
  });
  expect(
    screen.getByText("Perfil: Recommended · Launcher: SKlauncher"),
  ).toBeTruthy();
  fireEvent.click(button("Perfil"));
  await heading("Elige un perfil.");
  fireEvent.click(button("Launcher"));
  await heading("Elige tu launcher.");
});

it("asks for a launcher when the last choice was a manual check", async () => {
  returning({ ...installed, selectedLauncher: "manual" });
  render(<App />);
  await screen.findByDisplayValue(installed.address);
  fireEvent.click(button("Continuar"));
  await heading("Elige tu launcher.");
});

it("shows a failed setup beside its button and allows another try", async () => {
  vi.spyOn(tauri, "startInstall").mockRejectedValueOnce({
    code: "launcher_not_opened",
    message: "SKlauncher data was not found.",
  });
  await openSteps();
  fireEvent.click(button("Configurar"));
  const failure = await screen.findByText(/^Abre SKlauncher una vez/);
  const actions = button("Configurar").parentElement?.parentElement;
  expect(actions?.contains(failure)).toBe(true);
  fireEvent.click(button("Configurar"));
  await heading("Todo está listo.");
});

it("checks itself and ends with the next step", async () => {
  const validate = vi.spyOn(tauri, "validateInstallation");
  const redeem = vi.spyOn(tauri, "redeemSetupAttestation");
  await openSteps();
  fireEvent.click(button("Configurar"));
  await heading("Todo está listo.");
  expect(validate).toHaveBeenCalledOnce();
  expect(redeem).not.toHaveBeenCalled();
  screen.getByText(
    "Abre SKlauncher, elige el perfil «Example Server» y pulsa Jugar. En Multijugador, Example Server ya está en la lista.",
  );
  screen.getByText("Ahora, a jugar");
  screen.getByText(/^Si Minecraft o el launcher estaban abiertos/);
  screen.getByText("Carpeta de mods");
});

it("does not promise a listed server that the setup does not add", async () => {
  const demo = await tauri.getInstallPlan({
    launcher: "official",
    manifestFingerprint: "",
    profile: "balanced",
    serverId: "",
  });
  const plan = {
    ...demo,
    actions: demo.actions.filter((item) => item.kind !== "write_server_entry"),
  };
  vi.spyOn(tauri, "startInstall").mockResolvedValue({
    log: [],
    percent: 100,
    phase: "complete",
    plan,
  });
  await openSteps();
  fireEvent.click(button("Configurar"));
  await screen.findByText(/añade el servidor play\.example\.com\.$/);
});

it("leads with the code and sends a new one without another setup", async () => {
  const install = vi.spyOn(tauri, "startInstall");
  const redeem = vi
    .spyOn(tauri, "redeemSetupAttestation")
    .mockRejectedValueOnce({ code: "challenge_expired", message: "Expired" });
  await openSteps("0123-4567-89ab-cdef");
  fireEvent.click(button("Configurar"));
  await heading("El servidor todavía no ha aceptado tu código.");
  screen.getByText(/^Este código ha caducado/);
  expect(screen.queryByText("Ahora, a jugar")).toBeNull();

  type(codeLabel, "aaaa-bbbb-cccc-dddd");
  fireEvent.click(button("Enviar código"));
  await heading("El servidor ha aceptado tu código.");
  expect(redeem).toHaveBeenLastCalledWith(
    expect.objectContaining({ challenge: "AAAA-BBBB-CCCC-DDDD" }),
  );
  expect(install).toHaveBeenCalledOnce();
  expect(screen.queryByLabelText(codeLabel)).toBeNull();
  screen.getByText("Ahora, a jugar");

  // The accepted code is spent, so another run must not send it.
  fireEvent.click(button("Pasos"));
  fireEvent.click(button("Configurar"));
  await heading("Todo está listo.");
  expect(redeem).toHaveBeenCalledTimes(2);
});

const invitationCode = "01234-56789-ABCDE-FGHJK";

/** Someone who never set up this server goes through every screen. */
async function openStepsAsNewPlayer(code = "") {
  vi.spyOn(tauri, "detectLaunchers").mockResolvedValue(
    launchersFound("official"),
  );
  render(<App />);
  type(/^Dirección/, "play.example.com");
  if (code) type(codeLabel, code);
  fireEvent.click(button("Continuar"));
  await heading("Elige tu launcher.");
  await waitFor(() => expect(canContinue()).toBe(true));
  fireEvent.click(button("Continuar"));
  fireEvent.click(button("Ver pasos"));
  await heading("Revisa los pasos.");
}

it("asks new and returning players for their own code", () => {
  render(<App />);
  const field = screen.getByLabelText<HTMLInputElement>(codeLabel);
  expect(field.maxLength).toBeGreaterThanOrEqual(invitationCode.length);
  expect(field.placeholder).toBe("");
  expect(field.labels?.[0].textContent).not.toMatch(/opcional/);
  screen.getByText(
    "Si es la primera vez que entras en este servidor, escribe el código de tu invitación. Si ya juegas en él y Minecraft te mostró un código, escribe ese.",
  );
});

it("sends an invitation code and says it is needed again", async () => {
  const redeem = vi.spyOn(tauri, "redeemSetupAttestation");
  await openStepsAsNewPlayer(invitationCode.toLowerCase());
  fireEvent.click(button("Configurar"));
  await heading("El servidor ha aceptado tu código.");
  expect(redeem).toHaveBeenCalledExactlyOnceWith(
    expect.objectContaining({ challenge: invitationCode }),
  );
  screen.getByText(
    /^Al entrar, Minecraft te pedirá el código de tu invitación/,
  );
  expect(screen.queryByLabelText(codeLabel)).toBeNull();

  // The server already accepted it, so another run does not ask again.
  fireEvent.click(button("Pasos"));
  fireEvent.click(button("Configurar"));
  await heading("Todo está listo.");
  expect(screen.queryByLabelText(codeLabel)).toBeNull();
});

it("lets a new player who skipped the code send it at the end", async () => {
  const redeem = vi
    .spyOn(tauri, "redeemSetupAttestation")
    .mockRejectedValueOnce({ code: "challenge_expired", message: "Expired" });
  await openStepsAsNewPlayer();
  fireEvent.click(button("Configurar"));
  await heading("Todo está listo.");
  screen.getByText("¿Aún no has enviado tu código?");
  screen.getByText("Ahora, a jugar");
  expect((button("Enviar código") as HTMLButtonElement).disabled).toBe(true);
  type(codeLabel, invitationCode);
  fireEvent.click(button("Enviar código"));
  await heading("El servidor todavía no ha aceptado tu código.");
  screen.getByText(
    "Tu invitación ha caducado. Pide una nueva a quien te invitó.",
  );
  type(codeLabel, "aaaaa-bbbbb-ccccc-ddddd");
  fireEvent.click(button("Enviar código"));
  await heading("El servidor ha aceptado tu código.");
  expect(redeem).toHaveBeenCalledTimes(2);
  screen.getByText(/^Al entrar, Minecraft te pedirá/);
});

it("does not ask a returning player for a code or to type it again", async () => {
  await openSteps();
  fireEvent.click(button("Configurar"));
  await heading("Todo está listo.");
  expect(screen.queryByLabelText(codeLabel)).toBeNull();
  cleanup();
  await openSteps("0123-4567-89ab-cdef");
  fireEvent.click(button("Configurar"));
  await heading("El servidor ha aceptado tu código.");
  expect(screen.queryByText(/te pedirá el código/)).toBeNull();
});

it.each([
  ["challenge_invalid", /^Este código de invitación no es correcto/],
  ["fingerprint_mismatch", /^La configuración del servidor ha cambiado/],
  ["profile_invalid", /^La configuración del servidor ha cambiado/],
])("explains %s for an invitation code", async (code, text) => {
  vi.spyOn(tauri, "redeemSetupAttestation").mockRejectedValue({
    code,
    message: "Raw detail",
  });
  await openStepsAsNewPlayer(invitationCode);
  fireEvent.click(button("Configurar"));
  await heading("El servidor todavía no ha aceptado tu código.");
  screen.getByText(text);
});

it("sends a late or corrected code from a manual check too", async () => {
  vi.spyOn(tauri, "detectLaunchers").mockResolvedValue(launchersFound());
  const redeem = vi
    .spyOn(tauri, "redeemSetupAttestation")
    .mockRejectedValueOnce({ code: "challenge_expired", message: "Expired" });
  render(<App />);
  type(/^Dirección/, "play.example.com");
  fireEvent.click(button("Continuar"));
  await heading("Elige tu launcher.");
  await waitFor(() => expect(canContinue()).toBe(true));
  fireEvent.click(button("Continuar"));
  fireEvent.click(button("Continuar"));
  await heading("Comprueba una instalación manual");
  type("Carpeta del juego", "/game");
  expect(screen.queryByLabelText(codeLabel)).toBeNull();
  fireEvent.click(button("Comprobar"));
  await screen.findByText(
    "Todos los archivos coinciden con el perfil elegido.",
  );
  expect(redeem).not.toHaveBeenCalled();
  type(codeLabel, invitationCode);
  fireEvent.click(button("Enviar código"));
  await screen.findByText(/^Tu invitación ha caducado/);
  type(codeLabel, "aaaaa-bbbbb-ccccc-ddddd");
  fireEvent.click(button("Enviar código"));
  await screen.findByText(/^Al entrar, Minecraft te pedirá/);
  expect(redeem).toHaveBeenLastCalledWith(
    expect.objectContaining({
      challenge: "AAAAA-BBBBB-CCCCC-DDDDD",
      gameDir: "/game",
    }),
  );
  expect(screen.queryByLabelText(codeLabel)).toBeNull();
});

it("holds code retries until the app update stops", async () => {
  vi.spyOn(tauri, "checkForAppUpdate").mockResolvedValue({
    currentVersion: "0.1.3",
    version: "0.1.4",
    date: null,
    notes: null,
  });
  let failUpdate!: () => void;
  vi.spyOn(tauri, "downloadAndInstallAppUpdate").mockImplementation(
    () =>
      new Promise<void>((_, reject) => {
        failUpdate = () => reject(new Error("Download failed"));
      }),
  );
  const redeem = vi
    .spyOn(tauri, "redeemSetupAttestation")
    .mockRejectedValueOnce({ code: "challenge_expired", message: "Expired" });
  await openSteps("0123-4567-89ab-cdef");
  fireEvent.click(button("Configurar"));
  await heading("El servidor todavía no ha aceptado tu código.");
  fireEvent.click(button("Actualizar y reiniciar"));
  type(codeLabel, "aaaa-bbbb-cccc-dddd");
  const send = button("Enviar código") as HTMLButtonElement;
  expect(send.disabled).toBe(true);
  fireEvent.click(send);
  fireEvent.keyDown(screen.getByLabelText(codeLabel), {
    key: "Enter",
  });
  expect(redeem).toHaveBeenCalledOnce();

  failUpdate();
  await screen.findByText("Download failed");
  fireEvent.click(button("Enviar código"));
  await heading("El servidor ha aceptado tu código.");
  expect(redeem).toHaveBeenLastCalledWith(
    expect.objectContaining({ challenge: "AAAA-BBBB-CCCC-DDDD" }),
  );
});

it("leads with what is wrong and keeps the code for later", async () => {
  const redeem = vi.spyOn(tauri, "redeemSetupAttestation");
  vi.spyOn(tauri, "validateInstallation").mockResolvedValueOnce({
    overall: "fail",
    checks: [
      { id: "manifest", label: "List", detail: "Loaded.", status: "pass" },
      {
        id: "managed_resources",
        label: "Files",
        detail: "sodium.jar is missing.",
        status: "fail",
      },
    ],
  });
  await openSteps("0123-4567-89AB-CDEF");
  fireEvent.click(button("Configurar"));
  await heading("Algo no está bien todavía.");
  screen.getByText(/Tu código todavía no se ha enviado\.$/);
  expect(redeem).not.toHaveBeenCalled();
  const failed = screen.getByText("Mods y archivos");
  const passed = screen.getByText("Configuración del servidor");
  expect(failed.compareDocumentPosition(passed)).toBe(
    Node.DOCUMENT_POSITION_FOLLOWING,
  );
  screen.getByText("Hay que repararlo. Detalles: sodium.jar is missing.");

  fireEvent.click(button("Volver a los pasos"));
  fireEvent.click(button("Configurar"));
  await heading("El servidor ha aceptado tu código.");
});

it("explains a launcher that was not found and does not cut texts", async () => {
  vi.spyOn(tauri, "detectLaunchers").mockResolvedValue([
    {
      confidence: 1,
      detail: "",
      kind: "sklauncher",
      setupSupported: false,
      status: "not_found",
    },
    {
      confidence: 1,
      detail: "",
      kind: "official",
      setupSupported: true,
      status: "not_found",
    },
  ]);
  render(<App />);
  type(/^Dirección/, "play.example.com");
  fireEvent.click(button("Continuar"));
  await heading("Elige tu launcher.");
  await waitFor(() => {
    const help = screen.getAllByText(/Ábrelo una vez y vuelve a buscar/);
    expect(help).toHaveLength(2);
    expect(help[0].className).not.toContain("truncate");
  });
});

it("tells a heavier profile apart and shows its memory in GB", async () => {
  const manifest = fresh.documents[0].manifest;
  vi.spyOn(tauri, "resolveServerManifest").mockResolvedValue({
    ...fresh,
    documents: [
      {
        manifestFingerprint: "a",
        manifest: {
          ...manifest,
          profiles: [
            { id: "balanced", label: "Base", recommendedMemoryMb: 4096 },
            { id: "visual", label: "Visual", recommendedMemoryMb: 8192 },
          ],
        },
      },
    ],
  });
  render(<App />);
  type(/^Dirección/, "play.example.com");
  fireEvent.click(button("Continuar"));
  await heading("Elige tu launcher.");
  await waitFor(() =>
    expect((button("Continuar") as HTMLButtonElement).disabled).toBe(false),
  );
  fireEvent.click(button("Continuar"));
  const base = within(screen.getByRole("radio", { name: /^Base/ }));
  const visual = within(screen.getByRole("radio", { name: /^Visual/ }));
  base.getByText(/la mayoría de los ordenadores/);
  base.getByText("Memoria recomendada: 4 GB");
  visual.getByText(/ordenadores potentes/);
  visual.getByText("Memoria recomendada: 8 GB");
});

function launchersFound(...found: LauncherKind[]): LauncherDetection[] {
  const base = { confidence: 1, detail: "" };
  const launchers = (["official", "sklauncher"] as const).map(
    (kind): LauncherDetection => ({
      ...base,
      kind,
      setupSupported: kind === "official" || found.includes(kind),
      status: found.includes(kind) ? "detected" : "not_found",
    }),
  );
  return [
    ...launchers,
    { ...base, kind: "manual", setupSupported: true, status: "manual" },
  ];
}

const launcherChoice = (name: RegExp) => screen.getByRole("radio", { name });
const isSelected = (name: RegExp) =>
  launcherChoice(name).getAttribute("aria-checked") === "true";
const canContinue = () => !(button("Continuar") as HTMLButtonElement).disabled;

it("lets the player choose when both launchers are found", async () => {
  const detect = vi
    .spyOn(tauri, "detectLaunchers")
    .mockResolvedValue(launchersFound("official"));
  const plan = vi.spyOn(tauri, "getInstallPlan");
  render(<App />);
  type(/^Dirección/, "play.example.com");
  fireEvent.click(button("Continuar"));
  await heading("Elige tu launcher.");
  await waitFor(() => expect(isSelected(/^Minecraft Launcher/)).toBe(true));
  expect(canContinue()).toBe(true);

  // The app selected the only one it found. That was not the player's choice.
  detect.mockResolvedValue(launchersFound("official", "sklauncher"));
  fireEvent.click(button("Buscar otra vez"));
  await waitFor(() => expect(canContinue()).toBe(false));
  expect(isSelected(/^Minecraft Launcher/)).toBe(false);
  expect(isSelected(/^SKlauncher/)).toBe(false);

  fireEvent.click(launcherChoice(/^SKlauncher/));
  expect(canContinue()).toBe(true);
  fireEvent.click(button("Buscar otra vez"));
  await waitFor(() => expect(detect).toHaveBeenCalledTimes(3));
  expect(isSelected(/^SKlauncher/)).toBe(true);
  fireEvent.click(button("Continuar"));
  fireEvent.click(button("Ver pasos"));
  await heading("Revisa los pasos.");
  expect(plan).toHaveBeenCalledWith(
    expect.objectContaining({ launcher: "sklauncher" }),
  );
});

it("keeps the saved launcher when both are found", async () => {
  const detect = vi
    .spyOn(tauri, "detectLaunchers")
    .mockResolvedValue(launchersFound("official", "sklauncher"));
  await openSteps();
  fireEvent.click(button("Launcher"));
  await waitFor(() => expect(detect).toHaveBeenCalled());
  await waitFor(() => expect(canContinue()).toBe(true));
  expect(isSelected(/^SKlauncher/)).toBe(true);
});

async function openUpToDate(code = "") {
  const demo = await tauri.getInstallPlan({
    launcher: "sklauncher",
    manifestFingerprint: "",
    profile: "balanced",
    serverId: installed.id,
  });
  vi.spyOn(tauri, "getInstallPlan").mockImplementation((request) =>
    Promise.resolve({ ...demo, ...request, updateStatus: "up_to_date" }),
  );
  returning();
  render(<App />);
  await screen.findByDisplayValue(installed.address);
  if (code) type(/^Código/, code);
  fireEvent.click(button("Continuar"));
  await heading("Tu configuración está al día.");
}

it("only offers to check a setup that is up to date", async () => {
  await openUpToDate();
  screen.getByText("La app solo comprueba que todo esté en su sitio.");
  screen.getByText("Al día");
  screen.getByText("Instalar Fabric");
  expect(screen.queryByRole("button", { name: "Configurar" })).toBeNull();
  fireEvent.click(button("Continuar"));
  await heading("Todo está listo.");
});

it("does not call another launcher up to date", async () => {
  vi.spyOn(tauri, "detectLaunchers").mockResolvedValue(
    launchersFound("official", "sklauncher"),
  );
  await openUpToDate();
  fireEvent.click(button("Launcher"));
  await waitFor(() => expect(canContinue()).toBe(true));
  fireEvent.click(launcherChoice(/^Minecraft Launcher/));
  fireEvent.click(button("Continuar"));
  fireEvent.click(button("Ver pasos"));
  await heading("Revisa los pasos.");
  expect(screen.queryByText("Al día")).toBeNull();
  button("Configurar");
});

it("says that a typed code is sent afterwards", async () => {
  await openUpToDate("0123-4567-89AB-CDEF");
  screen.getByText(
    "La app solo comprueba que todo esté en su sitio. Después envía tu código al servidor.",
  );
  cleanup();
  vi.restoreAllMocks();
  await openSteps("0123-4567-89AB-CDEF");
  screen.getByText(/^Esto prepara .* Después envía tu código al servidor\.$/);
  cleanup();
  vi.restoreAllMocks();
  await openSteps();
  expect(screen.queryByText(/envía tu código/)).toBeNull();
});
