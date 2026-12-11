# Veil

**Veil** is a minimal, dark, typography-focused Android browser built for private, no-sign-in browsing sessions.

> private. quiet. untracked.  
> Made by **Jashan Singh (Jashan)**.

## Features

- Private/incognito-leaning session by default
- No sign-in, no accounts
- No browsing history saved by the app
- Cookies/cache/form data/WebStorage cleared on exit (best effort)
- **Picture-in-Picture mode** (mini floating browser window) so you can browse while using other apps
- Dark aesthetic typography-first UI

## Privacy note (important)

Veil is **not** Tor and does **not** make you anonymous.

- It does **not** route traffic through Tor.
- It does **not** hide your IP address from websites.
- It does **not** prevent your ISP, network operator, school/work network, or VPN provider from seeing network metadata or traffic.

For stronger anonymity, use Tor Browser (or a Tor-enabled setup). Veil is a local-privacy/incognito-style browser.

## Build

This project is a standard Android Gradle project.

### Build on GitHub Actions
A workflow is included at `.github/workflows/build-apk.yml`. Run it to download the debug APK artifact.

### Build locally (requires Android SDK + JDK)
```bash
gradle :app:assembleDebug
```

APK output:
`app/build/outputs/apk/debug/app-debug.apk`

---
Built by Jashan.
