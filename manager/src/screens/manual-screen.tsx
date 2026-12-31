import { useState } from "react";
import { useTranslation } from "react-i18next";
import { AppButton } from "@/components/app/app-button";
import { ScreenShell } from "@/components/app/screen-shell";
import { StatusRow } from "@/components/app/status-row";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { pickGameFolder } from "@/lib/tauri";
import type { ManualCheck, SetupCodeResult, SetupManifest } from "@/lib/types";

type ManualScreenProps = Readonly<{
  manifest: SetupManifest;
  busy: boolean;
  error: string | null;
  result: (ManualCheck & { receipt?: SetupCodeResult }) | null;
  onCheck: (folder: string) => void;
  onChange: () => void;
  onRestart: () => void;
}>;

export function ManualScreen({
  manifest,
  busy,
  error,
  result,
  onCheck,
  onChange,
  onRestart,
}: ManualScreenProps) {
  const { t } = useTranslation();
  const [folder, setFolder] = useState("");
  const [dialogError, setDialogError] = useState(false);
  const { version, loader } = manifest.minecraft;
  function changeFolder(value: string) {
    setFolder(value);
    setDialogError(false);
    onChange();
  }
  async function browse() {
    try {
      const path = await pickGameFolder();
      if (path) changeFolder(path);
    } catch {
      setDialogError(true);
    }
  }
  return (
    <ScreenShell
      title={t("manual.title")}
      eyebrow={manifest.displayName}
      lead={t("manual.lead")}
      actions={
        <>
          <AppButton
            disabled={busy || !folder.trim()}
            onClick={() => onCheck(folder)}
          >
            {t(busy ? "install.checking" : "install.check")}
          </AppButton>
          <AppButton disabled={busy} onClick={onRestart} variant="outline">
            {t("done.startOver")}
          </AppButton>
        </>
      }
    >
      <div className="grid gap-4">
        <p>
          {t("manual.versions")} Minecraft {version}
          {loader.kind === "fabric" && ` · Fabric ${loader.version}`}
        </p>
        <Label htmlFor="folder">{t("manual.folder")}</Label>
        <div className="flex gap-2">
          <Input
            id="folder"
            value={folder}
            disabled={busy}
            onChange={(event) => changeFolder(event.target.value)}
          />
          <AppButton
            variant="secondary"
            disabled={busy}
            onClick={() => void browse()}
          >
            {t("manual.browse")}
          </AppButton>
        </div>
        <div aria-live="polite" className="grid gap-2 break-words">
          {dialogError && <p>{t("manual.dialogError")}</p>}
          {error && <StatusRow tone="error" label={error} />}
          {result?.mismatched.map((id) => (
            <StatusRow
              key={id}
              tone="error"
              label={t("manual.mismatch", {
                resource:
                  manifest.resources.find((item) => item.id === id)?.name ?? id,
              })}
            />
          ))}
          {result?.receipt ? (
            <StatusRow
              tone={result.receipt.accepted ? "success" : "error"}
              label={
                result.receipt.accepted
                  ? result.receipt.message
                  : t("code.rejected")
              }
              detail={result.receipt.accepted ? null : result.receipt.message}
            />
          ) : (
            result?.mismatched.length === 0 && (
              <StatusRow tone="success" label={t("manual.match")} />
            )
          )}
          {result && result.unmanaged.length > 0 && (
            <StatusRow
              tone="info"
              label={t("manual.unmanaged")}
              detail={
                <ul>
                  {result.unmanaged.map((path) => (
                    <li key={path}>{path}</li>
                  ))}
                </ul>
              }
            />
          )}
        </div>
      </div>
    </ScreenShell>
  );
}
