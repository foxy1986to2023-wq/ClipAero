param(
    [switch]$ValidateOnly
)

$ErrorActionPreference = "Stop"

Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;

public static class ClipAeroNative {
    public delegate IntPtr HookProc(int code, IntPtr wParam, IntPtr lParam);

    [StructLayout(LayoutKind.Sequential)]
    public struct Message {
        public IntPtr window;
        public uint message;
        public UIntPtr wParam;
        public IntPtr lParam;
        public uint time;
        public int x;
        public int y;
    }

    [DllImport("user32.dll", SetLastError = true)]
    public static extern IntPtr SetWindowsHookEx(int hookId, HookProc callback, IntPtr module, uint threadId);

    [DllImport("user32.dll", SetLastError = true)]
    public static extern bool UnhookWindowsHookEx(IntPtr hook);

    [DllImport("user32.dll")]
    public static extern IntPtr CallNextHookEx(IntPtr hook, int code, IntPtr wParam, IntPtr lParam);

    [DllImport("user32.dll")]
    public static extern short GetAsyncKeyState(int virtualKey);

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    public static extern IntPtr FindWindow(string className, string windowName);

    [DllImport("user32.dll")]
    public static extern bool ShowWindow(IntPtr window, int command);

    [DllImport("user32.dll")]
    public static extern bool SetForegroundWindow(IntPtr window);

    [DllImport("user32.dll", SetLastError = true)]
    public static extern int GetMessage(out Message message, IntPtr window, uint minimum, uint maximum);

    [DllImport("kernel32.dll", CharSet = CharSet.Auto)]
    public static extern IntPtr GetModuleHandle(string moduleName);
}
'@

if ($ValidateOnly) {
    exit 0
}

$script:consumeVKeyUp = $false
$script:keyboardCallback = [ClipAeroNative+HookProc] {
    param([int]$code, [IntPtr]$wParam, [IntPtr]$lParam)

    if ($code -ge 0) {
        $message = $wParam.ToInt32()
        $key = [Runtime.InteropServices.Marshal]::ReadInt32($lParam)
        $isKeyDown = ($message -eq 0x0100 -or $message -eq 0x0104)
        $isKeyUp = ($message -eq 0x0101 -or $message -eq 0x0105)

        if ($key -eq 0x56 -and $isKeyDown) {
            $leftWindowsDown = (([ClipAeroNative]::GetAsyncKeyState(0x5B) -band 0x8000) -ne 0)
            $rightWindowsDown = (([ClipAeroNative]::GetAsyncKeyState(0x5C) -band 0x8000) -ne 0)
            if ($leftWindowsDown -or $rightWindowsDown) {
                $script:consumeVKeyUp = $true
                $window = [ClipAeroNative]::FindWindow($null, "ClipAero")
                if ($window -ne [IntPtr]::Zero) {
                    [void][ClipAeroNative]::ShowWindow($window, 9)
                    [void][ClipAeroNative]::SetForegroundWindow($window)
                }
                return [IntPtr]1
            }
        }

        if ($key -eq 0x56 -and $isKeyUp -and $script:consumeVKeyUp) {
            $script:consumeVKeyUp = $false
            return [IntPtr]1
        }
    }

    return [ClipAeroNative]::CallNextHookEx([IntPtr]::Zero, $code, $wParam, $lParam)
}

$hook = [ClipAeroNative]::SetWindowsHookEx(
    13, $script:keyboardCallback, [ClipAeroNative]::GetModuleHandle($null), 0)
if ($hook -eq [IntPtr]::Zero) {
    $code = [Runtime.InteropServices.Marshal]::GetLastWin32Error()
    throw "Не удалось установить клавиатурный перехватчик Win+V. Код Windows: $code"
}

try {
    $message = New-Object ClipAeroNative+Message
    while ([ClipAeroNative]::GetMessage([ref]$message, [IntPtr]::Zero, 0, 0) -gt 0) {
    }
}
finally {
    [void][ClipAeroNative]::UnhookWindowsHookEx($hook)
}
