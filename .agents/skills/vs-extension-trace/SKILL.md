---
name: vs-extension-trace
description: "Use when troubleshooting a Visual Studio extension (VSIX) that won't load, doesn't run, or appears silent. Covers VS 17/18 Insiders install location, SDK-style csproj VSIX packaging, AsyncPackage InitializeAsync silent-swallow, ProvideAutoLoad triggering, and how to use a temp-file Trace probe gated by GITAI_VS_DEBUG. Trigger phrases: \"VS 插件没加载\", \"扩展不工作\", \"InitializeAsync 不跑\", \"bridge 没收到 visualstudio\", \"VSIX 装上没反应\", \"trace VS 扩展\"."
---

# VS Extension Trace — Diagnose a Silent VSIX

This is the playbook we used to debug the CVTE Git-AI VSIX on VS 18 Insiders.
It collapses six dead-ends into one ordered checklist.

## Architecture you're debugging

```
VSIXInstaller --> %ProgramFiles%\...\Common7\IDE\Extensions\<id>\
                                 |
   VS startup ---> reads pkgdef --> merges into privateregistry.bin
                                 |
   sln loads -----> UICONTEXT.SolutionExists active
                                 |
   ProvideAutoLoad triggers --> SetSite (sync) --> InitializeAsync (background)
                                 |
                                 +--> BridgeSessionTracker.Initialize
                                 +--> POST http://127.0.0.1:17731/events
```

Each arrow can fail silently. Walk it top-down.

## Step 1 — Is the VSIX actually installed where VS will scan it?

VS 18 Insiders' `PkgDefSearchPath` (visible in `%APPDATA%\Microsoft\VisualStudio\18.0_<hash>\ActivityLog.xml` record ~11) is

```
C:\Program Files\Microsoft Visual Studio\18\Insiders\Common7\IDE\Extensions;
C:\Program Files\Microsoft Visual Studio\18\Insiders\Common7\IDE\CommonExtensions;
C:\Program Files\Microsoft Visual Studio\18\Insiders\Common7\IDE\devenv.admin.pkgdef
```

It **does not** include the per-user folder
`%LOCALAPPDATA%\Microsoft\VisualStudio\18.0_<hash>\Extensions\` even though
the mpack cache does. **Per-user installs never load on VS 18 Insiders.**

Install with `/admin`:

```powershell
$vsixInstaller = "C:\Program Files\Microsoft Visual Studio\18\Insiders\Common7\IDE\VSIXInstaller.exe"
Start-Process $vsixInstaller -ArgumentList "/quiet","/admin",$vsix -Wait -Verb RunAs
```

Verify the install:

```powershell
Get-ChildItem "C:\Program Files\Microsoft Visual Studio\18\Insiders\Common7\IDE\Extensions" `
  -Recurse -Filter "<YourDll>.dll"
```

## Step 2 — Is the VSIX even being built?

SDK-style csproj (`<Project Sdk="Microsoft.NET.Sdk">`) plus
`Microsoft.VSSDK.BuildTools` is a known trap: `Microsoft.NET.Sdk`'s
implicit bottom-`Sdk.targets` resets `PrepareForRunDependsOn`, so
`CreateVsixContainer` never runs and you only get a class library DLL.

Fix: rewrite the csproj to **explicit** Sdk imports and put `Microsoft.VsSDK.targets`
**after** `Sdk.targets` so `$(IntermediateOutputPath)` is set:

```xml
<Project>
  <Import Project="Sdk.props" Sdk="Microsoft.NET.Sdk" />

  <PropertyGroup>...</PropertyGroup>
  <ItemGroup>...</ItemGroup>

  <Import Project="Sdk.targets" Sdk="Microsoft.NET.Sdk" />
  <Import Project="$(VSToolsPath)\VSSDK\Microsoft.VsSDK.targets"
          Condition="'$(VSToolsPath)' != ''" />
</Project>
```

Also: if `source.extension.vsixmanifest` declares `<License>LICENSE</License>`,
the file **must** exist next to the csproj (`<Content Include="LICENSE">`)
or you get `VSSDK1310`.

Build with full MSBuild from VS, not `dotnet build`:

```powershell
$msbuild = "C:\Program Files\Microsoft Visual Studio\18\Insiders\MSBuild\Current\Bin\MSBuild.exe"
& $msbuild $csproj /t:Rebuild /p:Configuration=Release /p:DeployExtension=false /v:minimal /m
# Look for: "... -> ...\bin\Release\net472\<Name>.vsix"
```

## Step 3 — Did VS actually load the dll?

`Get-Process devenv | %{ $_.Modules }` is **unreliable for .NET assemblies** —
they're loaded into the CLR's assembly load context, not always reflected
in the Win32 PEB module table. Use Sysinternals `handle.exe` instead:

```bash
handle.exe -accepteula -nobanner -p <devenv-pid> <YourExtensionName>
# devenv.exe pid: 152416  type: File  ...\Extensions\<id>\YourExt.dll
```

A file handle to your dll = VS instantiated the package.

Cross-check with `ActivityLog.xml` (must start VS with `/log` to populate):

```powershell
$log = "$env:APPDATA\Microsoft\VisualStudio\18.0_<hash>\ActivityLog.xml"
[xml]$xml = Get-Content $log -Raw -Encoding Unicode
$xml.activity.entry | Where-Object { $_.guid -match '<your-package-guid>' } |
  Format-List record, time, type, source, description
```

You want a pair `Begin package load [YourPackage]` / `End package load [YourPackage]`.

> "End package load" only means `SetSite` finished — **not** that
> `InitializeAsync` finished. ActivityLog doesn't trace async init exceptions.

