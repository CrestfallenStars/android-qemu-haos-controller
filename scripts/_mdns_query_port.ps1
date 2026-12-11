param(
  [int]$Port = 5353,
  [string]$Name = '_hap._tcp.local',
  [int]$QType = 12,
  [int]$Seconds = 5
)
# 只读：向 mDNS 组播地址发一个查询，打印收到的每个响应（ASCII + HEX）。
# 用法： powershell -File _mdns_query_port.ps1 -Port 5354 -Name '_hap._tcp.local' -QType 12
$ErrorActionPreference = 'Continue'

$u = New-Object System.Net.Sockets.UdpClient
try {
  $local = New-Object System.Net.IPEndPoint ([System.Net.IPAddress]::Any), $Port
  $u.Client.SetSocketOption([System.Net.Sockets.SocketOptionLevel]::Socket, [System.Net.Sockets.SocketOptionName]::ReuseAddress, $true)
  $u.Client.Bind($local)
  $group = [System.Net.IPAddress]::Parse('224.0.0.251')
  $u.JoinMulticastGroup($group) | Out-Null
  "bound 0.0.0.0:$Port + joined 224.0.0.251"
} catch {
  "bind/join failed: $($_.Exception.GetType().FullName): $($_.Exception.Message)"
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
$sent = $u.Send($bytes, $bytes.Length, $ep)
"sent $sent bytes: name=$Name qtype=$QType -> 224.0.0.251:$Port  (local port $($u.Client.LocalEndPoint.Port))"

$u.Client.ReceiveTimeout = 800
$end = (Get-Date).AddSeconds($Seconds)
$hits = 0
while ((Get-Date) -lt $end) {
  try {
    $remote = New-Object System.Net.IPEndPoint ([System.Net.IPAddress]::Any), 0
    $data = $u.Receive([ref]$remote)
    $hits++
    $hex = ($data | ForEach-Object { $_.ToString('x2') }) -join ''
    $ascii = -join ($data | ForEach-Object { if ($_ -ge 32 -and $_ -le 126) { [char]$_ } else { '.' } })
    "--- response #$hits from $($remote.Address):$($remote.Port) len=$($data.Length) ---"
    "ASCII: $ascii"
    "HEX  : $hex"
  } catch { }
}
"hits=$hits"
$u.Close()
