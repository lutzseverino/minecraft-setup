import { act, renderHook } from "@testing-library/react";
import { expect, it, vi } from "vitest";
import { useSetupWizard } from "@/hooks/use-setup-wizard";
import { browserLanguage } from "@/i18n";
import * as tauri from "@/lib/tauri";

it.each([
  ["ca-ES", "ca"],
  ["val-ES", "ca"],
  ["es-MX", "es"],
  ["de", "en"],
])("selects the locale for %s", (language, expected) => {
  expect(browserLanguage([language])).toBe(expected);
});

it("checks only the chosen manual profile and redeems only after a match", async () => {
  const demo = await tauri.resolveServerManifest({
    address: "play.example.com",
  });
  const visual = {
    ...demo.documents[0].manifest,
    displayName: "Example",
    profiles: [{ id: "visual", label: "Visual", recommendedMemoryMb: 4096 }],
  };
  vi.spyOn(tauri, "resolveServerManifest").mockResolvedValue({
    ...demo,
    documents: [
      ...demo.documents,
      { manifest: visual, manifestFingerprint: "second" },
    ],
  });
  const plan = vi.spyOn(tauri, "getInstallPlan");
  const check = vi
    .spyOn(tauri, "checkManualInstallation")
    .mockResolvedValueOnce({ mismatched: ["iris"], unmanaged: [] })
    .mockResolvedValue({ mismatched: [], unmanaged: ["mods/local.jar"] });
  const redeem = vi
    .spyOn(tauri, "redeemSetupAttestation")
    .mockRejectedValueOnce({ code: "challenge_expired", message: "ignored" });
  const { result } = renderHook(() => useSetupWizard());
  await act(() => result.current.resolveServer());
  expect(result.current.profile).toBe("balanced");
  act(() => {
    result.current.setLauncher("manual");
    result.current.setProfile("visual");
    result.current.changeSetupCode("abc");
  });
  await act(() => result.current.buildPlan());
  expect(result.current.step).toBe("manual");
  expect(plan).not.toHaveBeenCalled();
  await act(() => result.current.runManualCheck("/game"));
  expect(check).toHaveBeenCalledWith(
    expect.objectContaining({
      profile: "visual",
      manifestFingerprint: "second",
    }),
    "/game",
  );
  expect(redeem).not.toHaveBeenCalled();
  await act(() => result.current.runManualCheck("/game"));
  expect(result.current.manualResult?.receipt).toEqual({
    accepted: false,
    message: "This code has expired. Join the server again to get a new one.",
  });
  await act(() => result.current.runManualCheck("/game"));
  expect(redeem).toHaveBeenCalledWith(
    expect.objectContaining({
      profile: "visual",
      manifestFingerprint: "second",
      gameDir: "/game",
    }),
  );
  expect(result.current.manualResult?.receipt).toEqual({
    accepted: true,
    message: "The server accepted your code. You can join Example now.",
  });
});