## Step 4 — Did InitializeAsync run end-to-end?

`AsyncPackage` swallows exceptions thrown out of `InitializeAsync`. The only
way to know is to write your own trace. Pattern we used:

```csharp
private static void Trace(string step, Exception ex = null)
{
    if (string.IsNullOrEmpty(Environment.GetEnvironmentVariable("GITAI_VS_DEBUG"))) return;
    try
    {
        var path = System.IO.Path.Combine(System.IO.Path.GetTempPath(), "cvte-gitai-init.log");
        var ts   = DateTime.UtcNow.ToString("yyyy-MM-ddTHH:mm:ss.fffZ");
        var pid  = System.Diagnostics.Process.GetCurrentProcess().Id;
        var line = ex == null
            ? $"{ts} [{pid}] {step}"
            : $"{ts} [{pid}] {step} EX {ex.GetType().FullName}: {ex.Message}{Environment.NewLine}{ex.StackTrace}";
        System.IO.File.AppendAllText(path, line + Environment.NewLine);
    }
    catch { /* diagnostic only */ }
}
```

Bracket every meaningful step in `InitializeAsync` (and any UI-thread
adapter it calls, e.g. `BridgeSessionTracker.Initialize`) with a Trace call
**plus** a try/catch that re-throws after logging:

```csharp
Trace("01 InitializeAsync ENTER");
try {
    await base.InitializeAsync(cancellationToken, progress);
    Trace("02 base done");
    await JoinableTaskFactory.SwitchToMainThreadAsync(cancellationToken);
    Trace("03 SwitchToMainThread done");
    var solution = await GetServiceAsync(typeof(SVsSolution)) as IVsSolution;
    Trace("04 GetService(SVsSolution) = " + (solution == null ? "NULL" : "ok"));
    ...
    Trace("99 InitializeAsync COMPLETE");
} catch (Exception ex) {
    Trace("XX InitializeAsync threw", ex);
    throw;
}
```

Why env-gated:

- `GITAI_VS_DEBUG=1` (or any non-empty value) turns the probe on per session
- Default off → no I/O cost in production
- No registry, no UI, no settings file — just `setx` once or set in the
  shell that launches `devenv.exe`

Run pattern:

```powershell
$env:GITAI_VS_DEBUG = '1'
& 'C:\Program Files\Microsoft Visual Studio\18\Insiders\Common7\IDE\devenv.exe' /log
# wait until the IDE is fully up
Get-Content "$env:TEMP\cvte-gitai-init.log"
```

The last line tells you where execution stopped or that everything completed.

## Step 5 — Did the data leave the process?

If Step 4 shows `99 COMPLETE` but the receiver (bridge, telemetry server,
whatever) is silent, the trace probe needs to reach into the network layer.
Add the same probe to the HTTP client:

```csharp
Trace($"SendAsync ENTER type={ev.Type}");
Trace($"SendRawAsync attempt={attempt} outcome={outcome}");
Trace($"TryPostOnce {exceptionKind}", ex);  // in each catch
```

Quick endpoint sanity check from PowerShell:

```powershell
Invoke-WebRequest http://127.0.0.1:17731/health -UseBasicParsing
# Expected: 200 {"status":"ok"}
```

If the endpoint is healthy and the trace shows no SendAsync attempts,
the failure is upstream of the HTTP layer (e.g. service was null in
Step 4 and the dispatcher silently bailed).

## Step 6 — Restart hygiene

VS 18 Insiders' startup caches make extension reloads tricky:

- VSIXInstaller writes
  `%LOCALAPPDATA%\Microsoft\VisualStudio\18.0_<hash>\Extensions\extensions.configurationchanged`.
  If this 0-byte file is still there after a normal VS launch, VS skipped
  extension scanning.
- Kill stale MSBuild / VBCSCompiler nodes before re-installing or VSIXInstaller's
  pre-check refuses:
  ```powershell
  Get-Process MSBuild, VBCSCompiler -ErrorAction SilentlyContinue | Stop-Process -Force
  ```
- Nuclear cache reset (only when changes don't seem to take effect):
  ```powershell
  $hive = "$env:LOCALAPPDATA\Microsoft\VisualStudio\18.0_<hash>"
  Remove-Item "$hive\ComponentModelCache" -Recurse -Force
  Remove-Item "$hive\Extensions\ExtensionMetadata2.0.mpack" -Force
  Remove-Item "$hive\Extensions\ExtensionMetadataCache.mpack" -Force
  ```
  VS will rebuild on next launch.
- VS 18's config registry is `privateregistry.bin` (a hive file, not HKCU).
  `reg load HKLM\VSTemp <path>` mounts it for inspection; `reg unload` when done.

## Closing the loop — what was wrong for git-ai

1. First install was user-level → never loaded (Step 1).
2. SDK-style csproj produced a DLL but no VSIX (Step 2).
3. `<License>LICENSE</License>` in the manifest but no LICENSE on disk
   broke the VSIX after step 2 was fixed (Step 2).
4. After admin install, everything actually worked — the apparent
   "InitializeAsync didn't run" was the V1 trace blind spot (Step 4);
   the V2 trace inside `BridgeSessionTracker` and V3 inside `BridgeClient`
   confirmed the full chain ran on the first solution load.

## When to revisit this skill

- Adding a new VSIX target (e.g. VS 17 alongside 18)
- The trace probe goes stale (steps in `InitializeAsync` changed)
- Microsoft ships a new VS 18 build that changes `PkgDefSearchPath` or
  the package-loading lifecycle
