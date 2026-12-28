# Connect Claude (ngrok)

**English** · [한국어](connect.ko.md) · [Install guide](install.md) · [Back to README](../README.md)

This is how to let Claude reach your phone after installing Errandy. The app shows the same steps with pictures. You only need to do this once.

## Good to know first

- **I already have the Claude app. Why connect again?** Claude runs on computers across the internet, not on your phone. Even with the Claude app on the same phone, those computers need a separate way to reach Errandy before Claude can use your phone.
- **What is ngrok?** A company that provides that route. It also gives you the internet address Claude uses to find your phone. It's separate from Errandy and Claude.
- **Does it cost anything?** There's a free plan, and it doesn't need a credit card. [The free limit](https://ngrok.com/docs/pricing-limits/free-plan-limits/) is 20,000 requests and 1 GB of data a month. If you go over, it stops until next month.
- **ngrok is in a position to see what passes through.** Content such as screens and notifications is [decrypted once on ngrok's servers](https://ngrok.com/docs/universal-gateway/tls-termination/), then encrypted again. See [Known limitations](limitations.md#privacy-and-connection) for what passes through. **If you're not comfortable with that, don't connect.**
- **Don't want to sign up?** You can choose **Cloudflare** in the app. There's no sign-up, but the address changes when you turn it off and on, so you have to connect again. Cloudflare is also in a position to see the content.

## 1. Sign up for ngrok

**If you already have an ngrok account,** do only step 1 below, then tap **I have an account · Show my key**. If a login page appears, log in. If you don't see your key after that, come back to Errandy and tap the button again. Once you see your key, continue with step 2 of [part 2](#2-copy-your-key).

1. On Errandy's **"How would you like to connect Claude?"** screen, choose **ngrok** and tap **Continue with ngrok**.
2. Tap **Open the ngrok sign-up page**. Check that the address in your browser starts with `login.ngrok.com`.
3. Sign up with GitHub, Google, or your name, email and a password. If you use an email and password, you have to verify your email from the message ngrok sends before you can go on.
4. If you use an email and password, accept the terms and tap **Sign up**.

## 2. Copy your key

**The key is a long piece of text that tells ngrok this phone belongs to your account.** ngrok calls it an **Authtoken**. Treat it like a password. Don't send it to anyone, including Claude, and don't post screenshots of it.

1. After signing up, come back to Errandy and tap **I have an account · Show my key**. This opens ngrok's [authtoken page](https://dashboard.ngrok.com/get-started/your-authtoken).
2. Copy all of the long text labeled **Authtoken**.

**Signed up before, and can't see the whole key?** ngrok says it shows the full token [only once, when it's created](https://ngrok.com/docs/gateway/agent/authtokens). Create a new one in your [authtoken list](https://dashboard.ngrok.com/authtokens) and copy that. It's best not to press **Reset Authtoken**. It removes the old key, so anything still using that key [can no longer connect, and this can't be undone](https://ngrok.com/docs/errors/err_ngrok_601).

## 3. Paste it into Errandy

1. Back in Errandy, paste the key into the box under **2. Paste your key**. It's encrypted and stored only on this phone.
2. Tap **Turn on with this method** at the bottom. Your phone now gets its address.

## 4. Add the address to Claude

> On Claude Team or Enterprise, only an owner can add it. Free Claude accounts can have one custom connector.

1. In Errandy, tap **Open claude.ai in browser** and log in. Then come back and tap **I'm logged in**. If you skip the login, you may have to start the approval in part 5 over again.
2. Tap **Copy address and open Claude**. From then on, Errandy accepts a new connection for **5 minutes only**, so that not just anyone can connect. You can open it again if time runs out.
3. In Claude's **Connectors** screen, where you plug other tools into Claude, tap these in order:
   1. **+ Add**, then **Add custom connector**
   2. Paste the address, then **Continue**
   3. Check the name and sign-in method, then **Add**. If you're asked to choose a sign-in method, choose **OAuth**. It means you approve the connection yourself instead of handing over a password
   4. **Connect**

Claude's button names may change or look slightly different.

## 5. Approve it on your phone

1. If you see a page saying **You are about to visit:**, check that the address below it matches **My phone's address** in Errandy. If it's long, compare the name before the first dot, then the rest. If they match, tap **Visit Site**. **If they don't match, don't tap it. Close the page.** This page comes with free ngrok. After you tap, it stays away for 7 days.
2. The **Connect to Errandy** page in your browser shows **4 digits**. They confirm that you are the one connecting. Remember them and tap **Show approval window on phone**.
3. When **New connection request** appears on your phone, enter the digits and tap **Approve with fingerprint**. If you don't see it or it disappeared, go back to your browser, check the digits and tap **Show approval window again**. You can also get back to it from the notification with the same name or from recent apps, or by opening Errandy and tapping **A connection request is waiting**.
4. You're done when Errandy says **You're connected**. In a new Claude chat, try "Check my phone status".

When you ask from your phone, it's best to use the Claude app. If you use Claude in your phone's browser and that browser isn't turned on under 'Apps Claude can use', the browser may close during an errand.

> [!WARNING]
> **If a "New connection request" appears and you didn't start it, don't approve it**, even if someone on the phone reads you the digits. Approving lets that person control your phone.

## If you get stuck

You can also tap **I'm stuck** in the app.

| What you see | What to do |
|---|---|
| "The provider didn't accept the key" | Copy the whole key again and paste it. If that fails, create a [new one](https://dashboard.ngrok.com/authtokens) |
| "Please turn on 'Accept a new device' on your phone" | The 5 minutes are up. Tap **I'm stuck → The 5 minutes are up → Reopen for 5 minutes**, then refresh the browser |
| Claude asks you to log in after you entered the digits | Log in in the browser, then tap **Connect** again in Claude's connectors. You'll get new digits |
| "You've used this month's free ngrok limit" | It resets on the 1st. You can choose another connection method until then |
| It worked before, but the address changed | Remove the old Errandy in Claude's connectors and add it again with the new address. A saved address can't be edited |

## Disconnecting

| What you want | How |
|---|---|
| **Take a break** | Turn off **Connection** on Errandy's connection screen. With ngrok the address stays the same, so it works again when you turn it back on |
| **Disconnect this Claude** | In Errandy's connection screen, open **Connected devices** and tap **Disconnect**. You'll have to approve it again to use it later |
| **Remove it from Claude too** | In [your connectors](https://claude.ai/customize/connectors/yours), select Errandy, open the three-dot menu and choose **Remove** |
| **Stop using ngrok** | Your ngrok account and key stay even if you uninstall Errandy. Make the key stop working as described below |

**If you see a device you don't recognize,** tap **Disconnect all** in **Connected devices**. **If you lose your phone,** remove Errandy from Claude's connectors on another device, and make the key stop working too.

**Making a key stop working:** the default key from sign-up can't be deleted, [only replaced](https://ngrok.com/docs/errors/err_ngrok_601). On the [authtoken page](https://dashboard.ngrok.com/get-started/your-authtoken), press **Reset Authtoken**. The old key can then no longer connect. This can't be undone, and anything else that used the same key needs the new one. Delete extra keys you created yourself in your [authtoken list](https://dashboard.ngrok.com/authtokens).

To turn off permissions such as accessibility and notification access, see the [install guide](install.md#turning-off-errandys-permissions).
