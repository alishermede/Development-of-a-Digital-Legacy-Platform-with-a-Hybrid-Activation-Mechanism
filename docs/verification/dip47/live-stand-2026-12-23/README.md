# Live stand verification, 23 December 2026

Stand: Alisher’s Tailscale HTTPS stand. Real backend and Telegram, disposable owner account; no local Docker or bot process started and no database reset. One participant held both TRUSTED_PERSON and RECIPIENT roles, with k=1. This does not cover two independent trusted persons, k>1, iOS, or a near-limit file.

## Observed path

- Unknown login returned a visible error.
- Registration displayed a recovery key. At the user’s explicit request, test credentials were saved outside the repository. Email confirmation was completed by the user.
- Owner login, profile save without navigation, and F5 session restoration with password unlock passed.
- Telegram binding was completed on the phone and confirmed by the cabinet.
- Invitation accepted on the phone; the code supplied by the participant matched in the owner cabinet.
- Created a capsule with Russian/Kazakh text and a 264-byte TXT file. Edited the message to version 2, reopened it and confirmed the new text and original attachment. The owner’s downloaded file matched the original SHA-256.
- Armed activation, advanced scheduled/repeated/final checks through `/clock`. History reported Telegram acceptance and the cabinet reached 0/1 confirmations.
- User confirmed on phone. Cabinet showed WAITING_PERIOD, 1/1. Owner cancelled with the master password. Cabinet returned to ACTIVE and reported automatic key update. Reopened capsule still contained version 2 and the attachment.
- Advanced a second episode. It started with 0/1, so the old confirmation was not reused. User confirmed again. Advanced seven business days through `/clock`; cabinet showed RELEASED / «Данные переданы», the capsule available, and recipient notification accepted by Telegram.
- Recipient opened the capsule on the phone: the supplied screenshot shows the correct version 2 text and TXT attachment. Saving the TXT does nothing according to the user, including after refresh. Recipient file export FAILED; the full cycle is not accepted as passed.

Transport acceptance in history does not prove that every notification was delivered/read. Aibyn Samat performed the phone-side confirmations and is responsible for this verification run. Cabinet state and transitions were checked through his authenticated browser using Codex-assisted automation; Alisher’s stand supplied the backend.

## Confirmation screen finding

The participant supplied this screenshot during the second confirmation:

![Mini App before: duplicate confirmation entry and final action, ambiguous Back and adjacent role decline](mini-confirmation-before.jpg)

The initial “Подтвердить событие” stayed visible when the final confirmation step opened. “Я подтверждаю событие” and “Назад” appeared side by side, while role decline was adjacent below. “Назад” only closed the final step; it did not withdraw a recorded confirmation.

Fix: hide the entry button and role decline while the final step is open; stack the two final-step actions at full width; name the secondary action “Пока не подтверждать” (Kazakh: “Әзірге растамау”). Restore keyboard focus to the entry button after cancel or Escape. No backend, activation or signing behavior changed.

The component regression test verifies hidden competing actions, no mutation request on cancel/Escape, focus restoration and Kazakh wording. The patch has not been deployed to the stand or rechecked on the participant’s phone.

## Blocking live finding: recipient file export

![Recipient opens version 2 but Save file has no visible effect on Android](mini-file-save-failure.jpg)

The user reports that repeated taps of Save file and a refresh do not save the TXT. The capsule opens and the text decrypts correctly. This distinguishes the export failure from activation, key update or recipient decryption.

`DecryptedFile.save()` tries Web Share when advertised, then clicks a local blob download link. With a non-image it gives no notice after that fallback, and a webview can ignore the download. The exact client-side cause has not been confirmed by device diagnostics. No claim that this patch fixes file export.

Telegram’s native `downloadFile` expects an HTTPS file URL ([official API](https://core.telegram.org/bots/webapps#downloadfileparams)). Passing the local blob or the encrypted content URL does not export the decrypted attachment. A server upload of plaintext would change the confidentiality design and is not part of this UI patch.

Validation of confirmation UI patch: 342 frontend tests in 35 files passed; TypeScript and production build passed. Phone recheck of that patch is pending deployment by the stand owner.
