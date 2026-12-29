# Connect Claude (ngrok)

**English** · [한국어](connect.ko.md) · [Install guide](install.md) · [Back to README](../README.md)

You only need to do this once. The app walks you through the same steps.

<details>
<summary><b>Watch the video</b> (2:03; step numbers match the steps below; phone screens are in Korean)</summary>

https://github.com/user-attachments/assets/dd96e7c9-a3d2-4c0c-abd3-4fcbdc4ed70f

</details>

1. <a id="1-sign-up-for-ngrok"></a>**On Errandy's "How would you like to connect Claude?" screen, choose `ngrok` and tap `Continue with ngrok`.** If you already have an ngrok account, go to step 5.

2. **Tap `Open the ngrok sign-up page`.** Check that the address in your browser starts with `login.ngrok.com`.

3. **Choose one way to sign up.**
   - `Sign up with GitHub`: use your GitHub account
   - `Sign up with Google`: use your Google account
   - `Name`, `Email`, `Password`: sign up with a name, email and new password

4. **If you use an email and password, check `I accept the terms of service and privacy policy` and tap `Sign up`.** Verify your email from the message ngrok sends to go on.

5. <a id="2-copy-your-key"></a>**Come back to Errandy and tap `I have an account · Show my key`.** If a login page appears, log in. If you don't see your key after that, come back to Errandy and tap the button again.

6. **Copy all of the long text labeled `Authtoken`.** This is your key. Treat it like a password, and don't send it to anyone, including Claude. If it's hidden behind dots, tap `Copy` to copy all of it. If there's no `Copy` and you can't see the whole key, create a new one in your [authtoken list](https://dashboard.ngrok.com/authtokens) and copy that ([notes](#authtoken-notes)).

7. <a id="3-paste-it-into-errandy"></a>**Back in Errandy, paste it into the box under `2. Paste your key`.**

8. **Tap `Turn on with this method` at the bottom.** Your phone gets its address.

9. <a id="4-add-the-address-to-claude"></a>**Tap `Open claude.ai in browser` and log in, then come back and tap `I'm logged in`.**

10. **Tap `Copy address and open Claude`.** From then on, Errandy accepts a new connection for 5 minutes only. If the 5 minutes run out, [open it again](#if-you-get-stuck).

11. **On Claude's connectors screen, tap `Add` → `Add custom connector`.** On Claude Team or Enterprise, only an owner can add it.

12. **Paste the address and tap `Continue`.**

13. **Check the name and sign-in method, then tap `Add`.** If you're asked to choose a sign-in method, choose `OAuth`.

14. **If you see `Connect`, tap it.** If the next page opens right away, go to step 15.

15. <a id="5-approve-it-on-your-phone"></a>**If you see "You are about to visit:", check that the address below it matches `My phone's address` in Errandy, then tap `Visit Site`.** If the address is different, don't tap it. Close the page.

16. **Remember the 4 digits on the "Connect to Errandy" page and tap `Show approval window on phone`.**

17. **When you see "New connection request" on your phone, enter the digits and tap `Approve with fingerprint`.**
    - **Don't approve a request you didn't start.** Approving lets that person control your phone.
    - If you don't see the window or it disappeared, go back to your browser, check the digits and tap `Show approval window again`. You can also get back to it from the notification with the same name or from recent apps, or by opening Errandy and tapping `A connection request is waiting`.

18. **When Errandy says "You're connected", start a new Claude chat and try "Check my phone status".**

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
| **Remove it from Claude too** | In [your connectors](https://claude.ai/customize/connectors/yours), select Errandy, open the three-dot menu and choose **Remove**, then confirm |
| **Stop using ngrok** | Your ngrok account and key stay even if you uninstall Errandy. Make the key stop working as described below |

**If you see a device you don't recognize,** tap **Disconnect all** in **Connected devices**. **If you lose your phone,** remove Errandy from Claude's connectors on another device, and make the key stop working too.

**Making a key stop working:** the default key from sign-up can't be deleted, [only replaced](https://ngrok.com/docs/errors/err_ngrok_601). On the [authtoken page](https://dashboard.ngrok.com/get-started/your-authtoken), press **Rotate authtoken** (it used to be called **Reset Authtoken**). The old key can then no longer connect. This can't be undone, and anything else that used the same key needs the new one. Delete extra keys you created yourself in your [authtoken list](https://dashboard.ngrok.com/authtokens).

To turn off permissions such as accessibility and notification access, see the [install guide](install.md#turning-off-errandys-permissions).

<a id="good-to-know-first"></a>

## Notes

- **ngrok is in a position to see what passes through.** Content such as screens and notifications is [decrypted once on ngrok's servers](https://ngrok.com/docs/universal-gateway/tls-termination/), then encrypted again. See [Known limitations](limitations.md#privacy-and-connection) for what passes through.
- **ngrok is a company that provides the address and route Claude uses to reach your phone.** Claude runs on computers across the internet, not on your phone, so you need this route even with the Claude app on the same phone. It's separate from Errandy and Claude.
- **There's a free plan, and it doesn't need a credit card.** [The free limit](https://ngrok.com/docs/pricing-limits/free-plan-limits/) is 20,000 requests and 1 GB of data a month. If you go over, it stops until next month.
- **To connect without signing up,** choose **Cloudflare** in step 1. The address changes when you turn it off and on, so you have to connect again. Cloudflare is also in a position to see the content.
- <a id="authtoken-notes"></a>**Your key is encrypted and stored only on this phone.** ngrok says it shows the full token [only once, when it's created](https://ngrok.com/docs/gateway/agent/authtokens). **Rotate authtoken** removes the old key, so anything still using that key [can no longer connect, and this can't be undone](https://ngrok.com/docs/errors/err_ngrok_601).
- **Free Claude accounts can have one custom connector.** Claude's button names may change or look slightly different.
- **The page in step 15 comes with free ngrok.** After you tap, it stays away for 7 days.
- **When you ask from your phone, it's best to use the Claude app.** If you use Claude in your phone's browser and that browser isn't turned on under 'Apps Claude can use', the browser may close during an errand.
