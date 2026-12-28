# Frontend

Aibyn maintains the existing owner cabinet and Telegram Mini App. Preserve the green palette, shared leaf wordmark, bundled Golos font and the interface choices in DESIGN.md.

## Run and build

Install dependencies in both src/crypto-core and src/frontend. From src/frontend:

```sh
npm ci
npm test
npm run build
npm run dev
# Local labelled fixture, never a deployed backend:
npm run dev:mock
```

Normal development proxies /api to http://127.0.0.1:8080. Production must serve the built frontend and /api/v1 on the same HTTPS origin. The Vite dev proxy is not shipped in dist.

The web image (`deploy/web/Dockerfile`) type-checks the tests too, without `@types/node`; a local build also takes it from a `node_modules` of any parent folder, so it can pass where the image fails: use no Node globals or modules in `src`.

## Entries

- Production / and /connected.html use the API-backed account/cabinet entry. The visual design demo remains at the development/mock index.
- /mini (mini.html) is the Telegram role client. Bot inline buttons use /mini?invitation=<token>; the query token is removed before rendering. Raw initData is passed to the backend for verification, never replaced with client identity guesses.
- /mini?key-check=1 is the button of the bot's key-check message. The parameter is removed from the address, the check runs once by itself, and after a pass the Mini App closes unless a request waits for an answer (`src/MiniKeyCheck.tsx`). Without the parameter the same check runs silently once per opening and shows only a fault of the key.
- /checkin (checkin.html) reads the token from the fragment and removes it from the address bar. Loading issues GET only; the answer POST requires a button press.
- #confirm-email=<token> works on the production root and connected.html. Confirmation uses the API, and the token is removed from the URL. Resend has a uniform response.

## Current contract and behavior

The generated types were made from contract v0.12.0. The Mini App uses its new operation: a trusted person can report the event without waiting for missed check-ins (FR-ACT-17). Regenerate with openapi-typescript 7.13.0 from the contract version that the code targets.

The owner UI includes registration/login/logout, email confirmation/resend, name before invitations, owner-wide people (new invitation link, rename, roles, removal), encrypted capsule creation/upload/share commit, editing and deletion of saved capsules, Telegram linking, SMS verification, readiness/arming, history, check-in, password-authenticated cancellation, master password change, recovery with the recovery key and account deletion. TOTP controls are deferred. A wrong reauthentication key does not by itself end a valid session.

Client cryptography uses crypto-core. Passwords and unwrapped keys are not sent to the server. Owner keys stay in memory. Recipient selection belongs to a capsule; trusted persons and k belong to the owner. Share packages go to the complete VERIFIED trustee set, pinned by safety-code comparison in the current unlocked session.

The cabinet updates capsule keys by itself (`src/key-update.ts`, texts in `src/key-update-messages.ts`, view in `src/KeyUpdateNotice.tsx`): new capsule keys after a cancelled activation or when somebody loses a share, new shares after other changes of the trusted persons or k, and a restart of checks that the system had stopped. k and the holders that the owner approved last are kept in localStorage without secrets (`src/split-memory.ts`); a lower k or a new holder that the owner did not choose in this session needs one click, in the notice or in the capsule form. It works capsule by capsule, only with compared keys, and never retries by itself after a failure. While it runs, `OwnerApi` refuses every other write except logout and account deletion. The rules and the evidence are in docs/verification/dip47/automatic-key-update.md.

A timeout, a network error or a 5xx after a password change or an account deletion means that the result is unknown. The client reads `/auth/session` and tells the owner what is known; it does not report a failure.

The Mini App stores its identity only through SecureStorage. Replacement uses a separate pending record before PUT /mini/key; reopening reconciles an ambiguous response against /mini/me before promotion. Loss and role decline are explicit actions. Missing/corrupt keys stop the operation rather than trigger silent replacement. Confirmations cover available recipient pairs even when other recipients are blocked and send exactly the issuedAt string that was signed.

## Validation and remaining evidence

