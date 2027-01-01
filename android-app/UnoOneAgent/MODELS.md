<!-- UnoOne Mobile public edition. Modified for source publication. See root NOTICE.md. -->
# Models

**Public source edition.** The public app uses basic recall. English voice setup fetches the [pronunciation dictionary](https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models) as a separate 9 MB download. It checks the digest, enforces an unpacked size limit and verifies the files before activation. See [the component guide](../../NOTICE.md).

## Phone checklist

The signed APKs use arm64-v8a and require Android 9 or newer. Gemma 4 E2B has an 8 GB RAM minimum and a 12 GB recommendation. Free space for the APK, staging, voice packs and verification is additional to the model size. Check **Model status** for live device checks.

1. Connect to unmetered Wi-Fi. On Home, choose **Automatic model setup** when offered. A separate prompt asks before a metered transfer.
2. Leave UnoOne open while it checks the file and starts the model. Open **Model status** to inspect a pause. Choose **Finish setup** if a completed download still needs verification. After an interruption, setup can reuse partial data when the server supports resuming.
3. Keep **Gemma 4 E2B** selected. Once it has loaded and passed its check on this phone, reopen UnoOne with the screen unlocked. Even with battery optimization on, UnoOne can reload E2B from storage if enough memory is free. Leave the app open until the model is ready. If startup was interrupted or this is your first load, open **Model status** and load E2B manually once. **Review battery use** is optional and can increase power use. Android can still reclaim memory.
4. Open **Settings → Appearance & voice → Manage offline languages** to review verification. Reopen the app on an unmetered connection after automatic voice setup pauses. Keep existing app data intact.

## Not enough storage

This section comes from reading the code. It has not been checked on a phone.

**What you see.** The app checks free storage before it starts and again during the transfer.

| When | Message |
|---|---|
| Before the download, from **Automatic model setup** | `Download paused. INSUFFICIENT_STORAGE` |
| Before the download, from **Model status** | The Device Check shows `Hardware preflight: INSUFFICIENT_STORAGE`, and **Accept manual risk** is disabled |
| During the download | `Install failed: Download cancelled or policy revoked; partial data preserved for resume` |
| A write fails because storage is full | `Install failed: Download interrupted while downloading` and the file name, after some retries |

The last two messages can have other causes, such as an expired approval or a lost connection. Check free storage first.

**How much is needed.** The check asks for the download size, the installed size and 1 GiB of reserve. For an invented 2,000 MB model with one file, that is 2,000 + 2,000 + 1,074 = about 5,074 MB free. The check does not subtract what has already been downloaded, so the same amount must still be free near the end. For this example, start with about 7,100 MB.

**What to do.**

1. Open Android **Settings → Storage** and look at the free space. The name can vary by phone. **Storage used** in **Model status** is only what UnoOne's models take.
2. Free space with your own photos, videos, downloads or unused apps. Do not clear UnoOne's app data, uninstall UnoOne or select **Uninstall** on a model you want to keep. Those remove models.
3. Return to **Model status** and start the same download again. Approve it again if the app asks. The transfer continues from the saved part.

**Your current model stays.** A download goes to its own partial folder. The active model changes only after the new one is complete, verified and activated, so a failed or paused download does not replace it.

Code: `AndroidModelAdmission.probe` reads the free space, `ManualAdmission.assess` compares it, and `ModelInstaller` and `ModelBundleStore` keep the partial and active files apart.

## Brain

| Profile | Runtime | Size | Where to get it |
|---|---|---|---|
| Gemma 4 E2B (default) | LiteRT-LM | 2,588 MB | in-app: Settings → Model status → download |
| GUI-Owl 1.5 4B (experimental, optional) | llama.cpp (pinned) | ~2,951 MB (decoder + projector) | `mradermacher/GUI-Owl-1.5-4B-Instruct-GGUF`: `GUI-Owl-1.5-4B-Instruct.Q4_K_M.gguf` + `GUI-Owl-1.5-4B-Instruct.mmproj-Q8_0.gguf` |

Open **Model status → Planning profile**. Choose GUI-Owl for experimental screen tasks, review its download and verify both files. Use **Verify & activate** if the bundle is staged. Startup needs enough free memory for both inference and image processing. Choose Gemma 4 E2B again for chat and drafting.

One profile runs at a time. Switching preserves installed files. Android Beta 3 uses a pinned catalog. Import a compatible GGUF in [UnoOne Power for Windows](https://github.com/inbharatai/UnoOne-Power) if you want another model. The packs below change speech support only.

## Speech on Android

The signed APK includes TinyASR and its English and Hindi recognition models. The selected voice language determines which recognizer loads. The app stages the selected files locally, verifies them and runs a silence check before activating them. The Hindi pack remains in testing. English is the downloadable baseline.

| English component | Source | Role |
| --- | --- | --- |
| `tinyasr-en` | 40.46 MB from the APK | Transcribes microphone and wake commands at 16 kHz. |
| `sherpa-kws-en` | 72.65 MB download | Detects Hey Uno. |
| `sherpa-tts-en` | Voice and pronunciation dictionary from the speech pack | Reads replies aloud. |

Choose **Set up offline voice** and review the English pack. If you already use an older beta, finish the new pack setup after updating. The app keeps earlier files. On Android 12 and newer, the microphone picker also offers optional on-device Android recognition where supported. Choose **UnoOne offline** to use TinyASR.

## Verification

Every artifact is SHA-256 checked against a pinned manifest before activation, and activation itself
requires an explicit, time-boxed approval (24 hours). When the approval lapses, the app keeps the
files and asks you to approve again.

## Licences

- Gemma: Gemma Terms of Use (Google).
- GUI-Owl: declared MIT on the model card, Apache-2.0 in the GGUF metadata — unresolved; no
  commercial-clearance claim.
- TinyASR and Sherpa-ONNX runtimes: Apache-2.0. Model and dictionary terms vary by source. See the component notices.

See `THIRD_PARTY_NOTICES.md`.
