# Known limitations

[한국어](limitations.ko.md) · [Back to README](../README.md)

Things we could not fix, or chose not to, and want you to know about.

## Claude makes the call

- Before each press, Claude answers whether it spends money, sends or deletes something, and the phone follows that answer. If Claude is wrong, money or a message can go out without asking. In "Together" too, you are left to press the money button yourself only if Claude says it is about money.
- Text on screens, web pages and notifications can mislead Claude (prompt injection).
- Things that stay on the phone, such as reading, scrolling and moving between screens, need no approval.

## What the plan does not check

- Recipients are compared only by the names Claude writes. Two chats with the same name cannot be told apart.
- A message that differs from the one in the plan does not stop the errand.
- For calls, only the name is compared. Whether the number belongs to that person is not checked.
- If the amount on screen changes while you confirm with your fingerprint, Errandy still presses as long as the button is the same.
- The absence of a "not found on screen" note does not mean the amount is right.
- If text stays in the input box after sending, it can be sent once more without asking.

## If you turn fingerprints off

- With both the start and the final fingerprint off, money can leave without you seeing anything.
- With only the start fingerprint off, messages, posts, deletions, installs and calls listed in the plan go out without asking.
- "Fingerprint for plan changes" covers 60 minutes only, and restarting the app or phone resets it. With this off as well, the plan holds back almost nothing.

## Pressing

- Where buttons overlap on a web page, a different button on top may be pressed. This includes money buttons.
- Some apps ignore presses. "Pressed" does not mean the job is finished, so check the result of payments and transfers in the app.
- Buttons that keep moving may not be pressed.

## Privacy and connection

- This is what goes to Claude:
  - Names, screen text and screenshots of the apps you allow
  - Phone status, such as the model, Android version, lock state and volume
  - With permissions you turn on separately: notifications from allowed apps, the song that's playing (from "Together" up), calendar events (title, time, place) and contacts (name, phone number)
- Screen contents and notifications of apps you haven't allowed are not sent. **Their names are**, including bank apps: when one is blocking the screen, when it appears on the home screen, recent apps, share sheet or settings, or when Claude asks whether it is installed. If you allowed the Settings app, per-app details shown there, such as usage time and battery, can also be read.
- If you connect through ngrok or Cloudflare, the traffic is decrypted once on their servers, so they are in a position to see the content and the connection token.
- Verification codes are masked in screen text and notifications only, not in screenshots. Some codes may be missed.
- Banking, payment and authentication apps are found by a known list and by name. Unknown ones can be missed, so please check your allowed list.
- When you uninstall an app, it is also removed from the apps you allowed. But if you uninstall and reinstall an allowed app while Errandy is force stopped, that app stays allowed. On phones with a Secure Folder or work profile, this may occasionally happen even without a force stop. If it does, remove the app yourself under 'Apps Claude can use'.
- PC connection tokens do not expire. Disconnect them in the app when you no longer need them.
- Errandy cannot stop someone who is holding your unlocked phone.
- Other accessibility or remote-control apps can read what Errandy shows. We suggest not running them together.

## Depends on the phone

- If the phone is locked with a PIN or fingerprint, you have to unlock it.
- When you ask from your phone, it's best to use the Claude app. If you use Claude in your phone's browser and that browser isn't turned on under 'Apps Claude can use', the browser may close during an errand.
- Battery saving may cut the connection.
- We have not tested on many phones.
