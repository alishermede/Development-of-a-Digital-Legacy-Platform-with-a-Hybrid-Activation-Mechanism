# 8. UX Prototype and API Examples

| Section | Responsible |
|---|---|
| 8.1 Mockup scenarios (DIP-19) | Aibyn Samat |
| 8.2 API examples (DIP-20) | Alisher Medebaev |
| 8.3 Backend skeleton (DIP-36) | Alisher Medebaev |

## 8.1 Mockup scenarios

Additional interactive prototype: [Capsule — Figma Make](https://www.figma.com/make/4u0Ub4pIQ9f5iPrhTgmakU/Capsule?t=KBUNM5ZIrf0FA1Tj-1), supplied by Aibyn on 24.10.2026. It was created with AI assistance and complements the design frames/PNG exports below. It demonstrates interface intent; it is not evidence of implemented cryptography, real Telegram/SMS delivery or measured security/performance. The public-view access and exact scenario coverage must be checked before the committee demonstration.

Figma prototype: *https://www.figma.com/design/TUcjm1m3MKVUpHNSPEMRR0/Mura?node-id=6-2&t=i2iZQjowyfeHM3Ev-1*

PNG exports: `prototype/mockups/` (file names in the table below).

The prototype covers eight scenarios, two more than the six required by DIP-19. Each scenario follows one actor from start to finish, and each frame names the requirement it shows. The same scenarios become the tasks of the usability test (DIP-22).

Frame sizes: the owner cabinet is drawn at 360 px wide (NFR-USE-07) and the Mini App at 390 × 844 px. The interface language is Russian in the first version of the frames. The Kazakh texts are added after the Russian ones are approved and checked by a native speaker (NFR-L10N-01, NFR-L10N-05).

### S1. Owner registration

Actor: owner, web application. Requirements: FR-OWN-01, FR-CRY-02, FR-CRY-09, NFR-L10N-02.

| Frame | Screen | What it shows |
|---|---|---|
| S1-1 | Language and sign up | Language switch (RU/KZ); fields for email and master password; a one-sentence note that the master password never leaves the device |
| S1-2 | Master password strength | Strength indicator; a plain sentence that the service cannot reset this password |
| S1-3 | Confirm email | "We sent a link" screen; the account stays locked until the link is opened (FR-OWN-01) |
| S1-4 | Recovery key | Key shown once with Print and Copy buttons; the owner must enter two words from it to continue (design choice supporting NFR-USE-03; it checks that the key was saved) |
| S1-5 | Welcome | Start of the wizard (S2) |

### S2. Create the first capsule (wizard, steps 1 of 4)

Actor: owner. Requirements: FR-OWN-02, FR-OWN-03, FR-OWN-04, FR-OWN-12, NFR-USE-04, NFR-USE-03.

| Frame | Screen | What it shows |
|---|---|---|
| S2-1 | Wizard progress | Four steps with progress: capsule, trusted persons and *k*, check-in and waiting period, review; a Back button on every step |
| S2-2 | Capsule type | Five content types: credentials, instructions, files and photos, personal messages, business access |
| S2-3 | Capsule editor | Title, text field, optional checklist of instructions (FR-OWN-12), file upload with the 50 MB limit shown (NFR-CAP-01) |
| S2-4 | Recipient and release delay | Recipient picker; field "release delay after the waiting period, 0 to 365 days" with an example (FR-ACT-15) |
| S2-5 | Encryption explained | A short panel at the save button: "The capsule is locked on your device. Only the people you choose can open it." |

### S3. Add trusted persons and set k of n

Actor: owner. Requirements: FR-OWN-06, FR-ACT-04, FR-INV-02, FR-INV-07, FR-OWN-13, NFR-USE-03.

| Frame | Screen | What it shows |
|---|---|---|
| S3-1 | Trusted persons list | Empty list, button to add; counter "from 1 to 5 people" |
| S3-2 | Add a person | Name and phone number; warning that the person needs Telegram and a recommendation to choose more people than *k* (FR-OWN-13) |
| S3-3 | Choose *k* | Slider or stepper for *k*; default 2; sentence that updates with the choice, for example "Any 2 of your 3 people must confirm" |
| S3-4 | Error state | *k* larger than *n* or *n* above 5 rejected with a message |
| S3-5 | Invitation status | Per person: sent, accepted, declined, expired; resend button; banner "Not ready" while fewer than *k* have accepted (FR-INV-07) |
| S3-6 | Optional Telegram invite | Prepared message the owner sends from their own Telegram (FR-INV-03) |

### S4. Check-in and waiting period settings, then review (wizard, steps 3 and 4)

Actor: owner. Requirements: FR-OWN-07, FR-ACT-01, FR-ACT-02, FR-ACT-03, FR-ACT-05, FR-NOT-09, NFR-USE-06.

| Frame | Screen | What it shows |
|---|---|---|
| S4-1 | Check-in settings | Interval (1 to 180 days), time of day, channels (SMS, Telegram), at least one required |
| S4-2 | Total silence | Live line under the interval: "The process starts after about 10 days without an answer" for 7 days; the page shows about 4, 10 and 33 days for 1, 7 and 30 (FR-OWN-07) |
| S4-3 | Waiting period | Field from 1 to 60 days, default 7, with a one-line explanation of what happens in it |
| S4-4 | Review | Summary of capsule, people, *k*, interval and waiting period; the button "Arm" is active only when the configuration is "ready" |
| S4-5 | Dashboard, state ACTIVE | State, last and next check-in, invitation statuses, ready or not ready, all on one screen (FR-OWN-08) |

### S5. Answer the "Are you OK?" check-in

Actor: owner, Telegram and SMS. Requirements: FR-NOT-02, FR-NOT-03, FR-ACT-03, FR-ACT-16.

| Frame | Screen | What it shows |
|---|---|---|
| S5-1 | Telegram message | "Are you OK?" with one button; one tap answers |
| S5-2 | SMS text | Two segments at most (NFR-L10N-03) with the link |
| S5-3 | Link page | Single page with the "I'm OK" button; opening the link alone does nothing (FR-ACT-16) |
| S5-4 | Done | "Thank you, the next check-in is on DD.MM.YYYY" |
| S5-5 | Used or expired link | Clear message in the user's language (FR-NOT-03) |
| S5-6 | Waiting period link | The link shows that it cannot stop a running waiting period and points to the web application (FR-ACT-16) |

### S6. Accept an invitation (trusted person and recipient)

Actor: invited person, Telegram bot and Mini App. Requirements: FR-INV-02, FR-INV-04, FR-INV-05, FR-INV-06, FR-CRY-03a, FR-TRU-01, FR-TRU-06, NFR-USE-05.

| Frame | Screen | What it shows |
|---|---|---|
| S6-1 | SMS | Short explanation, name of the owner, link, mention that Telegram is needed |
| S6-2 | Welcome message | Who added the person, their role, what will be asked, that they cannot see the owner's data, that it is free, buttons Accept, Decline, More (FR-INV-04) |
| S6-3 | Share phone number | Telegram contact sharing button (FR-INV-05) |
| S6-4 | Number mismatch | Rejection when the number differs from the one the owner entered |
| S6-5 | Key created | Mini App makes the key on the phone; one sentence of explanation; no technical terms |
| S6-6 | Accepted | Role, owner name, status "accepted" (FR-TRU-01) |
| S6-7 | Help | At most three short screens: what a key share is, why the server cannot read the data, what happens if the phone is lost (FR-TRU-10) |

The path S6-2, S6-3, S6-5, S6-6 should take at most five taps (NFR-USE-05); count them on the prototype and write the number in the frame notes.

### S7. Trusted person confirms the event

Actor: trusted person, Mini App. Requirements: FR-NOT-04, FR-TRU-03, FR-TRU-04, FR-TRU-05, FR-ACT-08, FR-CRY-06, NFR-USE-05, NFR-USE-06.

| Frame | Screen | What it shows |
|---|---|---|
| S7-1 | Telegram notification | The owner did not answer check-ins, or another trusted person reported the event; the message has no capsule data (FR-NOT-07) |
| S7-2 | Confirmation screen | Plain explanation of what is being confirmed and the button "Confirm the event" (FR-TRU-03) |
| S7-3 | Are you sure | Second step that states the consequence: the data will be handed over after the waiting period unless the owner cancels (FR-TRU-04) |
| S7-4 | Sent | The screen says the confirmation was sent and shows no count of other confirmations (design choice to avoid pressure on the other trusted persons) |
| S7-5 | Withdraw | "Withdraw" button available until the waiting period starts (FR-TRU-05) |
| S7-6 | Key check | One-tap key check every 180 days: message with Open, Mini App checks and closes, short confirmation (FR-TRU-07) |

Confirmation takes three steps at most: open, confirm, "Are you sure" (NFR-USE-05).

The mockups were made before FR-ACT-17 and do not show the button "Report the event". It exists in the Mini App: it explains that missed check-ins are not needed, asks for a second tap and then opens the confirmation of S7-2.

### S8. Owner cancels during the waiting period, recipient opens the capsule

Two short flows that end the story.

Owner, web application. Requirements: FR-ACT-09, FR-ACT-10, FR-OWN-09, NFR-USE-06.

| Frame | Screen | What it shows |
|---|---|---|
| S8-1 | Email and Telegram alert | The waiting period started, days left, link to the cabinet |
| S8-2 | Dashboard, WAITING PERIOD | State with a countdown; the Cancel button is visible (not visible in RELEASED) |
| S8-3 | Cancel dialog | States the consequence (shares deleted, trusted persons notified) and asks for the master password |
| S8-4 | Back to ACTIVE | Confirmation and the history entry (FR-ACT-13) |

Recipient, Mini App. Requirements: FR-NOT-06, FR-TRU-08, FR-TRU-09, FR-CRY-07, FR-ACT-15.

| Frame | Screen | What it shows |
|---|---|---|
| S8-5 | Notification | Owner name and a link to the bot, no title or content |
| S8-6 | Capsule list | Only the recipient's capsules; a capsule under release delay appears without a title and with its date |
| S8-7 | Open capsule | Decrypted content on the screen |
| S8-8 | Download file | File download after local decryption |

### Checklist before submission

- At least six scenarios have clickable frames; S1 to S8 give eight.
- Every frame has the requirement IDs in its notes.
- The Figma link opens in a private window without an access request.
- PNG exports are in `prototype/mockups/`, named `S1-1.png`, `S2-3.png` and so on.
- The link is added at the top of section 8.1.
- Text contrast is checked (NFR-USE-08) and the owner frames are checked at 360 px (NFR-USE-07).

## 8.2 API examples

For external systems and for the Mini App the interaction is described by a REST API contract (version 0.11.0, the working contract for implementation; the pre-defense draft was version 0.1):

- Specification: [`prototype/api/openapi.yaml`](../prototype/api/openapi.yaml) — OpenAPI 3.0.3, 51 paths and 65 operations with security schemes, error format and examples (validated with `openapi-spec-validator` and Redocly CLI; can be opened in Swagger Editor).
- Explanation and example flow: [`prototype/api/README.md`](../prototype/api/README.md).

| Client | Authentication | Main endpoints | Requirements |
|---|---|---|---|
| Owner web application | Session after login with the authentication key derived from the master password | `/auth/*`, `/capsules`, `/capsules/{id}/content`, `/capsules/{id}/shares`, `/persons`, `/activation/*` | FR-CRY-12, FR-OWN-01…13, FR-ACT-01…17 |
| Telegram Mini App | Telegram init data, no account | `/mini/me`, `/mini/invitations/{token}/*`, `/mini/key-check`, `/mini/key`, `/mini/owners/{ownerId}/report-event`, `/mini/confirmations/{ownerId}`, `/mini/capsules/*` | FR-ACT-17, FR-INV-01…08, FR-CRY-03a, FR-CRY-06, FR-CRY-07, FR-CRY-10, FR-CRY-16, FR-TRU-01…10 |
| SMS check-in page | Single-use token in the link | `/checkins/{token}`, `/checkins/{token}/answer` | FR-ACT-16, FR-NOT-02, FR-NOT-03 |
| Telegram bot | Long polling in development; webhook secret in deployment | `/telegram/webhook` | FR-INV-04, FR-INV-05 |

The examples follow the scenarios above: registration (S1) sends only the authentication key and the encrypted private key; capsule creation (S2, S3) uploads ciphertext and shares sealed for each trusted person; confirmation (S7) sends shares re-encrypted on the phone for the recipients; opening a capsule (S8) returns ciphertext and sealed shares that are decrypted in the Mini App. At no step does the server receive plaintext, the master password or a private key (NFR-SEC-01).

## 8.3 Backend skeleton

The backend ([`src/backend`](../src/backend/)) implements the contract of section 8.2 one task at a time; its modules and rules are described in section 7.3 and in the [architecture decision records](adr/). It answers as follows:

| Request | Answer |
|---|---|
| `GET /api/v1/health` | 200, for example `{"status": "UP", "version": "0beb36d", "clock": {"demo": false}}`: `version` is the commit the backend was built from, `clock.demo` is `true` in the `demo` profile |
| An operation that needs a session, without a valid one | 401 `UNAUTHENTICATED` (deny by default) |
| A path or method outside the contract, or an operation that is not implemented yet | 404 `NOT_FOUND`, with or without a session; a change with a session but without its CSRF token gets 403 `CSRF` first |
| `GET/PUT /api/v1/dev/clock`, `POST /api/v1/dev/clock/advance` | Only in the `demo` profile, only on port 8081, which is reachable only from this machine, and only with the header `X-DL-Demo-Token`; on the main port they get the same 401 as above |
| `GET /api/v1/dev/owner-clock`, `POST /api/v1/dev/owner-clock/advance`, `POST /api/v1/dev/owner-clock/next-event` | Only in the `demo` profile, with the owner session: move only this owner's process (ADR 0003, point 6); without the profile an owner gets 404 |

Every error has the format of the contract, for example:

```http
HTTP/1.1 401
Content-Type: application/problem+json

{"type": "about:blank", "title": "Unauthorized", "status": 401, "code": "UNAUTHENTICATED"}
```

Owner registration and login (DIP-38) implement the `auth` operations of the contract:

- **Registration.** An owner row exists only for a confirmed email. Registration stores a pending registration for 24 hours (`V2__pending_registration.sql`) and sends a link through Mailpit; the link creates the account. The confirmation email can be sent again, and the new link replaces the old one.
- **Email.** An address is stored as typed, without spaces at the ends. The part before `@` keeps its case, so `Owner@example.kz` and `owner@example.kz` are two accounts; the domain is stored in lower case. Only printable ASCII is accepted.
- **The same answers for any address** (NFR-SEC-13). Registration, resend, login, prelogin and recovery answer in the same way whether or not the address has an account. If someone registers an address that has an account, its owner gets an email.
- **Sessions** (NFR-SEC-12). A session ends after 30 minutes without a request and 12 hours after login, by the real clock. Every change needs the CSRF token of the session, and requests without a session need the `Origin` of the web application.
- **Rate limits** (NFR-SEC-05). 10 failed attempts a minute block an account or a client address.

Capsules, persons and shares (DIP-39) implement the `capsules` and `persons` operations and the activation settings:

- **Persons.** The owner adds a trusted person or recipient by name and phone and gets a single-use link to the stand's bot, valid for 14 days. One phone is one person, who may have both roles. At most 20 persons, 5 of them trusted persons, and 20 invitations a day. The key status follows the person's key: VERIFIED only while it is the key whose safety code the owner compared.
- **Capsules.** The browser creates a capsule with its own ID, encrypted title and wrapped key. Encrypted content of up to 50,000,029 bytes is uploaded as pending and becomes current only when the shares are committed with it, in one transaction with the title and the wrapped key. The server streams the content and never holds it in memory as a whole.
- **Shares.** A commit gives one sealed share to each trusted person whose key is VERIFIED, with the owner's k. A capsule shows `sharesReady` only while this still holds: a new k, a changed key or a new verified trusted person makes it false until the owner splits the key again.

Invitations (DIP-41) connect the owner's list with the bot and the Mini App:

- **The owner's name.** The owner sets a name with `PATCH /account`; invited persons see it, and without it there is no invitation. Letters only, no digits or links, because it goes into messages to people who do not know the service.
- **The bot.** The backend polls the stand's test bot. After Start with the invitation link the bot sends the welcome message with the consent notice and asks for the phone number with a button. It counts only the sender's own contact with the invited number; then the invitation is bound to that Telegram user, and an inline button opens the Mini App with the invitation.
- **The Mini App.** Its requests carry Telegram's signed `initData`, which the backend checks and accepts for 1 hour. The person accepts with the public key generated on the phone, or declines. A decline deletes the name and phone; an invitation without an answer loses them within 24 hours after its 14 days. The owner sees the key only after acceptance and then compares its safety code.

The person's key (DIP-42) is one for every owner who accepted the person:

- **Key check.** The Mini App signs a single-use challenge with the key from SecureStorage; the server keeps the time of the last success. A failed check emails every owner, at most once a day.
- **Lost key.** The person reports it in the Mini App: the key is `LOST` for every owner, who get an email, and is never accepted again. A new key is `UNVERIFIED` until each owner compares its safety code.
- **Giving up a role.** It ends the roles with one owner, deletes the name and phone, and emails that owner.
- **SMS emulator.** Real SMS are replaced by a second test bot. A test phone starts it once and shares its own number; the invitation SMS for that number then arrives there, marked "SMS". It goes through Telegram, so it is not an independent channel and has no delivery report.

The activation engine (DIP-43, part 1) runs the owner's side of the process:

- **The owner's channels.** The owner binds Telegram with a single-use bot link and verifies an SMS number with a code.
- **Check-ins.** The scheduled check-in comes after the chosen interval, the repeated one 2 days later, the final one 1 day after that; one hour later the trusted persons are asked (AWAITING_CONFIRMATION). The owner answers with the Telegram button, the SMS link or the dashboard. A check-in that no channel delivered is not counted as missed (FR-NOT-13).
- **Cancellation and stops.** Cancellation needs the master password again and requires new capsule keys. When fewer trusted persons can still confirm every capsule than confirmations are needed, the process stops and the owner is told.

The second part runs the trusted persons' and recipients' side:

- **Report of the event.** A trusted person who knows that something happened does not wait for missed check-ins: the button "Сообщить о событии" in the Mini App asks the trusted persons at once and tells the owner (FR-ACT-17, DIP-54). A report that nobody confirms ends after 24 hours.
- **Confirmations.** Trusted persons are asked in Telegram, or by SMS when Telegram does not take the message. A confirmation counts only when it is signed with the person's key, recent, and covers exactly the capsules and recipients of the task, and when the person holds a current share of every capsule. The waiting period starts with as many counted confirmations as the largest k needs. Until then the owner is told of every confirmation and withdrawal by email, Telegram and SMS, with the count and how to cancel; changes by one person are told at most once an hour.
- **Waiting period and release.** The owner is told every day on every channel and can still cancel; without a confirmed notice the countdown pauses. Then each capsule is released to its recipients after its own delay, and they open it in the Mini App.
- **Invalid shares.** When no *k* of the shares open a released capsule, the recipient's Mini App can report them. The trusted persons who can still send a good share are asked, and their new shares reach the recipient (FR-CRY-15). The recipient is told when too few such persons are left.

The build runs 591 tests. What they check is listed in eleven reports:
- [`docs/verification/dip36/backend-skeleton.md`](verification/dip36/backend-skeleton.md);
- [`docs/verification/dip54/report-path.md`](verification/dip54/report-path.md): the report of a trusted person, its price and its gain;
- [`docs/verification/dip37/hashing.md`](verification/dip37/hashing.md): the crypto formats shared with the browser and the slow hash of the authentication key;
- [`docs/verification/dip41/invitations.md`](verification/dip41/invitations.md): the bot, `initData` and acceptance in the Mini App;
- [`docs/verification/dip42/person-key.md`](verification/dip42/person-key.md): key checks, a lost key, a new key and giving up a role;
- [`docs/verification/dip42/sms-emulator.md`](verification/dip42/sms-emulator.md): the SMS emulator and the invitation SMS;
- [`docs/verification/dip43/activation.md`](verification/dip43/activation.md): the owner's channels, check-ins, escalation, confirmations, the waiting period, the release and cancellation; [`invalid-shares.md`](verification/dip43/invalid-shares.md): new shares after the release;
- [`docs/verification/dip43/evaluation-scenarios.md`](verification/dip43/evaluation-scenarios.md): the scenarios E1–E11 and M1b, the proposed system against a timer alone;
- [`docs/verification/dip27/delivery-attempts.md`](verification/dip27/delivery-attempts.md): stored messages, their attempts and retries;
- [`docs/verification/dip39/capsules.md`](verification/dip39/capsules.md): capsules, persons, shares and settings;
- [`docs/verification/dip38/owner-auth.md`](verification/dip38/owner-auth.md): registration, login and sessions. `docker compose up --build` in the repository root starts the backend with PostgreSQL and Mailpit, every port on `127.0.0.1` only ([backend README](../src/backend/README.md#run-with-docker)).

## 8.4 Development stand

Telegram opens a Mini App only over HTTPS, and a phone cannot reach the `localhost` of a laptop. The stand (DIP-40) gives the system one HTTPS address. A web server in Docker (Caddy, [`deploy/web/`](../deploy/web/)) is the only thing the tunnel reaches:

| Path on the public address | Served by |
|---|---|
| `/`, `/mini` and the built files | The web server, from the frontend built into its image; the backend serves none of these files (NFR-SEC-08) |
| `/api/v1/**` | Passed to the backend on the same origin, so the session cookie stays `SameSite=Strict` |
| `/api/v1/dev/**` | 404 from the web server itself; the demo clock is only on port 8081 of the laptop. The three paths of the owner's clock are passed to the backend, which has them only in the `demo` profile |
| `/clock` | The page of the owner's clock: the time of the tester's own process, its next event and buttons to move it |
| Mailpit, PostgreSQL | Not reachable |

The address comes from Tailscale Funnel: it is permanent, `https://<machine>.<tailnet>.ts.net`, so the bot's menu button is set once. The fallback is a Cloudflare quick tunnel, which gives a new address at every start. `scripts/dev-stand.sh up` (or `dev-stand.ps1` on Windows) does four things:
- starts the stand;
- opens the tunnel;
- checks from the internet side that `/api/v1/dev/clock` is 404;
- sets the menu button of the developer's own test bot to the Mini App.

A stand for testers runs without the developer. Started with `--demo` and `DL_DEMO_CLOCK_SPEED=1` in `.env`, nothing moves by itself, and every tester moves their own process on `/clock` (one day, seven days, thirty days or to the next event) without affecting others. With `DL_SMTP_*` in `.env` (a separate Gmail account of the stand with an app password) the emails reach the testers' own mailboxes; the backend logs in only over STARTTLS with a checked certificate. Telegram messages come from the stand's bots and SMS from the SMS emulator bot, to which each tester subscribes their own number.

The pages are sent with a strict Content-Security-Policy. CI opens them in headless Chrome under this policy, which found one blocked library: WebAssembly for libsodium, now allowed by `'wasm-unsafe-eval'` only. Guide: [`scripts/README.md`](../scripts/README.md); checks: [`docs/verification/dip40/stand.md`](verification/dip40/stand.md).
