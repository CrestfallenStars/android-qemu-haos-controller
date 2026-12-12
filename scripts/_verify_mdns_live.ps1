param([string]$PhoneIP = '192.168.1.100', [int]$Port = 5353)
# Read-only: verify the live mDNS responder on 5353 answers with the expected
# HomeKit records. Retries because adb/brave on this PC also hold 5353.

function Get-Answer {
  param([int]$Tries = 6)
  for ($t = 1; $t -le $Tries; $t++) {
    $u = New-Object System.Net.Sockets.UdpClient
    try {
      $local = New-Object System.Net.IPEndPoint ([System.Net.IPAddress]::Any), $Port
      $u.Client.SetSocketOption([System.Net.Sockets.SocketOptionLevel]::Socket,
                                [System.Net.Sockets.SocketOptionName]::ReuseAddress, $true)
      $u.Client.Bind($local)
      $u.JoinMulticastGroup([System.Net.IPAddress]::Parse('224.0.0.251')) | Out-Null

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
            $hex = ($data | ForEach-Object { $_.ToString('x2') }) -join ''
            $ascii = -join ($data | ForEach-Object { if ($_ -ge 32 -and $_ -le 126) { [char]$_ } else { '.' } })
            return [pscustomobject]@{ Hex = $hex; Ascii = $ascii; Len = $data.Length }
          }
        } catch { }
      }
    } catch { } finally { $u.Close() }
  }
  return $null
}

$a = Get-Answer
if (-not $a) { Write-Host 'FAIL: no answer from phone on port' $Port; exit 1 }

$pass = 0; $fail = 0
function Check([string]$Label, [bool]$Ok) {
  if ($Ok) { $script:pass++; Write-Host "PASS  $Label" } else { $script:fail++; Write-Host "FAIL  $Label" }
}

Check 'answer length 654'            ($a.Len -eq 654)
Check 'bridge 1 present'             ($a.Ascii -match 'HASS Bridge EXAMPLE1')
Check 'bridge 2 present'             ($a.Ascii -match 'HASS Bridge EXAMPLE2')
Check 'SRV port 21064 (0x5248)'      ($a.Hex -match '00005248')
Check 'SRV port 21065 (0x5249)'      ($a.Hex -match '00005249')
Check 'TXT sh=EXAMPLE_TXT_1'              ($a.Ascii -match 'sh=EXAMPLE_TXT_1')
Check 'TXT sh=EXAMPLE_TXT_2'              ($a.Ascii -match 'sh=EXAMPLE_TXT_2')
Check 'A = 192.168.1.100 (c0a80164)' ($a.Hex -match 'c0a80164')
Check 'SRV target server name'       ($a.Ascii -match '100000000000000000000000000000000-hap')

Write-Host ''
Write-Host ("len={0} pass={1} fail={2}" -f $a.Len, $pass, $fail)
if ($fail -gt 0) { exit 1 }
