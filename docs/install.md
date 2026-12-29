# Installing Errandy

[한국어](install.ko.md) · [Back to the main page](../README.md)

Installing takes quite a few steps, so please read carefully and follow along.

<details>
<summary><b>Watch the videos</b> (step numbers match the steps below; phone screens are in Korean)</summary>

**Steps 1-13: download and install (2:02)**

https://github.com/user-attachments/assets/feed8790-7960-4d7d-9c87-ab33fd6d370a

**Steps 14-19: turn on permissions (2:22)**

https://github.com/user-attachments/assets/e7ce1ec7-ad76-428e-aa35-3b5607581ec8

</details>

1. **On your phone, tap this button.** If you're reading this on a PC, see [Download with a QR code](#reading-this-on-a-pc).

   <a href="https://github.com/yesman9692/errandy/releases/latest/download/errandy.apk"><img src="media/install/button-en.svg" height="60" alt="Download the app"></a>

2. **If you see "File might be harmful", tap `Download anyway`.**

3. <a id="find-file"></a>**When the download finishes, tap `Open` in the message that appears briefly at the top.** If it's gone, in Chrome tap **⋮** at the top right, then the word **Downloads**, then **errandy.apk**. In other browsers, open the **Files** app (**My Files** on Samsung) and look in **Downloads**.

4. **If you see "your phone currently isn't allowed to install unknown apps from this source", tap `Settings`.** If you don't, go to step 6. If a Samsung phone shows "Auto Blocker", do [these steps](#samsung-auto-blocker) first.

5. **Turn on `Allow from this source`.** After turning it on, don't go back. Wait a moment and the install window appears.

6. **If you see "Do you want to install this app?", tap `Install`.** If the window doesn't appear, open errandy.apk again as in step 3.

7. **If Play Protect recommends a scan, choose to scan the app.** When the scan finishes and you're offered the choice to install, tap it. If you don't see this, go on.

8. <a id="play-protect-blocks-the-install"></a>**If you see "App blocked to protect your device" or "App not installed", close the message and go to step 9.** The next steps stop Play Protect's app scanning while you install ([notes](#play-protect-notes)).
   - If you see "Harmful app blocked", or words such as "fake", "phishing", "malicious" or "take over your device", Google's automatic scan has classified Errandy that way. If you got the file from the [official release page](https://github.com/yesman9692/errandy/releases) ([check your file](#checking-that-the-file-is-genuine)), you can open the details and choose to install anyway. If it doesn't install, go to step 9. If you see a message like this, we'd appreciate it if you [let us know](https://github.com/yesman9692/errandy/issues) what it said.
   - If you see "App installed", go to step 13.

9. **Only if step 8 blocked the install.** **Open the Play Store and tap your profile icon at the top right → `Play Protect` → the gear at the top right (`Settings`), then tap the `Scan apps with Play Protect` switch.**

10. **Choose to pause scanning or turn it off, and confirm that it's you.**

    <sub>If you pause it, it comes back on by itself the next day. If you turn it off, scanning stays off until you turn it on yourself.</sub>

11. **Open errandy.apk again as in step 3 and tap `Install`.** When you see "App installed", tap `Done`.

