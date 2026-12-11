param([string]$PhoneIP = '192.168.1.100')
# Read-only verification: compare hk_mdns_v2 (test instance on 5354) with the live v1 (5353).
# Covers PTR / SRV / TXT / A / ANY, plus "unserved type must stay silent".

function Invoke-MdnsQuery {
  param([int]$Port, [string]$Name, [int]$QType, [int]$Seconds = 3, [int]$BindPort = -1)
  $u = New-Object System.Net.Sockets.UdpClient
  $res = @()
  try {
    # BindPort 0 = ephemeral local port: avoids fighting another process that
    # already owns 5353 on this PC. The responder also answers unicast to the
    # querier, so no multicast join is needed in that mode.
    $bp = $Port
    if ($BindPort -ge 0) { $bp = $BindPort }
    $local = New-Object System.Net.IPEndPoint ([System.Net.IPAddress]::Any), $bp
    $u.Client.SetSocketOption([System.Net.Sockets.SocketOptionLevel]::Socket,
                              [System.Net.Sockets.SocketOptionName]::ReuseAddress, $true)
    $u.Client.Bind($local)
    if ($BindPort -lt 0) {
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

    $u.Client.ReceiveTimeout = 700
    $end = (Get-Date).AddSeconds($Seconds)
    while ((Get-Date) -lt $end) {
      try {
        $remote = New-Object System.Net.IPEndPoint ([System.Net.IPAddress]::Any), 0
        $data = $u.Receive([ref]$remote)
        if ("$($remote.Address)" -eq $PhoneIP) {
          $hex = ($data | ForEach-Object { $_.ToString('x2') }) -join ''
          $ascii = -join ($data | ForEach-Object { if ($_ -ge 32 -and $_ -le 126) { [char]$_ } else { '.' } })
          $res += [pscustomobject]@{ Hex = $hex; Ascii = $ascii; Len = $data.Length }
        }
      } catch { }
    }
  } catch {
    Write-Host "  (query error: $($_.Exception.Message))"
  } finally {
    $u.Close()
  }
  return $res
}

$script:pass = 0
$script:fail = 0
function Check {
  param([string]$Label, [bool]$Ok, [string]$Detail = '')
  if ($Ok) {
    $script:pass++
    Write-Host ("PASS  {0} {1}" -f $Label, $Detail)
  } else {
    $script:fail++
    Write-Host ("FAIL  {0} {1}" -f $Label, $Detail)
  }
}

# Other processes on this PC (adb, brave) also hold 5353 and can steal packets,
# so retry a few times before declaring a miss.
function Invoke-MdnsQueryRetry {
  param([int]$Port, [string]$Name, [int]$QType, [int]$BindPort = -1, [int]$Tries = 4)
  for ($i = 1; $i -le $Tries; $i++) {
    $r = Invoke-MdnsQuery -Port $Port -Name $Name -QType $QType -BindPort $BindPort
    if ($r -and $r.Count -gt 0) { return $r }
  }
  return @()
}

$inst1  = 'HASS Bridge EXAMPLE1._hap._tcp.local.'
$inst2  = 'HASS Bridge EXAMPLE2._hap._tcp.local.'
$server = '100000000000000000000000000000000-hap.local.'

# 1) v2 PTR answer content
$r = Invoke-MdnsQuery -Port 5354 -Name '_hap._tcp.local.' -QType 12
Check 'v2 PTR answered' ($r.Count -gt 0) "(responses=$($r.Count))"
if ($r.Count -gt 0) {
  $a = $r[0].Ascii
  Check 'v2 PTR has bridge1'        ($a -match 'HASS Bridge EXAMPLE1') ''
  Check 'v2 PTR has bridge2'        ($a -match 'HASS Bridge EXAMPLE2') ''
  Check 'v2 PTR SRV port 21064'     ($r[0].Hex -match '00005248') ''
  Check 'v2 PTR SRV port 21065'     ($r[0].Hex -match '00005249') ''
  Check 'v2 PTR TXT sh=EXAMPLE_TXT_1'    ($a -match 'sh=EXAMPLE_TXT_1') ''
  Check 'v2 PTR A = 192.168.1.100' ($r[0].Hex -match 'c0a812e6') ''
}

# 2) byte-for-byte comparison with live v1 (ephemeral local port, unicast answer)
$live = Invoke-MdnsQueryRetry -Port 5353 -Name '_hap._tcp.local.' -QType 12 -BindPort 0
if ($r.Count -gt 0 -and $live.Count -gt 0) {
  Check 'v2 answer == live v1 answer (byte identical)' ($r[0].Hex -eq $live[0].Hex) "(v2 len=$($r[0].Len) live len=$($live[0].Len))"
} else {
  Check 'v2 answer == live v1 answer (byte identical)' $false '(missing response)'
}

# 3) v2 per-instance SRV
$r = Invoke-MdnsQuery -Port 5354 -Name $inst1 -QType 33
Check 'v2 SRV(inst1) answered' ($r.Count -gt 0) ''
if ($r.Count -gt 0) {
  Check 'v2 SRV(inst1) port 21064' ($r[0].Hex -match '00005248') ''
  Check 'v2 SRV(inst1) target'     ($r[0].Ascii -match '100000000000000000000000000000000-hap') ''
}

# 4) v2 per-instance TXT
$r = Invoke-MdnsQuery -Port 5354 -Name $inst2 -QType 16
Check 'v2 TXT(inst2) answered' ($r.Count -gt 0) ''
if ($r.Count -gt 0) {
  Check 'v2 TXT(inst2) md=HASS Bridge EXAMPLE' ($r[0].Ascii -match 'md=HASS Bridge EXAMPLE') ''
  Check 'v2 TXT(inst2) sh=EXAMPLE_TXT_2'       ($r[0].Ascii -match 'sh=EXAMPLE_TXT_2') ''
  Check 'v2 TXT(inst2) no inst1 sh'       (-not ($r[0].Ascii -match 'EXAMPLE_TXT_1')) ''
}

# 5) v2 server A record
$r = Invoke-MdnsQuery -Port 5354 -Name $server -QType 1
Check 'v2 A(server) answered' ($r.Count -gt 0) ''
if ($r.Count -gt 0) { Check 'v2 A(server) = 192.168.1.100' ($r[0].Hex -match 'c0a812e6') '' }

# 6) v2 ANY on the type
$r = Invoke-MdnsQuery -Port 5354 -Name '_hap._tcp.local.' -QType 255
Check 'v2 ANY(type) answered' ($r.Count -gt 0) ''
if ($r.Count -gt 0) {
  Check 'v2 ANY has both bridges' (($r[0].Ascii -match 'HASS Bridge EXAMPLE1') -and ($r[0].Ascii -match 'HASS Bridge EXAMPLE2')) ''
}

# 7) unserved type must stay silent
$r = Invoke-MdnsQuery -Port 5354 -Name '_http._tcp.local.' -QType 12
Check 'v2 silent for unserved type' ($r.Count -eq 0) "(responses=$($r.Count))"

# 8) regression: live v1 still answering (ephemeral local port)
$r = Invoke-MdnsQueryRetry -Port 5353 -Name '_hap._tcp.local.' -QType 12 -BindPort 0
Check 'live v1 still answering' ($r.Count -gt 0) "(responses=$($r.Count))"

Write-Host ''
Write-Host ("pass={0} fail={1}" -f $script:pass, $script:fail)
