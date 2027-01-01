# Annotvia for Android

The portal (https://panel.annotvia.com) in an app, plus what a website can't do on a phone:

- Calls use the connected earphones (wired first, then Bluetooth), or the phone at the ear. It switches by itself.
- The call and recording keep running when the screen turns off or the phone is locked ("Call in progress" notification).
- The screen turns off at the ear, like a normal phone call.
- Google sign-in opens in Chrome and comes back to the app.
- Files the portal saves go to Downloads/Annotvia.
- Without internet it shows a clear page and opens the portal by itself when the connection is back (v1.3).
- When the phone runs out of memory the page opens again, and the app does not close (v1.3).
- Earphones plugged in or out while the phone is locked never stop a running call (v1.4).
- Alerts when the app is closed, once the person turns them on in the bell (v1.5). An alert during a call makes no sound.
- The number on the app's icon follows the bell (v1.6), on phones that show numbers.
- When a newer app is published on the website, the app offers the update.

Everything else is the live website: deploy the website as usual and the app shows the change the next time it opens.

## Build it on GitHub (once)

1. Create a **private** repository on github.com (for example `annotvia-android`).
2. Upload every file and folder from this project (Add file → Upload files → drag them in → Commit changes).
   The hidden folder `.github` must be included: if your computer hides it, upload `.github/workflows/build.yml`
   by creating the file on GitHub (Add file → Create new file, name it `.github/workflows/build.yml`, paste its contents).
3. Settings → Secrets and variables → Actions → New repository secret, twice:
   - `KEYSTORE_B64`: the long text from KEYSTORE_B64.txt
   - `KEYSTORE_PASSWORD`: the text from KEYSTORE_PASSWORD.txt
4. Actions → Build Android app → Run workflow. After about 10 minutes open the finished run and download **annotvia-app**
   (a ZIP holding annotvia.apk).

Keep `annotvia-release.jks` and the two text files safe and private (a password manager or a private drive). Every future
version must be signed with the same key, or phones refuse to install it over the old one.

## Publish a new app version

1. In `app/build.gradle.kts` raise `versionCode` (1 → 2 → 3 …) and `versionName`.
2. Upload the change to GitHub; the build runs by itself (or Run workflow).
3. Put the new annotvia.apk and an updated version.json in the website's `dist/app/` folder and deploy. Phones with the
   app get "A new version of the Annotvia app is available".

`dist/app/version.json`:

```json
{ "versionCode": 2, "apk": "/app/annotvia.apk", "notes": "Better call sound." }
```

## Alerts (v1.5)

`app/google-services.json` comes from the Firebase project (Android app `com.annotvia.app`); the build stops with a clear message
without it. The server key ("Generate new private key") is a different file: it goes only into the Cloudflare secret
`FCM_SERVICE_ACCOUNT` and never into this repository.
