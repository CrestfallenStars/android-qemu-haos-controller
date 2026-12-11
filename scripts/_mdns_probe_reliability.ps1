param([string]$PhoneIP = '192.168.1.100')

function Invoke-Q {
  param([int]$Port, [int]$BindPort, [string]$Name = '_hap._tcp.local.', [int]$QType = 12, [int]$Seconds = 2)
  $u = New-Object System.Net.Sockets.UdpClient
  $n = 0
  try {
    $local = New-Object System.Net.IPEndPoint ([System.Net.IPAddress]::Any), $BindPort
    $u.Client.SetSocketOption([System.Net.Sockets.SocketOptionLevel]::Socket,
                              [System.Net.Sockets.SocketOptionName]::ReuseAddress, $true)
    $u.Client.Bind($local)
    if ($BindPort -eq $Port) {
      $u.JoinMulticastGroup([System.Net.IPAddress]::Parse('224.0.0.251')) | Out-Null
    }
    $q = New-Object System.Collections.Generic.List[byte]
    $q.AddRange([byte[]](0,0, 0,0, 0,1, 0,0, 0,0, 0,0))
    foreach ($part in $Name.Split('.')) {
      if ($part.Length -eq 0) { continue }
      $q.Add([byte]$part.Length)
      $q.AddRange([Text.Encoding]::ASCII.GetBytes($part))
    }
    $q.Add(0)
    $q.AddRange([byte[]](0,$QType, 0,1))
    $bytes = $q.ToArray()
    $ep = New-Object System.Net.IPEndPoint ([System.Net.IPAddress]::Parse('224.0.0.251')), $Port
    $u.Send($bytes, $bytes.Length, $ep) | Out-Null
    $u.Client.ReceiveTimeout = 600
    $end = (Get-Date).AddSeconds($Seconds)
    while ((Get-Date) -lt $end) {
      try {
        $remote = New-Object System.Net.IPEndPoint ([System.Net.IPAddress]::Any), 0
        $data = $u.Receive([ref]$remote)
        if ("$($remote.Address)" -eq $PhoneIP) { $n++ }
      } catch { }
    }
  } catch {
    Write-Host ("  err: {0}" -f $_.Exception.Message)
  } finally {
    $u.Close()
  }
  return $n
}

Write-Host '--- target 5353 (live v1), local bind 5353 + join ---'
$ok = 0
for ($i = 1; $i -le 5; $i++) {
  $n = Invoke-Q -Port 5353 -BindPort 5353
  Write-Host ("  try {0}: responses={1}" -f $i, $n)
  if ($n -gt 0) { $ok++ }
}
Write-Host ("  success {0}/5" -f $ok)

Write-Host '--- target 5353 (live v1), local ephemeral port ---'
$ok = 0
for ($i = 1; $i -le 5; $i++) {
  $n = Invoke-Q -Port 5353 -BindPort 0
  Write-Host ("  try {0}: responses={1}" -f $i, $n)
  if ($n -gt 0) { $ok++ }
}
Write-Host ("  success {0}/5" -f $ok)

Write-Host '--- target 5354 (v2 test), local bind 5354 + join ---'
$ok = 0
for ($i = 1; $i -le 5; $i++) {
  $n = Invoke-Q -Port 5354 -BindPort 5354
  Write-Host ("  try {0}: responses={1}" -f $i, $n)
  if ($n -gt 0) { $ok++ }
}
Write-Host ("  success {0}/5" -f $ok)

Write-Host '--- who else on this PC holds 5353? ---'
Get-NetUDPEndpoint -LocalPort 5353 -ErrorAction SilentlyContinue |
  Select-Object LocalAddress, LocalPort, OwningProcess,
    @{ n = 'Process'; e = { (Get-Process -Id $_.OwningProcess -ErrorAction SilentlyContinue).ProcessName } } |
  Format-Table -AutoSize
