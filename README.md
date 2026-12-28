<div align="center">

# Errandy

**Hand your errands to Errandy.**<br>
Claude looks at your Android phone's screen, and Errandy does the tapping.

**English** · [한국어](README.ko.md)

<img src="docs/media/errandy-en.gif" width="400" alt="Errandy splits a bill in a group chat, does English homework, and compares prices in two delivery apps">

</div>

<sub>Recorded on a real phone, with waits and some steps cut.</sub>

> [!NOTE]
> **This is the first public release.** We haven't tested it on many phones, so you may run into problems on yours. It works with Claude only for now. Errandy is an independent project. It is not made or endorsed by Anthropic.

## Try asking

- "Check what I paid for the meetup on the 12th and ask the group chat to split it"
- "Find which delivery app has this chicken cheaper and add it to the cart. I'll pay"
- "Set an alarm for 7 tomorrow morning and check my calendar"

Errandy reads the screen, taps and types in the apps you allow. It can also read notifications, set alarms, manage your calendar and look up contacts. The app on your phone connects to Claude directly, so you don't need to keep a PC running.

## Made for the phone you already use

Errands need your own apps, chats and calendar. Errandy is **made for the phone you use every day**, and that's why it has these controls:

- **You choose how much to hand over:** View only, Together or Hand over.
- **Claude sees only the apps you pick.** Banking, payment and authentication apps start out blocked.
- **You see the plan before anything is sent or paid for.** By default, it starts only after you approve with your fingerprint.
- **Payments and transfers go through your fingerprint.** By default, even in "Hand over", Errandy checks your fingerprint once more before it presses the final button that spends money.
- **You can stop it at any time.** Once you press stop, only you can resume.

See [Choose how much to hand over](#choose-how-much-to-hand-over) for details, and [Before you use it](#before-you-use-it) for what these controls can't prevent.

## Install

You need Android 11 or later on an arm64 phone, which covers most recent phones.

<a href="https://github.com/yesman9692/errandy/releases"><img src="docs/media/download-qr.png" width="160" alt="QR code to the release page"></a>

> [!IMPORTANT]
> **Google Play Protect may block the install.** It has a feature that blocks apps from outside the store when they use permissions such as accessibility. If that happens, pause app scanning for a moment, install Errandy, and turn scanning back on right away. Before you pause it, see [what to know and the steps to follow](docs/install.md#play-protect-blocks-the-install).

1. Scan the QR code with your phone, or open the [release page](https://github.com/yesman9692/errandy/releases), and download `errandy.apk`. **This page is the only place to get it.** If the file came from anywhere else or someone sent it to you, don't install it. Delete it.
2. Open the file to install it.
3. If you changed any security settings to install it, change them back.
4. Open Errandy and follow the app.

**New to this, or stuck? See the [step-by-step install guide](docs/install.md).** You can look up the message on your screen. It also covers updating and uninstalling.

Errandy is not on the Play Store. The Play Store doesn't accept apps that use the accessibility permission to let an AI plan and operate the phone on its own.

## Connect Claude

You can start for free with any of these. The app walks you through it.

| Method | Good for | Good to know |
|---|---|---|
| **ngrok** (recommended) | Everyday use | Free sign-up once. The address stays the same. The free plan allows 20,000 requests and 1 GB of data a month. |
| **Cloudflare** | A quick try | No sign-up. The address changes when you turn it off and on, so you connect again. |
| **Claude Code on PC only** | PC only | The phone and PC must be on the same Wi-Fi. It is not encrypted, so use it only on Wi-Fi you trust. |

**First time? Follow [Connecting with ngrok](docs/connect.md).** It covers signing up, copying your key, approving and disconnecting. In short:

**In the Claude app or claude.ai**

1. In Errandy, choose a method and copy the address.
2. In a browser, open Claude's [connectors](https://claude.ai/customize/connectors), choose **+ Add → Add custom connector** and paste it.
3. Type the 4 digits you see into the approval window on your phone, and confirm with your fingerprint.
4. In a new chat, try "Check my phone status".

<details>
<summary><b>In Claude Code on a PC</b></summary>

Tap **Create PC connection token** in Errandy. It gives you a command like this:

```sh
claude mcp add --transport http errandy <address>/mcp --header "Authorization: Bearer <token>"
```

Treat the token like a password, and disconnect devices you no longer use.

</details>

## Choose how much to hand over

| | What it does | The final money button |
|---|---|---|
| **View only** | Looks and tells you | Never pressed |
| **Together** (recommended) | Taps, types, sends, and goes up to the payment step | You press it |
| **Hand over** | Payments and transfers too | Errandy presses it after your fingerprint |

- **One fingerprint at the start.** If an errand sends or pays for something, Errandy first shows you the plan and asks for your fingerprint. Messages within the plan you approved are not asked about again.
- **You can reduce or turn off fingerprints in settings.** With all of them off, money may leave without asking, so Errandy warns you first.
- **You pick the apps.** Claude can't open or see apps you haven't allowed. Banking, payment and authentication apps start out blocked.
- **Stop at any time.** Press stop in the floating window or in the app, and everything halts. Only you can resume.

## Before you use it

> [!WARNING]
> **Claude decides from the screen whether something spends money or sends a message.** If it misreads the screen, or text on the screen fools it, it may press without asking. This is true in "Together" as well. Please watch anything important.

- **Your content leaves the phone.** Screen text, screenshots and notifications from apps you allow go to Claude, along with phone status. If you turn on those permissions, so do calendar events and contacts ([full list](docs/limitations.md#privacy-and-connection)). If you connect through ngrok or Cloudflare, they pass through that company, which is in a position to see them.
- **Verification codes in screenshots are not masked.** In screen text and notifications, digits that look like codes are.
- **There has been no outside security audit**, only code review and testing.

The rest is in [Known limitations](docs/limitations.md).

## Languages

The app is in English and Korean. It follows your phone's language and falls back to English.

## Build it yourself

<details>
<summary>How to build</summary>

You need JDK 17, the Android SDK (compileSdk 35), Git, Python 3, Go 1.27.4 and Android NDK 28.2.13676358.

```sh
python -I tunnel/native/build_cloudflared.py
python -I tunnel/native/build_ngrok.py
./gradlew :app:assembleDebug
```

A release build needs your own signing key.

Some `docs/` files mentioned in code comments are internal design notes that are not published.

</details>

## More

- Report a security problem: [SECURITY.md](SECURITY.md)
- Included software: [docs/licenses.md](docs/licenses.md)
- License: [Apache-2.0](LICENSE)

Claude is a trademark of Anthropic. ngrok and Cloudflare are trademarks of their owners. Apps and brands shown in the video belong to their owners, and Errandy is not affiliated with them.
