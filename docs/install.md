# Installing Errandy

[한국어](install.ko.md) · [Back to the main page](../README.md)

You can follow this even if you have never installed an app from a file. Each step asks you to do one thing.
Button names are from standard Android and may differ slightly on your phone.

> [!IMPORTANT]
> **The only place to get Errandy is the [official release page](https://github.com/yesman9692/errandy/releases).** Its address is `github.com/yesman9692/errandy/releases`, and the download button in this guide gets the file from that page.
> If you got the file somewhere else, someone sent it to you, or you're not sure where it came from, **don't install it. Delete it and download a new one from that page.**

**Stuck?** Go to [Find the message on your screen](#find-the-message-on-your-screen).

## Please read first: Google may block the install

**Google Play Protect may block Errandy from being installed.** It has a feature that [automatically blocks](https://developers.google.com/android/play-protect/warning-dev-guidance) apps from outside the store if they use permissions such as accessibility or notification access. Google says it's active in select markets, and it [launched in Korea in September 2025](https://blog.google/intl/ko-kr/products/android-play-hardware/enhanced-fraud-protection-kr/) (in Korean). Errandy needs both permissions because it reads your screen and taps for you.

Depending on your phone, you may see one of these messages. You may also see only "App not installed". (The English wording may differ on your phone.)

- **"App blocked to protect your device".** It says the app can request access to sensitive data, which can increase the risk of identity theft or financial fraud.
- **"Harmful app blocked".** It says the app is fake and is trying to take over your device or steal your data. This is the stronger warning, and we don't know why Google judged Errandy this way.

**If it's blocked, here's what to do.**

1. Check that you downloaded the file yourself from the official release page.
2. Read [the risks and steps](#play-protect-blocks-the-install), and decide whether to install it.
3. If you decide to go ahead, follow those steps. If you pause app scanning, **turn it back on right after installing.**

A few more things to know:

- **If you're not comfortable, you don't have to install it.** If your company manages your phone, check its rules first.
- The source is public, so you can check it yourself. That doesn't guarantee that the app is safe. If you like, you can also [check](#checking-that-the-file-is-genuine) that your file is the one we released. You can also [build it yourself](../README.md#build-it-yourself), but your own build may be blocked too.

## Before you install

Even if someone you know sent you the app file, please download a new one from the official release page. If they sent a link, check that it's the address of the official release page. The real address of this guide starts with `github.com/yesman9692/errandy`.

**What is Errandy?**

- It does what you ask Claude to do **on the phone you use every day**, by looking at the screen and tapping for you.
- **You choose how much to hand over.** You can limit it to viewing only, and stop it at any time.
- **Installing it doesn't let it see your screen.** It works only after you turn on its permissions and connect Claude.
- It opens and sees **only the apps you allow.** Banking, payment and authenticator apps are blocked at first.
- Screen text, screenshots and notifications from allowed apps go to Claude, along with phone status. If you turn on those permissions, so do calendar events and contacts. See [known limitations](limitations.md).
- It is made by one independent developer. It is not made by Anthropic, the company behind Claude, and it has not had an outside security audit.

**How can you decide whether to trust it?** [All the code is public](https://github.com/yesman9692/errandy), and you can [check that your file is the one we released](#checking-that-the-file-is-genuine). If that's hard to judge, ask someone who knows about this. **If you're not comfortable, you don't have to install it.** It's also fine to stop partway.

**What you need**: a phone with Android 11 or later. Search for "Android version" in Settings to check.

## Your phone will ask several times

Errandy comes from outside the Play Store, so your phone checks with you several times. Errandy uses **permissions to read the screen and tap**, so there's a little more to confirm. This is roughly the order. You may not see all of them.

| Order | What your phone asks | To continue |
|---|---|---|
| 1 | "File might be harmful" | Check that it's `errandy.apk` from this guide's button, then **Download anyway** |
| 2 | Samsung's **Auto Blocker** | [Read about it](#samsung-auto-blocker-stops-the-install) and decide |
| 3 | "your phone currently isn't allowed to install unknown apps from this source" | **Settings** |
| 4 | A notice that you are responsible for any damage or data loss | Read it, and turn on the switch if you're comfortable |
| 5 | "Do you want to install this app?" | **Install** |
| 6 | Play Protect recommends a scan | Choose to **scan** the app |
| 7 | A gray accessibility switch | [How to allow it](#the-accessibility-switch-is-gray-or-it-says-app-was-denied-access-or-restricted-setting) |

You may see a similar warning one more time. It can appear even on a phone that has Play Protect turned off. Read each message as it appears, and continue only if you downloaded the file yourself from the official release page. If a message isn't in this guide, or something doesn't feel right, stop and [let us know](https://github.com/yesman9692/errandy/issues).

**If it says "phishing app" or "malicious app", please don't install it.** If Play Protect blocks the install, stop for now and read [this section](#play-protect-blocks-the-install) before you decide.

## 1. Download

1. **On your phone**, tap this button.

   <a href="https://github.com/yesman9692/errandy/releases/latest/download/errandy.apk"><img src="media/install/button-en.svg" height="60" alt="Download the app"></a>

2. If you see **"File might be harmful"**, check that it's `errandy.apk` from the button above. If it is, tap **Download anyway**. **If the file is from anywhere else, tap Cancel.** You can also cancel and stop here if you'd rather not go on.

   This warning appears when you download an app file. It doesn't mean the file was found to be harmful, or that it's safe. A different file can have the same name, so don't trust the name alone.

3. When the download finishes, tap **Open** in the message that appears briefly at the top.

<a id="find-file"></a>
**Missed "Open", or can't find the file?** You don't need to download it again. In Chrome, tap **⋮** at the top right, then the word **Downloads**, then **`errandy.apk`**. You don't need the arrow icon in the top row. It downloads the page you're on.

In other browsers, open the **Files** app (**My Files** on Samsung) and look in **Downloads**.

<details>
<summary>Reading this on a PC, or want to use the release page?</summary>

Point your phone's camera at the QR code, or open the [release page](https://github.com/yesman9692/errandy/releases/latest). Tap `errandy.apk` in the list called **Assets**. You don't need "Source code".

<img src="media/download-qr.png" width="140" alt="QR code to the release page">

</details>

## 2. Install

1. If you see "**your phone currently isn't allowed to install unknown apps from this source**", tap **Settings**. If you don't, go to step 3. "This source" means **the app you just opened the file with**, such as Chrome or Files.
2. Read the notice, and if you're comfortable, turn on **Allow from this source**. The notice always appears for apps from outside the store. It means no store has reviewed the app, so the decision is yours. You can turn this off again after installing. **After turning it on, don't go back. Wait a moment.**
3. "**Do you want to install this app?**" appears by itself. Tap **Install**. If the window doesn't appear or has closed, go back once. If it's still not there, in Chrome tap **⋮**, the word **Downloads**, then **`errandy.apk`** ([more](#find-file)).
4. If Play Protect recommends a scan, choose to **scan** the app. This sends the app to Google to be checked, and may take a little while. If you're offered the choice to install when it finishes, tap it. If you see **"App blocked to protect your device"**, **"Harmful app blocked"** or any other message that it's harmful or blocked, stop for now and read [this section](#play-protect-blocks-the-install). Even if you only see "App not installed", Play Protect may have blocked it.
5. When you see "**App installed**", you're done. If you paused Play Protect, **turn it back on before you open Errandy.** You can tap **Open** right away, but please don't forget part 3.

## 3. Put your settings back

You can open Errandy first and do this later. Errandy stays installed. The last screen of Errandy's first-time setup also shows **Undo what you changed to install**. This part only undoes **what you changed to install the app**. Errandy's own permissions are [turned off separately](#turning-off-errandys-permissions).

1. In the **Settings** app, search for **unknown apps** and tap **Install unknown apps**.
2. Tap the app you allowed in part 2 (such as Chrome or Files) and turn the switch off. **Open settings** on that last screen also takes you to this list.
3. On a Samsung phone, if you turned off **Auto Blocker**, turn it back on. Please don't put this one off.
4. If you paused **Play Protect**, check that [it's back on](#play-protect-blocks-the-install). Please don't put this off either.

## 4. Open it for the first time

Open Errandy and it will take you through the settings it needs, one at a time. If the accessibility switch is gray, see [this section](#the-accessibility-switch-is-gray-or-it-says-app-was-denied-access-or-restricted-setting).

Next, connect Claude. **[Connecting with ngrok](connect.md)** covers everything from signing up to disconnecting.

---

## Find the message on your screen

| What you see | Where to look |
|---|---|
| "your phone currently isn't allowed to install unknown apps from this source" | [2. Install](#2-install) |
| "Auto Blocker" (Samsung) | [Auto Blocker](#samsung-auto-blocker-stops-the-install) |
| "File might be harmful" | [1. Download](#1-download) |
| The install window closed, or you can't find the file | [Finding the file](#find-file) |
| Play Protect recommends a scan | [Step 4 of part 2](#2-install) |
| "App blocked to protect your device", "Harmful app blocked", or Play Protect says the app was blocked | [Play Protect](#play-protect-blocks-the-install) |
| "phishing app", "malicious app" | [Please stop there](#it-says-phishing-app-or-malicious-app) |
| "App not installed" | [When it doesn't install](#it-says-app-not-installed) |
| "App was denied access", "Restricted setting", or a gray switch | [Accessibility switch](#the-accessibility-switch-is-gray-or-it-says-app-was-denied-access-or-restricted-setting) |

### Samsung Auto Blocker stops the install

Auto Blocker is a Samsung feature that stops apps from outside the app stores from being installed or updated. While it's on, it may block Errandy too. We **haven't yet confirmed** what message appears, or whether Errandy keeps running after you turn it back on.

**If you'd rather not turn it off, don't install Errandy.** While it's off, you also lose its protection against other apps. If you decide to go ahead, check that the file came from this guide's download button or the release page, and turn it off only briefly.

1. Go to **Settings → Security and privacy → Auto Blocker** and turn it off.
2. Open `errandy.apk` again and install it.
3. **Turn Auto Blocker back on in the same place as soon as the install finishes.**

### Play Protect blocks the install

This is Google's protection against harmful apps. It blocks apps it considers harmful, and may block apps from outside the store that use notification or accessibility permissions. Errandy uses both. **Even if you only see "App not installed"**, Play Protect may have blocked it.

**It's fine to stop here.** Close the message and delete the file. Before you decide, please read this.

- **While scanning is paused, apps from outside the Play Store aren't checked.** That goes for other apps too, not just Errandy.
- **Google's [policy](https://developers.google.com/android/play-protect/mobile-unwanted-software) says apps shouldn't ask users to turn off Play Protect.** The steps below for pausing it conflict with that policy. We're telling you so that you can decide with that in mind.
- **Even after you install it**, Play Protect may disable or remove Errandy.
- **Your phone may behave differently.** The steps below were confirmed on one Samsung Galaxy phone in Korea (Android 14).

**If the file didn't come from the official release page, or you're not sure where it came from, please stop here.**

If you still decide to install it, do it in this order. Some buttons are described by what they do, because their names may differ on your phone.

**1. Check where the file came from.** If **you downloaded it yourself** from the [official release page](https://github.com/yesman9692/errandy/releases) or with this guide's download button, go to step 2. If not, or if you're not sure, don't install it. Delete it and download a new one from there. If you have a PC and want to check further, you can [compare the file's value](#checking-that-the-file-is-genuine). This is optional.

**2. Look at the title of the message.**
- **"Harmful app blocked"**: open the details and choose to install anyway. This applies only to this app, and Play Protect stays on. This is the stronger warning, and we haven't yet confirmed that this installs the app. If it doesn't, go to step 3.
- **"App blocked to protect your device"**, or only "App not installed": go to step 3.

**3. Pause scanning, install, and turn it back on right away.** Start when you have time to finish all of it.

1. Open the **Play Store**, tap your profile icon at the top right, then **Play Protect**, then **Settings**. Tap the **Scan apps with Play Protect** switch.
2. Choose the option that **pauses** scanning, and confirm that it's you. **Don't choose the option that turns it off.** Only the pause option says that scanning comes back on by itself the next day.
3. [Open `errandy.apk` again](#find-file) and install it. Don't install anything else in the meantime.
4. **This is the last step of the install: turn the same switch back on right away.** Do it before you open Errandy, and please don't wait for it to come back on by itself.
5. **Check that two switches are on**: **Scan apps with Play Protect**, and **Improve harmful app detection** just below it. The second one turns off along with the first. If you had it off before, you can leave it off.

**If it still doesn't install while scanning is paused, please stop there.** Turn scanning back on, then [tell us](https://github.com/yesman9692/errandy/issues) what the message said.

<details>
<summary>If you already use adb</summary>

You can also install it from a computer with `adb install errandy.apk`. This may be blocked too. Turn USB debugging off when you finish.

</details>

### It says "phishing app" or "malicious app"

**Please don't install it.** This is a different warning from Auto Blocker. Delete the file, then [tell us](https://github.com/yesman9692/errandy/issues) where you got it and what the message said.

### It says "App not installed"

It depends on the rest of the message.

- **"package conflicts with an existing package"**: the file is signed differently from the Errandy you already have. A build you made yourself and the released file are also signed differently, so neither can update the other. **First check where the file came from.** If it's not from this guide's download button or the release page, delete it. If it is, please [let us know](https://github.com/yesman9692/errandy/issues).
- **"package appears to be invalid"**: the download may be incomplete. Delete the file and [download it again](#1-download).
- **"app isn't compatible with your phone"**: Errandy can't run on this phone. It needs Android 11 or later on an arm64 phone.
- **A Play Protect message appears after you tap "Done"**: Play Protect blocked the install. This message can be hidden behind the other one. See [Play Protect](#play-protect-blocks-the-install).
- **Nothing else is shown**: on a Samsung phone, first check whether [Auto Blocker](#samsung-auto-blocker-stops-the-install) is on.

### The accessibility switch is gray, or it says "App was denied access" or "Restricted setting"

Nothing is broken. Accessibility settings hold things like larger text, but they are also where you let an app read the screen and tap. Since Android 13, apps from outside the store can't turn on powerful permissions such as accessibility right away. You can allow it if the file came from this guide's download button or the release page. If it came from anywhere else, don't.

In the app, **Can't turn it on? See how** shows the same steps with pictures. **Open app list** opens the list in step 2.

1. In Accessibility, open **Installed apps** (or Downloaded apps) and tap **Errandy** once. **Please do this first.** If you skip it, the ⋮ in step 3 may not appear. It's fine if nothing happens. If you see **"App was denied access"** or **"Restricted setting"**, close it. The name depends on the phone, but it's the same protection. **Closing it doesn't mean Errandy is on**, so please continue with step 2.
2. Go to **Settings → Apps → Errandy**. Please take this route. Even after step 1, ⋮ may be missing if you open the app info screen directly.
3. Tap **⋮** at the top right, then **Allow restricted settings**. Confirm with your fingerprint or screen lock.
4. Go back to the accessibility list, turn on **Errandy** and tap **Allow**.

If you don't see ⋮, do step 1 once more, then start from **Settings** again as in step 2. On Samsung phones it may be in a different place or have a different name.

**To undo this**, turn Errandy off in the accessibility list. It then can't read the screen or tap.

## Turning off Errandy's permissions

Use this when you want to take a break or stop using Errandy. **Connecting Claude needs accessibility, notification access and permission to show notifications, so you'll have to turn them on again to reconnect.** Unrestricted battery is optional. Uninstalling the app removes them too.

| Permission | Where to turn it off | What stops |
|---|---|---|
| **Accessibility** | **Settings → Accessibility**, then Installed apps (or Downloaded apps) → **Errandy** | It can't read the screen or tap |
| **Notification access** | Search **Settings** for **notification access**, then turn it off for **Errandy** | It can't read or reply to notifications, or control what's playing |
| **Unrestricted battery** | **Settings → Apps → Errandy → Battery**, then choose anything other than "Unrestricted" | Battery saving may cut the connection |

Names and places differ a little between phones. If you allowed calendar or contacts, turn them off under **Permissions** on the same app screen.

**Some banking and antivirus apps** won't open while an app with screen-reading permission is on. When you need one, turn off just accessibility, then turn it back on when you're done. Disconnecting Claude is [a separate step](connect.md#disconnecting).

## Updating

1. Download the new `errandy.apk` from the [release page](https://github.com/yesman9692/errandy/releases/latest).
2. Install it over the current app. If you uninstall first, the app's settings and connections are deleted.
3. If your phone asks about unknown apps from this source again, allow it as you did [when installing](#2-install).
4. On a Samsung phone, if Auto Blocker stops the update, [read about it](#samsung-auto-blocker-stops-the-install) and turn it off briefly. It **blocks updates too.**
5. **Try it with Play Protect on first.** You don't need to pause it in advance. If Play Protect recommends a scan, choose to scan the app, then tap to install when the scan finishes. Your phone may block it again. Only then, repeat [the same steps](#play-protect-blocks-the-install) and turn it back on right away.
6. When you're done, **change everything back** as in [part 3](#3-put-your-settings-back). The app doesn't remind you after an update.
7. **Check that accessibility is still on.** An update may turn it off. If it does, Errandy's main screen may say **Turn Accessibility back on**. In that case, turn it on again in this order. [More detail](#the-accessibility-switch-is-gray-or-it-says-app-was-denied-access-or-restricted-setting)
   1. In Accessibility, tap **Errandy** once first. If you see "App was denied access" or "Restricted setting", close it. Errandy isn't on yet, so keep going.
   2. Go to **Settings → Apps → Errandy → ⋮ → Allow restricted settings**.
   3. Go back to Accessibility and turn on **Errandy**.

## Uninstalling

1. Remove Errandy like any other app. **Its settings and connections are deleted too.** If you install it again, you start from the beginning.
2. Remove Errandy from Claude's **connectors** too. If you used ngrok, your account and key are still there. See [how to clean up](connect.md#disconnecting).

## Checking that the file is genuine

This is optional, and you need a PC. Compare your file's SHA-256 (a value that differs for every file) with the one on the release page. **If they're different, delete the file and don't install it.**

A match means your file is the same as the one on the release page. **It doesn't prove that the app is safe.** If someone changed the release page, the value could have been changed too.

```sh
# Windows
certutil -hashfile errandy.apk SHA256
# macOS
shasum -a 256 errandy.apk
# Linux
sha256sum errandy.apk
```

If you have the Android developer tools, you can also compare the signing fingerprint, which identifies the developer's key.

```sh
apksigner verify --print-certs errandy.apk
```