12. **If you're concerned about security, you can turn the `Scan apps with Play Protect` switch you turned off in step 10 back on right after installing.** If you turned it off instead of pausing it, you have to turn it on yourself. `Improve harmful app detection` just below it turns off too, so check that one as well. If step 11 didn't install the app, go to [Find the message on your screen](#find-the-message-on-your-screen).

13. **In the Settings app, search for `unknown apps`, tap `Install unknown apps`, and turn off the switch for the app you allowed in step 5 (such as Chrome).** If the same name appears again after you tap it, as on Samsung phones, tap it once more. If you skipped step 5, go on.

14. **Open Errandy and follow the app.**

15. **When Accessibility settings open, tap `Errandy` under `Installed apps` (or `Downloaded apps`), turn on the switch, then tap `Allow`.** Once it's on, go to step 19.

16. <a id="restricted"></a>**If you see "App was denied access" or "Restricted setting", close it, go back to Errandy and tap `Yes, I did`.** Do the same if there was no message but the switch is gray.

17. **Tap `Open app list` → `Errandy` → `⋮` at the top right → `Allow restricted settings`.** If it asks for your fingerprint or PIN, confirm. If you don't see ⋮, go to **Settings → Apps → Errandy** on your phone yourself.

18. **Go back to Errandy, tap `Open Accessibility again`, and turn it on as in step 15.**

19. **Finish the remaining steps in the app and connect Claude.** Follow [Connecting with ngrok](connect.md).

## Notes

- **The only place to get Errandy is the [official release page](https://github.com/yesman9692/errandy/releases).** The button in step 1 gets the file from that page. If you got the file somewhere else or someone sent it to you, delete it and start from step 1.
- <a id="play-protect-notes"></a>**Play Protect**
  - It has a feature that [automatically blocks](https://developers.google.com/android/play-protect/warning-dev-guidance) apps from outside the store if they use permissions such as accessibility or notification access. It [launched in Korea in September 2025](https://blog.google/intl/ko-kr/products/android-play-hardware/enhanced-fraud-protection-kr/) (in Korean). Errandy uses both permissions.
  - While scanning is paused or off, other apps from outside the store aren't checked either. Please don't install anything else in the meantime.
  - Google's [policy](https://developers.google.com/android/play-protect/mobile-unwanted-software) says apps shouldn't ask users to turn off Play Protect. Steps 9 to 12 conflict with that policy.
  - Even after you install it, Play Protect may disable or remove Errandy.
- **Screens differ between phones.** Button names are from standard Android, and some are described by what they do. Steps 9 to 12 were confirmed on one Samsung Galaxy phone in Korea (Android 14). You may see a similar warning one more time, even on a phone that has Play Protect turned off.
- **You need** a phone with Android 11 or later and arm64. If your company manages your phone, check its rules first.
- **There has been no outside security audit.** Screens and notifications from the apps you allow, and phone status, go to Claude. See [Known limitations](limitations.md).

### Find the message on your screen

| What you see | What to do |
|---|---|
| Only "App not installed" | Go to [step 8](#play-protect-blocks-the-install). On a Samsung phone, also check [Auto Blocker](#samsung-auto-blocker) |
| "package conflicts with an existing package" | The file is signed differently from the Errandy you already have. If it's from the official release page and you still see this, [let us know](https://github.com/yesman9692/errandy/issues) |
| "package appears to be invalid" | Delete the file and download it again from step 1 |
| "app isn't compatible with your phone" | Errandy can't run on this phone |
| It doesn't install even with scanning stopped, or the message isn't listed here | [Tell us](https://github.com/yesman9692/errandy/issues) what the message said |
| No ⋮ in step 17 | Tap **Errandy** once in Accessibility, then start again from your phone's **Settings** |

### Samsung Auto Blocker

This Samsung feature stops apps from outside the app stores from being installed or updated. While it's off, you also lose its protection against other apps. The message may differ between phones, and Errandy may stop running after you turn it back on.

1. Turn off **Settings → Security and privacy → Auto Blocker**.
2. Open errandy.apk again and continue from step 4.
3. When the install finishes, turn it back on in the same place right away.

### Updating

1. Download the new file with the button in step 1 and install it over the current app without uninstalling. If you uninstall first, your settings and connections are deleted.
2. Keep Play Protect on. If it blocks the update, follow the steps from [step 8](#play-protect-blocks-the-install).
3. Turn off the unknown apps switch as in step 13. If you stopped app scanning, see step 12.
4. An update may turn accessibility off. If Errandy says **Turn Accessibility back on**, turn on **Errandy** in Accessibility. If a message blocks it, close the message, go to **Settings → Apps → Errandy → ⋮ → Allow restricted settings**, then turn it on again.

### Turning off Errandy's permissions

| Permission | Where to turn it off | What stops |
|---|---|---|
| **Accessibility** | **Settings → Accessibility** → Installed apps (or Downloaded apps) → **Errandy** | It can't read the screen or tap |
| **Notification access** | Search **Settings** for **notification access**, then turn it off for **Errandy** | It can't read or reply to notifications, or control what's playing |
| **Unrestricted battery** | **Settings → Apps → Errandy → Battery** | Battery saving may cut the connection |

Turn off calendar and contacts under **Permissions** on the same app screen. You need accessibility, notification access and permission to show notifications to connect Claude again.

Some banking and antivirus apps won't open while accessibility is on. Turn it off just while you use them, then turn it back on.

### Checking that the file is genuine

On a PC, compare the file's SHA-256 with the value on the [release page](https://github.com/yesman9692/errandy/releases/latest). If they're different, delete the file and don't install it. If they match, your file is the one we released. It doesn't prove that the app is safe.

```sh
# Windows
certutil -hashfile errandy.apk SHA256
# macOS
shasum -a 256 errandy.apk
# Linux
sha256sum errandy.apk
# Signing fingerprint (if you have the Android developer tools)
apksigner verify --print-certs errandy.apk
```

### Uninstalling

Remove it like any other app. Its settings, connections and permissions are deleted too. The connector in Claude and your ngrok account stay, so [clean them up like this](connect.md#disconnecting).

### Reading this on a PC

Point your phone's camera at the QR code to open the release page. Tap `errandy.apk` in the **Assets** list and continue from step 2.

<img src="media/download-qr.png" width="140" alt="QR code to the release page">

If you use adb, `adb install errandy.apk` also works. It may be blocked too. Turn USB debugging off when you finish.
