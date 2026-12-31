import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";

import "@/i18n";
import * as tauri from "@/lib/tauri";
import { ManualScreen } from "./manual-screen";

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

it("offers a demo folder and manual check without a Tauri runtime", async () => {
  const { server, documents } = await tauri.resolveServerManifest({
    address: "play.example.com",
  });
  const request = {
    serverId: server.id,
    manifestFingerprint: documents[0].manifestFingerprint,
    profile: server.selectedProfile,
    launcher: "manual" as const,
  };
  await tauri.selectManualProfile(request);
  const folder = await tauri.pickGameFolder();
  expect(folder).toBeTruthy();
  await expect(
    tauri.checkManualInstallation(request, folder ?? ""),
  ).resolves.toEqual({
    mismatched: [],
    unmanaged: [],
  });
});

it("shows manifest names and accepts both picked and typed paths", async () => {
  const { documents } = await tauri.resolveServerManifest({
    address: "play.example.com",
  });
  vi.spyOn(tauri, "pickGameFolder").mockResolvedValue("/picked");
  const check = vi.fn();
  render(
    <ManualScreen
      manifest={documents[0].manifest}
      busy={false}
      error={null}
      result={{ mismatched: ["fabric-api"], unmanaged: ["mods/local.jar"] }}
      codeResult={null}
      isSendingCode={false}
      offersCode={true}
      setupCode=""
      onSendCode={vi.fn()}
      onSetupCodeChange={vi.fn()}
      onCheck={check}
      onChange={vi.fn()}
      onRestart={vi.fn()}
    />,
  );
  screen.getByRole("heading", { name: "Check a manual installation" });
  screen.getByText(/^Required versions: Minecraft /);
  screen.getByText("Missing or different: Fabric API.");
  screen.getByText("mods/local.jar");
  expect(screen.queryByRole("button", { name: "Send code" })).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Browse" }));
  const input = await screen.findByDisplayValue("/picked");
  const button = screen.getByRole("button", { name: "Check setup" });
  fireEvent.click(button);
  expect(check).toHaveBeenCalledWith("/picked");
  fireEvent.change(input, { target: { value: "/typed" } });
  fireEvent.click(button);
  expect(check).toHaveBeenLastCalledWith("/typed");
});
