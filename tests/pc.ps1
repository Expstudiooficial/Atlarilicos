# Uses AtlarilicOS.exe on Windows like a person: installs, starts, computer mode with F11 and back. Usage: tests\pc.ps1 AtlarilicOS.exe pictures
param($exe, $out)
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
Add-Type @"
using System; using System.Text; using System.Runtime.InteropServices;
public class W { public delegate bool F(IntPtr h, IntPtr l); [DllImport("user32.dll")] public static extern bool EnumWindows(F f, IntPtr l); [DllImport("user32.dll", CharSet=CharSet.Unicode)] public static extern int GetWindowText(IntPtr h, StringBuilder s, int n); [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr h); [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h); [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow(); [StructLayout(LayoutKind.Sequential)] public struct R { public int l, t, r, b; } [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out R r); [DllImport("user32.dll")] public static extern void keybd_event(byte k, byte s, uint f, UIntPtr e);
public static string All() { var o = new StringBuilder(); EnumWindows((h, l) => { if (IsWindowVisible(h)) { var s = new StringBuilder(200); GetWindowText(h, s, 200); R r; GetWindowRect(h, out r); if (s.Length > 0) o.Append(h + "|" + s + "|" + r.l + "," + r.t + "," + (r.r - r.l) + "x" + (r.b - r.t) + "\n"); } return true; }, IntPtr.Zero); return o.ToString(); }
public static IntPtr Find(string t) { IntPtr x = IntPtr.Zero; EnumWindows((h, l) => { var s = new StringBuilder(200); GetWindowText(h, s, 200); if (IsWindowVisible(h) && s.ToString().Contains(t)) { x = h; return false; } return true; }, IntPtr.Zero); return x; }
public static void Key(byte k) { keybd_event(k, 0, 0, UIntPtr.Zero); keybd_event(k, 0, 2, UIntPtr.Zero); } }
"@
New-Item -ItemType Directory -Force $out | Out-Null; $script:n = 0
function Shot($name) { $script:n++; $b = [Windows.Forms.Screen]::PrimaryScreen.Bounds; $i = New-Object Drawing.Bitmap $b.Width, $b.Height; $g = [Drawing.Graphics]::FromImage($i); $g.CopyFromScreen(0, 0, 0, 0, $i.Size); $i.Save("$out\$('{0:d2}' -f $script:n)-$name.png"); Write-Output "-- $name"; Write-Output ([W]::All()) }
$p = Start-Process $exe -PassThru; Start-Sleep 4; Shot welcome
[W]::SetForegroundWindow([W]::Find("Atlarilic OS")) | Out-Null; Start-Sleep 1; [W]::Key(13); Start-Sleep 5; Shot working
$end = (Get-Date).AddMinutes(9); $home_ = "$env:LOCALAPPDATA\AtlarilicOS"
while (!(Test-Path "$home_\installed.txt") -and (Get-Date) -lt $end) { Start-Sleep 3 }; Start-Sleep 5; Shot installed
if (!(Test-Path "$home_\installed.txt")) { throw "It did not install" }
[W]::SetForegroundWindow([W]::Find("Atlarilic OS")) | Out-Null; Start-Sleep 1; [W]::Key(9); Start-Sleep 1; [W]::Key(13)
for ($i = 0; $i -lt 40 -and [W]::Find(":5554") -eq [IntPtr]::Zero; $i++) { Start-Sleep 3 }; Start-Sleep 25; $e = [W]::Find(":5554"); if ($e -eq [IntPtr]::Zero) { Shot nothing; Get-Content "$home_\phone.log" -Tail 30; throw "The phone did not start" }
[W]::SetForegroundWindow($e) | Out-Null; Start-Sleep 2; Shot phone; if ([W]::Find("Computer mode") -eq [IntPtr]::Zero) { Write-Output "BAD  no button" } else { Write-Output "ok   the button is there" }
$r = New-Object W+R; [W]::GetWindowRect($e, [ref]$r) | Out-Null; $was = "$($r.l),$($r.t),$($r.r),$($r.b)"
[W]::Key(0x7A); Start-Sleep 9; Shot computer; [W]::GetWindowRect($e, [ref]$r) | Out-Null; $s = [Windows.Forms.Screen]::PrimaryScreen.Bounds
if ([Math]::Abs(($r.r - $r.l) - $s.Width) -lt 12) { Write-Output "ok   it fills the screen" } else { Write-Output "BAD  it does not fill the screen: $($r.l),$($r.t),$($r.r),$($r.b)" }
[W]::SetForegroundWindow($e) | Out-Null; Start-Sleep 1; [W]::Key(0x7A); Start-Sleep 9; Shot back; [W]::GetWindowRect($e, [ref]$r) | Out-Null
if (($r.b - $r.t) -gt ($r.r - $r.l)) { Write-Output "ok   it stands upright again ($was, now $($r.l),$($r.t),$($r.r),$($r.b))" } else { Write-Output "BAD  still wide: $($r.l),$($r.t),$($r.r),$($r.b)" }
Get-Content "$home_\phone.log" -Tail 12
