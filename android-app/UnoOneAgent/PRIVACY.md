# Privacy

UnoOne runs its assistant on the phone. It has no UnoOne account, telemetry service or remote diagnostic log.

## On your phone

Conversation turns, notes and reminders live in the app’s private database. UnoOne uses SQLCipher and the Android keystore for protected data. Other records, including settings, the approved self number, job metadata and action receipts, are separate from the encrypted database. Protect the device with a screen lock. Avoid putting sensitive data in reminder titles. A title can appear on the lock screen or be read aloud.

For a connected mailbox, UnoOne stores the address and server in app preferences and encrypts the saved credential on the phone. The read-only connection opens the mailbox and checks its size. Mail questions can retrieve headers and, on an explicit request, part of a message. Replies may be audible. Remove the account in Mail accounts and revoke its app password at the provider when retiring a test account.

## When information leaves the app

- The optional in-app research reader is on by default. Questions such as “Who is …?” and “Who was …?” can automatically send a name to English Wikipedia. A name can be private even if it looks like a public figure’s name. Turn the reader off under **Settings → Advanced** to stop automatic name queries. Some conversational lookups may also send search terms to DuckDuckGo and read public pages.
- Explicit news requests can contact Google News. Public research can contact Google News and Wikipedia. Explicit Google searches open Chrome. Weather can send a place name or rounded coordinates to Open-Meteo. A failed connection to a public feed can be retried once with the same provider. Choose **Offline only** to block these web lookups.

- Model and speech pack downloads contact their providers. Search, news, mail, sharing and other integrations can contact services or pass information to another app when you use them.
- Selecting **Auto-send my updates to myself** permits recurring WhatsApp summaries. A summary may include reminder titles, calendar times and titles and the names of apps with recent notifications. There is no separate approval for each scheduled summary. If the phone is locked or Accessibility disconnects, UnoOne may still open WhatsApp up to two hours after the scheduled time. A local record of the slot, approval and launch attempt prevents repeat drafts. It contains no phone number or message text.
- Selecting **Send each due reminder to my WhatsApp** also permits copying individual timed reminder titles. WhatsApp may open and receive the number and draft before UnoOne can check the self-chat. An unsent draft can remain visible. A sent message is handled by WhatsApp and can be seen on linked devices.
- Turn off the individual switch to stop future copies or disable self-updates to revoke both approvals. Changing the configured number also revokes approval. These controls cannot retract drafts or messages already passed to WhatsApp.

## Access controls

Grant microphone access for speech, notification permission for alerts, and calendar read access for schedule information. Notification intake is a separate opt-in. Android Accessibility can read and act on visible screens for supported tasks, including approved self-updates. Enable it only if you understand the access it grants. Disable it through Android Settings at any time.

Choosing **Review battery use** can open Android’s request to allow background activity. Accepting is optional and can increase power use. You can still load the model manually. Review or revoke the exemption in Android battery settings.

Review saved items in UnoOne, notification visibility in Android and self-chat history in WhatsApp separately. Keep any diagnostics or backups private. Clearing app storage or uninstalling can permanently remove local data and keys. Neither action is needed for a normal same-signer update.
