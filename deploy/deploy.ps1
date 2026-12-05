<#
.SYNOPSIS
  Builds the application and deploys it to the Raspberry Pi over SSH.

.DESCRIPTION
  The jar and remote-deploy.sh go to <Dir>/incoming/, then remote-deploy.sh swaps the jar in,
  restarts the service and rolls back when the new version does not come up.
  Uses the OpenSSH client that ships with Windows.

.EXAMPLE
  .\deploy\deploy.ps1                 # build (with tests) and deploy
  .\deploy\deploy.ps1 -NoBuild        # deploy backend\target\solax-manager.jar as it is
  .\deploy\deploy.ps1 -SkipTests
#>
param(
  [string]$HostName = $(if ($env:DEPLOY_HOST) { $env:DEPLOY_HOST } else { 'raspberrypi' }),
  [string]$User = $(if ($env:DEPLOY_USER) { $env:DEPLOY_USER } else { 'root' }),
  [int]$Port = $(if ($env:DEPLOY_PORT) { [int]$env:DEPLOY_PORT } else { 22 }),
  [string]$Dir = $(if ($env:DEPLOY_DIR) { $env:DEPLOY_DIR } else { '/srv/SolaxManager' }),
  [string]$Service = $(if ($env:DEPLOY_SERVICE) { $env:DEPLOY_SERVICE } else { 'solax-manager' }),
  [string]$Key = $(if ($env:DEPLOY_KEY) { $env:DEPLOY_KEY } else { Join-Path $HOME '.ssh\solax_manager_deploy' }),
  [string]$KnownHosts = $(if ($env:DEPLOY_KNOWN_HOSTS) { $env:DEPLOY_KNOWN_HOSTS } else { Join-Path $HOME '.ssh\solax_manager_known_hosts' }),
  [switch]$NoBuild,
  [switch]$SkipTests
)
$ErrorActionPreference = 'Stop'

function Invoke-Checked([string]$Exe, [string[]]$Arguments) {
  # Windows PowerShell turns anything a program writes to stderr (npm's warnings, say) into an
  # error that 'Stop' would end the script on; the exit code is what tells whether it failed.
  $ErrorActionPreference = 'Continue'
  & $Exe @Arguments 2>&1 | ForEach-Object { "$_" }
  if ($LASTEXITCODE -ne 0) { throw "$Exe failed with exit code $LASTEXITCODE" }
}

$root = Split-Path -Parent $PSScriptRoot
$jar = Join-Path $root 'backend\target\solax-manager.jar'
$target = "$User@$HostName"

$sshOpts = @('-o', 'BatchMode=yes')
if (Test-Path $Key) { $sshOpts += @('-i', $Key) }
if (Test-Path $KnownHosts) { $sshOpts += @('-o', "UserKnownHostsFile=$KnownHosts") }

if (-not $NoBuild) {
  Write-Host 'Building'
  $mvnArgs = if ($SkipTests) { @('-B', '-ntp', 'package', '-DskipTests') } else { @('-B', '-ntp', 'verify') }
  Push-Location $root
  try { Invoke-Checked (Join-Path $root 'mvnw.cmd') $mvnArgs } finally { Pop-Location }
}
if (-not (Test-Path $jar)) { throw "No jar at $jar" }

Write-Host "Uploading to ${target}:$Dir"
Invoke-Checked 'ssh' ($sshOpts + @('-p', $Port, $target, "mkdir -p '$Dir/incoming'"))
Invoke-Checked 'scp' ($sshOpts + @('-P', $Port, $jar, (Join-Path $root 'deploy\remote-deploy.sh'), "${target}:$Dir/incoming/"))

Write-Host 'Switching over'
Invoke-Checked 'ssh' ($sshOpts + @('-p', $Port, $target, "bash '$Dir/incoming/remote-deploy.sh' '$Dir' '$Service'"))
