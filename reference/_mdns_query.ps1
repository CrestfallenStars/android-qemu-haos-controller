$ErrorActionPreference='SilentlyContinue'
$u = New-Object System.Net.Sockets.UdpClient
try {
  $u.Client.SetSocketOption([System.Net.Sockets.SocketOptionLevel]::Socket,[System.Net.Sockets.SocketOptionName]::ReuseAddress,$true)
  $u.Client.Bind([System.Net.IPEndPoint]::new([System.Net.IPAddress]::Any,5353))
  $u.JoinMulticastGroup([System.Net.IPAddress]::Parse('224.0.0.251')) | Out-Null
  "bound 5353 + joined 224.0.0.251"
} catch { "bind/join failed: $($_.Exception.Message)" }

$name = "_hap._tcp.local"
$q = New-Object System.Collections.Generic.List[byte]
$q.AddRange([byte[]](0,0, 0,0, 0,1, 0,0, 0,0, 0,0))
foreach($part in $name.Split('.')){ $q.Add([byte]$part.Length); $q.AddRange([Text.Encoding]::ASCII.GetBytes($part)) }
$q.Add(0); $q.AddRange([byte[]](0,12, 0,1))
$bytes=$q.ToArray()
$ep=[System.Net.IPEndPoint]::new([System.Net.IPAddress]::Parse('224.0.0.251'),5353)
$u.Send($bytes,$bytes.Length,$ep) | Out-Null
$u.Client.ReceiveTimeout=800
$end=(Get-Date).AddSeconds(6); $hits=0
while((Get-Date) -lt $end){
  try{
    $remote=New-Object System.Net.IPEndPoint([System.Net.IPAddress]::Any,0)
    $data=$u.Receive([ref]$remote)
    $s=[Text.Encoding]::ASCII.GetString($data)
    if($s -match '_hap|HASS|homekit|HomeKit'){ "HIT from $($remote.Address): " + $s.Substring(0,[Math]::Min(160,$s.Length)); $hits++ }
  }catch{}
}
"hits=$hits"
$u.Close()
