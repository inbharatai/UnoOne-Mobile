# UnoOne Mobile · Signed beta device checklist

**Developer preview · 0.13.0-beta.3 · Build 23 · Android 9+ · ARM64**

Use the same signed APK for everyone. Its package is `com.unoone.agent.beta`. A second installation or a private unlock code is unnecessary. Each person chooses which Android permissions and accounts to connect. The [setup guide](../../../README.md#1-check-your-phone) and [test record](../../../TESTING.md) cover the current package.

## First setup

1. Check the download against the release checksum and follow the [USB installation guide](../../../README.md#install-over-usb-with-adb). Approve the installation on the phone if prompted. Open **UnoOne Mobile** with the purple eye O. Record the Android version, available storage and RAM.
2. Connect to unmetered Wi-Fi. If SmartDeploy hasn’t started, choose **Automatic model setup**. Watch the 2.59 GB Gemma 4 E2B transfer in **Model status**. Confirm that a local response works. If the model is installed but idle, load it there once.
3. Save a harmless fact, start a new chat and ask for it again. Set a two-minute reminder and check for the notification after leaving the app.
4. After the model finishes downloading, open **Set up offline voice → English → Download**. Review the pack and choose **Accept · unmetered only**. TinyASR is in the APK. The English voice, pronunciation dictionary and Hey Uno wake word download separately. Wait for **English is ready for offline conversations**. Tap the microphone, grant audio access and ask a question. In private, check that **Auto-speak** starts on unless previously disabled. Type a new question. Test **Stop reading** and verify that opening an old chat stays silent. Turn **Auto-speak** off, type a new question and test **Read last reply** manually. Choose your preferred setting before leaving. For mail, open **Mail accounts** and use **Connect and test** only with a test account you control. Keep credentials out of reports.
5. Leave **Auto-send my updates to myself** off and confirm local alerts work. To test WhatsApp, review Android Accessibility first. It can read visible screens and operate other apps. Use your own number with country code. The switch can save your choice while disconnected. Delivery requires a connection and an unlocked screen.
6. After opting in, **Test my WhatsApp setup** shows the last four digits and asks for confirmation. Confirm only for your own number. Check **Message yourself** for the single test. If the result is uncertain, inspect the chat before doing anything else. Separately opt into due titles if desired. Turning off daily updates must revoke both choices.

## Test model startup

Use a test phone without active automations. After an update or a force stop, check **Android Settings → Accessibility → Downloaded apps → UnoOne Mobile** if you use WhatsApp automation. Android can turn the service off. Review screen access before reconnecting.

Load E2B successfully and leave it selected. With the phone unlocked, stop UnoOne in Android app settings and reopen it twice, waiting for readiness each time. Leave battery optimization on. Check that E2B returns without a download or a tap on Load. Android can still reclaim memory. A locked phone, an interrupted start or low memory can defer loading. Use **Model status** to recover. Record each result separately from any phone reboot.

### Try GUI-Owl on your phone

GUI-Owl 1.5 4B is an optional experiment for screen tasks. We welcome community results, especially on phones with limited memory. You can use E2B without installing it.

1. Record your Android version, RAM and build number. Start with E2B ready. Use Wi-Fi and allow space for two files totaling about 2.95 GB plus working space.
2. Open **Model status → Planning profile** and select **GUI-Owl**. Review the download. Check that both files verify. If staged, choose **Verify & activate**. If memory is insufficient, record the warning and return to E2B.
3. Check **Resident brain** before testing. Use a test device or a screen with fictional content. Accessibility can read screens and control apps. Review permissions individually. Skip device control if you are uncomfortable granting access.
4. Try a harmless request such as “Open Calculator”. Record what you asked, what appeared and whether you needed to intervene. Stop on any unexpected action. Avoid personal messages, accounts and purchases.
5. Select **Gemma 4 E2B** again. Check **Resident brain** and try a local question. Remove any temporary permissions you granted for testing.

[Report a result or bug](https://github.com/inbharatai/UnoOne-Mobile/issues/new/choose) with the build, phone model, Android version, free memory if known and the first step that differed. Leave out identifiers, screenshots of personal data and raw logs.

## Microphone checks

- Ask “What is the day today?” and “Who is Mahatma Gandhi?” at normal speed. Try the same questions using the keyboard. If the transcript changes, compare what was heard, any proposed correction and the final answer separately.
- Enable **Review voice before sending** in **Settings → Appearance & voice**. Speak “Open Gmail”. Dismiss the result. Verify no app opened and no chat entry was created. Check that accepting a suggestion fills the empty composer and waits for Send. Clear the draft.
- On Android 12 or later, try a supported regional English profile under **Microphone**. A missing offline pack should leave a way back to **UnoOne offline**. Verify that the mic works again and that stopping speech still works.
- Report only fictional examples and app settings. Exclude private voice recordings, chat screenshots and account identifiers.

## Earlier development evidence

For the signed Beta 3 and TinyASR checks, see [the test record](../../../TESTING.md). The observations below cover earlier development builds.

Earlier in-place development builds on one Android 16 phone exercised typed chat, follow-up replacement, a persistent fact, local reminders, calendar read, note creation, a long story, hands-free date response and one authorized WhatsApp Business self-chat receipt. The observed idle window was ten minutes. The owner confirmed hearing the correct date.

A replay of the same 174-character reply had four gaps between Android audio-focus intervals. Their mean fell from about 2.76 seconds to 0.05 seconds with one-segment lookahead. This single measurement describes playback scheduling. It cannot measure audible silence, time to first sound or model speed. Cold startup still showed dropped frames. Repeat on a range of devices.

On the same handset, the next development update preserved the existing app, WhatsApp approvals and the earlier saved fact. The follow-up check exercised a fresh thread, date, calendar read, a short generated story, replay and Stop. One later playback had a gap of about 3.4 seconds between two focus requests measured from release to reacquisition. Chunking cannot guarantee gapless speech.

A later Gmail test opened the inbox read-only on the phone, reloaded the account and retrieved recent headers. No message was selected for reply. The model screen retained Gemma 4 E2B and showed it loaded on CPU. Offline Languages reported the English pack installed and hash-verified. The existing installation did not exercise a fresh model download.

The Android-only test class `PlatformTextParsingTest` checks a synthetic IMAP response and the optional GUI-Owl output format. Android rejected two regular expressions that desktop Java accepted. Android runtime tests now cover both cases.

## Acceptance checklist

Use a separate compatible test phone with informed consent and disposable data. Keep the existing development installation intact. Record each result against the exact APK hash, phone, Android version and permissions.

- [ ] Confirm a trusted release signer, matching SHA-256, arm64 Android 9+ support and a non-debug install. Exercise a first start and a same-signer update. Check startup performance.
- [ ] Check downloads, checksum failure handling, low storage, missing language packs, denied permissions and offline use. Never replace a personal model or database to test a failure.
- [ ] Try two threads, a saved fact after restart, a story with two queued questions, Stop during generation and Stop during multi-part playback. Check the microphone, wake cue, background noise and speech order.
- [ ] Try a timed alert, snooze, completion and a repeating reminder. Check after reboot, time-zone change, lock, battery saver and notification denial. Record late or missing alerts.
- [ ] Compare the agenda with a test calendar. Check a denied calendar, an empty day, an approved write to a disposable calendar and cancellation. Exercise file import and form filling with test documents.
- [ ] Confirm restricted builds have no self-send service. On the signed public beta check revocation, wrong-chat refusal, interrupted foreground and a disconnected service. A live send needs explicit permission and a dedicated self-chat. Check both daily slots and a separate due title. Avoid repeating uncertain sends.
- [ ] Test external account connectors, permission changes and any write or destructive workflows only on authorized test accounts with disposable content. Record untested features explicitly. For Gmail, check read-only connection, an empty inbox, a normal mail query, refusal and removal on the test account. Check that a damaged APK copy fails checksum comparison. Do not install it.

## Known limits and reporting

Incoming WhatsApp requests are unsupported. Android can defer or prevent cross-app delivery. Use a separate alarm for critical deadlines. A draft can persist in the destination app.

Send the maintainer a short reproduction with the APK hash, device model, OS, time, permissions, expected result and actual result. Remove private data from screenshots and logs. See [Privacy](../PRIVACY.md) and [Security](../SECURITY.md).
