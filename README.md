# Redmi Note 10 Remote Missed Call — v7 Authenticated

v7 restores token authentication while retaining the successful v6 call flow.

- Minimum token length: 20 characters.
- Windows must send the exact token in `X-Call-Token`.
- Use only on trusted private Wi-Fi. Never port-forward/expose port 8765 to the internet.
- Calls use the phone SIM and may incur carrier charges. The 8-second hang-up is best-effort.

## Build and install
1. Extract this ZIP and replace all files in your private GitHub repository.
2. Commit to `main`; run **Build Android APK**.
3. Download `remote-missed-call-v7-debug`.
4. Install `app-debug.apk`.
5. Enter a random token of at least 20 characters and the receiving number (+91...), save settings, then start the server.

## Health check (no call)
`curl.exe --max-time 5 -i http://PHONE_IP:8765/health`

## Trigger (places a real call)
```powershell
$secure = Read-Host "Enter your app's private token" -AsSecureString
$ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
try {
    $token = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr)
    Invoke-WebRequest -Method POST `
      -Uri "http://PHONE_IP:8765/trigger" `
      -Headers @{"X-Call-Token"=$token} `
      -Body "" -TimeoutSec 5
}
finally {
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr)
    $token = $null
}
```
Expected: `202 Accepted`. Run once only for a controlled test.
