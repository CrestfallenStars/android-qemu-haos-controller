param([string]$PhoneIP = '192.168.1.100')
# Dedicated, single-purpose comparison: v2 (5354) vs live v1 (5353), byte for byte.
# Kept in its own process because adb/brave on this PC also hold 5353 and
# packet delivery to a second socket in the same process was unreliable.

function Get-Answer {
  param([int]$Port, [int]$BindPort, [int]$Tries = 5)
  for ($t = 1; $t -le $Tries; $t++) {
    $u = New-Object System.Net.Sockets.UdpClient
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
      foreach ($part in '_hap._tcp.local.'.Split('.')) {
        if ($part.Length -eq 0) { continue }
        $q.Add([byte]$part.Length)
        $q.AddRange([Text.Encoding]::ASCII.GetBytes($part))
      }
      $q.Add(0)
      $q.AddRange([byte[]](0,12, 0,1))
      $bytes = $q.ToArray()
      $ep = New-Object System.Net.IPEndPoint ([System.Net.IPAddress]::Parse('224.0.0.251')), $Port
      $u.Send($bytes, $bytes.Length, $ep) | Out-Null

      $u.Client.ReceiveTimeout = 800
      $end = (Get-Date).AddSeconds(3)
      while ((Get-Date) -lt $end) {
        try {
          $remote = New-Object System.Net.IPEndPoint ([System.Net.IPAddress]::Any), 0
          $data = $u.Receive([ref]$remote)
          if ("$($remote.Address)" -eq $PhoneIP -and $data.Length -gt 100) {
            return (($data | ForEach-Object { $_.ToString('x2') }) -join '')
          }
        } catch { }
      }
    } catch {
      Write-Host ("  try {0} error: {1}" -f $t, $_.Exception.Message)
    } finally {
      $u.Close()
    }
  }
  return $null
}

$v2   = Get-Answer -Port 5354 -BindPort 5354
$live = Get-Answer -Port 5353 -BindPort 0

if (-not $v2)   { Write-Host 'FAIL: no answer from v2 (5354)'; exit 1 }
if (-not $live) { Write-Host 'FAIL: no answer from live v1 (5353)'; exit 1 }

Write-Host ("v2   len={0}" -f ($v2.Length / 2))
Write-Host ("live len={0}" -f ($live.Length / 2))

if ($v2 -eq $live) {
  Write-Host 'RESULT: IDENTICAL (byte for byte)'
  exit 0
} else {
  Write-Host 'RESULT: DIFFERENT'
  Write-Host ("v2  : {0}" -f $v2)
  Write-Host ("live: {0}" -f $live)
  exit 1
}
