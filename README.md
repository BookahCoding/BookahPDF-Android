# BookahPDF for Android

A fast, simple PDF reader for Android 12 and newer. Tap a PDF in any app and you are on the page. One button saves it to the phone or to your Nextcloud.

[Ελληνικά](README.el.md) · [Download the newest version](https://github.com/BookahCoding/BookahPDF-Android/releases/latest)

## What it does

- **Reads.** Find text, select and copy, follow links, open PDFs with a password. Tap the page for the full screen. Every PDF opens again where you stopped.
- **Saves to the phone.** To Downloads, or to a folder you choose.
- **Saves to Nextcloud.** To a folder you choose. If Nextcloud can't be reached, the PDF waits in the app and is sent later. The app says "waiting" until your Nextcloud has confirmed the file.
- **Never overwrites.** If the name exists, the new file gets a number.
- **Updates itself when you ask.** Settings, Check for updates: it downloads the new version and Android asks you to install it.

It does not edit PDFs. There are no ads and no tracking. The app talks to two places only: your own Nextcloud, and GitHub when you check for updates.

## Install

1. On the phone, download the `.apk` file from the [newest release](https://github.com/BookahCoding/BookahPDF-Android/releases/latest) and open it.
2. Android asks once if your browser may install apps. Allow it, then tap Install.
3. Open a PDF from any app and choose BookahPDF, "Always" if you like.

The first save to Nextcloud asks for your server's address and opens its own sign-in page in the browser. The app never sees your password: it gets an app password, kept encrypted on the phone. You can cancel it at any time in Nextcloud, under Settings, Security.

A PDF you open is copied into the app's private storage, so that it can be opened again and sent later. Old copies are cleared away by themselves; the X in the list removes one now.

## Build it yourself

You need JDK 17 or newer and the Android SDK (platform 37).

```
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The design is in [docs/plan-1.0.md](docs/plan-1.0.md).

## Licence

[MIT](LICENSE). Libraries and themes: [docs/THIRD-PARTY-NOTICES.md](docs/THIRD-PARTY-NOTICES.md) and [docs/CREDITS.md](docs/CREDITS.md).