The local suite has 501 tests; TypeScript and production build pass. Frontend CI runs tests and build; simulation CI runs Node tests. The local fixture is loopback-only, in memory, labelled, omitted from production and sends no real notifications. It is not an authorization/security model. It enforces the contract rules for versions, uploads, shares, readiness, arming and cancellation, but has no timers: `POST /__mock__/process` moves the state (`state`), accepts invitations (`acceptAll`), delays writes (`writeDelay`) or fails one (`failNext`). `POST /__mock__/mini` gives the Mini App user a released capsule or a request for a new share; the caller seals the shares (`src/mini-test-release.ts`).

The API migration still needs a full run against Alisher's server and real bots. Android/iPhone SecureStorage, Blob downloads, Telegram links, TalkBack/VoiceOver, native-speaker review and cancellation/key rotation/release remain acceptance evidence. Do not report them as passed from browser fixtures. See docs/verification/dip33/mini-api-checkpoint.md, mini-device-protocol.md and docs/verification/december-24-checkpoint.md.

## Behavior worth knowing

- **Capsule form.** After a failed save the form keeps the text and the files, and "Повторить сохранение" uses the same capsule ID, so a second capsule does not appear. Closing a changed form asks first. Files are added to the ones already chosen.
- **Editing a saved capsule.** "Изменить" opens the same form with the decrypted capsule (`src/capsule-edit.ts`, `src/CapsuleEditor.tsx`). A new title or content gets a new key and version by the path of the key update (`src/capsule-version.ts`); recipients and the delay alone go by `PATCH`. If both change, removals and a longer delay are saved before the content, additions and a shorter delay after it. If nobody of the present recipients stays, a new capsule is saved and the old one is deleted. A change of another tab that the cabinet can see before a write is never overwritten; one that comes in the same moment is reported after it. A recipient whom the page does not know is shown and stays. The automatic key update waits while the form is open. The rules and the evidence are in docs/verification/dip47/capsule-editing.md.
- **Equal names.** An invitation or a rename that repeats another person's name is refused. Equal names from before are told apart by the masked phone.
- **Settings from two tabs.** The contract saves the settings as a whole and has no version. Before saving, the cabinet reads them again and sends only the fields that the owner changed on top of the present values (`src/settings-merge.ts`). If such a field has another new value on the server, nothing is saved and the form shows that value. After a save, and after a save without an answer, the form continues from the values that the server has, so the next edit is compared with them and an old value typed again is sent. A form without changes is read again once when the tab becomes visible, never by a timer: a request would keep the idle session alive. A save between this read and the write is still overwritten; only a version in the contract could prevent that.
- **Back button.** While a dialog is open, Back closes the dialog (`src/back-navigation.ts`). Without a dialog it moves between the cabinet sections.
- **What the browser stores.** `sessionStorage`: the check-in and invitation tokens until they are used, so that a reload does not lose them, and the end time of a phone code together with the owner ID. `localStorage`: the chosen language, and under `mura-key-shares:<ownerId>` the k and the holders of the key shares (IDs, public keys and numbers; deleted with the account). A browser that refuses storage is supported: `src/web-storage.ts` is the only file that reads the two properties. The recovery key, the password and capsule text are never stored.
- **A replaced key in the Mini App.** Shares stay sealed to the key they were made for. A sealed box does not tell a wrong key from damage, so the Mini App reports a capsule whose shares all fail like any other (next point). Only if the server answers that the present key is not VERIFIED does it say that the capsule was handed over for an earlier key. A confirmation task answers 404 when no recipient has a VERIFIED key, when there are no shares for the present key, or when the person is not an accepted trusted person. The answer does not say which, so the text names all three and asks not to report a key that is on the device as lost.
- **A capsule that does not open.** If no k shares rebuild the key, the Mini App asks for new ones at once (`POST /mini/capsules/{id}/invalid-shares`) and shows the answer next to the button. It sends only the shares that do not open when the others are too few, otherwise all of them. A trusted person who is asked sees "Передать часть ключа"; it signs the same format as a confirmation, so the client refuses a task of the other kind. The rules and the evidence are in docs/verification/dip47/mini-key-check-and-shares.md.
- **Mini App language.** The language chosen by hand, then the language of the Telegram account, then Russian.
- **Component tests.** A test file that starts with `// @vitest-environment mura-dom` runs in jsdom with the changes in `src/test-environment.ts`. jsdom is a development dependency and is not in the production bundle.
