#Requires -Version 5.1
<#
  termux.ps1 — 通过 SSH 驱动 Android 手机上的 Termux，执行固定命令 / 脚本 / 批处理。

  前置：先跑过 bootstrap.ps1，生成 config.json 与 keys\id_ed25519。

  用法：
    .\termux.ps1 status                       # 连通性 + 手机侧状态
    .\termux.ps1 exec "uname -a"              # 执行一条命令
    .\termux.ps1 exec "pkg list-installed"    # 输出直接回到本地终端
    .\termux.ps1 run .\backup.sh              # 把本地脚本推过去执行
    .\termux.ps1 run .\build.sh -- --release  # 带参数
    .\termux.ps1 push .\data.zip /sdcard/     # 传文件
    .\termux.ps1 pull /sdcard/log.txt .\     # 取文件
    .\termux.ps1 shell                        # 交互式会话
    .\termux.ps1 doctor                       # 应用 Android 侧保活修复
    .\termux.ps1 revive                       # SSH 挂了时用 ADB 重启 sshd
#>
[CmdletBinding()]
param(
    [Parameter(Position = 0, Mandatory = $true)]
    [string]$Command,

    [Parameter(Position = 1, ValueFromRemainingArguments = $true)]
    [string[]]$Rest
)

$ErrorActionPreference = 'Stop'
$ScriptDir   = Split-Path -Parent $MyInvocation.MyCommand.Path
$ConfigPath  = Join-Path $ScriptDir 'config.json'
$KeyPath     = Join-Path $ScriptDir 'keys\id_ed25519'
$KnownHosts  = Join-Path $ScriptDir 'keys\known_hosts'
$AdbCandidates = @(
    $env:REA_ADB_PATH,
    (Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'),
    'N:\rea-tools\android\platform-tools\adb.exe',
    'adb'
)

function Get-Adb {
    foreach ($c in $AdbCandidates) {
        if (-not $c) { continue }
        $cmd = Get-Command $c -ErrorAction SilentlyContinue
        if ($cmd) { return $cmd.Source }
        if (Test-Path $c) { return $c }
    }
    return $null
}

function Get-Cfg {
    if (-not (Test-Path $ConfigPath)) {
        throw "缺少 config.json。请先运行： .\bootstrap.ps1"
    }
    return (Get-Content $ConfigPath -Raw | ConvertFrom-Json)
}

$SshCommon = @(
    '-o', 'BatchMode=yes',
    '-o', 'StrictHostKeyChecking=accept-new',
    '-o', "UserKnownHostsFile=$KnownHosts",
    '-o', 'ConnectTimeout=10',
    '-o', 'ServerAliveInterval=15',
    '-o', 'LogLevel=ERROR'
)

function New-SshArgList {
    param([string]$RemoteCommand)
    $cfg = Get-Cfg
    $a = @('-p', "$($cfg.port)") + $SshCommon + @('-i', $KeyPath, "$($cfg.user)@$($cfg.host)")
    if ($RemoteCommand) { $a += $RemoteCommand }
    return $a
}

function Invoke-Remote {
    param([string]$RemoteCommand)
    $a = New-SshArgList -RemoteCommand $RemoteCommand
    & ssh @a
    if ($LASTEXITCODE -ne 0) {
        throw "远程命令失败 (exit $LASTEXITCODE)：$RemoteCommand"
    }
}

function ConvertTo-B64 {
    param([string]$Text)
    return [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($Text))
}

switch ($Command.ToLower()) {

    'status' {
        $cfg = Get-Cfg
        Write-Host "目标: $($cfg.user)@$($cfg.host):$($cfg.port)" -ForegroundColor Cyan
        $remote = 'echo "host=$(hostname)"; echo "user=$(whoami)"; echo "uptime=$(uptime)"; echo "wake=$(termux-wake-lock 2>/dev/null && echo ok || echo n/a)"; echo "sshd=$(pgrep -f sshd | head -1)"'
        Invoke-Remote $remote
    }

    'exec' {
        if (-not $Rest -or $Rest.Count -eq 0) { throw '需要一个远程命令。' }
        $remote = ($Rest -join ' ')
        Invoke-Remote $remote
    }

    'run' {
        if (-not $Rest -or $Rest.Count -eq 0) { throw '需要一个本地脚本路径。' }
        $local = $Rest[0]
        if (-not (Test-Path $local)) { throw "找不到本地脚本：$local" }
        $scriptArgs = @()
        if ($Rest.Count -gt 1) {
            $scriptArgs = $Rest[1..($Rest.Count - 1)]
            if ($scriptArgs[0] -eq '--') { $scriptArgs = $scriptArgs[1..($scriptArgs.Count - 1)] }
        }
        $raw = [IO.File]::ReadAllText((Resolve-Path $local))
        $raw = $raw -replace "`r`n", "`n"
        $b64 = ConvertTo-B64 $raw
        $argPart = ($scriptArgs | ForEach-Object { "'" + ($_ -replace "'", "'\''") + "'" }) -join ' '
        $remote = "echo $b64 | base64 -d | bash -s -- $argPart"
        Write-Host "→ 远程执行 $([IO.Path]::GetFileName($local))（$($raw.Length) 字符）" -ForegroundColor DarkGray
        Invoke-Remote $remote
    }

    'push' {
        if ($Rest.Count -lt 2) { throw '用法： push <本地路径> <远程路径>' }
        $cfg = Get-Cfg
        $a = @('-P', "$($cfg.port)", '-o', 'StrictHostKeyChecking=accept-new',
               '-o', "UserKnownHostsFile=$KnownHosts", '-i', $KeyPath,
               $Rest[0], "$($cfg.user)@$($cfg.host):$($Rest[1])")
        & scp @a
        if ($LASTEXITCODE -ne 0) { throw "scp 上传失败 (exit $LASTEXITCODE)" }
        Write-Host '✓ 上传完成' -ForegroundColor Green
    }

    'pull' {
        if ($Rest.Count -lt 2) { throw '用法： pull <远程路径> <本地路径>' }
        $cfg = Get-Cfg
        $a = @('-P', "$($cfg.port)", '-o', 'StrictHostKeyChecking=accept-new',
               '-o', "UserKnownHostsFile=$KnownHosts", '-i', $KeyPath,
               "$($cfg.user)@$($cfg.host):$($Rest[0])", $Rest[1])
        & scp @a
        if ($LASTEXITCODE -ne 0) { throw "scp 下载失败 (exit $LASTEXITCODE)" }
        Write-Host '✓ 下载完成' -ForegroundColor Green
    }

    'shell' {
        $a = New-SshArgList
        $a = $a -replace 'BatchMode=yes', 'BatchMode=no'
        & ssh @a
    }

    'doctor' {
        $cfg = Get-Cfg
        $adb = Get-Adb
        if (-not $adb) { throw '找不到 adb，无法应用 Android 侧修复。' }

        Write-Host '[1/3] 关闭 Android 12+ 幽灵进程清理' -ForegroundColor Cyan
        & $adb -s $cfg.serial shell settings put global settings_enable_monitor_phantom_procs false 2>&1 | Out-Null
        $v = (& $adb -s $cfg.serial shell settings get global settings_enable_monitor_phantom_procs 2>&1) -join ''
        Write-Host "      settings_enable_monitor_phantom_procs = $($v.Trim())"

        Write-Host '[2/3] 加入电池优化白名单' -ForegroundColor Cyan
        & $adb -s $cfg.serial shell dumpsys deviceidle whitelist "+$($cfg.package)" 2>&1 | Out-Null
        & $adb -s $cfg.serial shell cmd deviceidle whitelist "+$($cfg.package)" 2>&1 | Out-Null
        Write-Host '      已请求白名单（若系统弹窗需在手机上点允许）'

        Write-Host '[3/3] 保持唤醒锁' -ForegroundColor Cyan
        Invoke-Remote 'termux-wake-lock && echo "      wake-lock ok"'
    }

    'revive' {
        $cfg = Get-Cfg
        $adb = Get-Adb
        if (-not $adb) { throw '找不到 adb，无法执行 revive。' }
        Write-Host '[1/3] 启动 Termux' -ForegroundColor Cyan
        & $adb -s $cfg.serial shell am start -n "$($cfg.package)/.HomeActivity" 2>&1 | Out-Null
        Start-Sleep -Seconds 3

        Write-Host '[2/3] 注入 sshd 启动命令' -ForegroundColor Cyan
        & $adb -s $cfg.serial shell input text 'sshd' 2>&1 | Out-Null
        Start-Sleep -Milliseconds 400
        & $adb -s $cfg.serial shell input keyevent 66 2>&1 | Out-Null
        Start-Sleep -Seconds 3

        Write-Host '[3/3] 验证 SSH' -ForegroundColor Cyan
        & ssh @(New-SshArgList -RemoteCommand 'echo "      ssh ok: $(whoami)"')
    }

    default {
        Write-Host '未知命令。可用： status | exec | run | push | pull | shell | doctor | revive' -ForegroundColor Yellow
        exit 2
    }
}
