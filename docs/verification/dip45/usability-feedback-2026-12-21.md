# Owner and Mini App usability feedback — 21 December 2026

The user reported that role and invitation status looked alike, a prior “code compared” label disappeared, refreshing Transfer left the history unchanged, F5 required another complete sign-in, authentication errors were easy to miss, and saving the owner name was disorienting. They clarified that the disappearing label was **Code compared in the owner cabinet**, not an activation confirmation.

## Changes

| Area | Result |
| --- | --- |
| People cards | Role is a compact badge; invitation response is a separate status line. Server `VERIFIED` remains visible after reload. A fresh in-memory comparison is distinguished from the server record. |
| Multiple comparisons | Comparing a second person retains the first person's pin. A lost or changed key is not accepted through a stale pin. No private key or password is persisted. |
| Refresh | Transfer state and its history are fetched together. Initial navigation, either refresh button, and a 10-second visible-page refresh use the same read-only loader. Obsolete responses cannot replace a newer page request. An unsuccessful fetch is reported. |
| F5 | A valid cookie session opens a locked-cabinet screen with the email already filled. Only the master password is requested to unlock encrypted data in memory. The current server session is checked again before unlock. Expired sessions return to regular sign-in. The current section survives reload through a URL fragment. |
| Authentication | Incorrect credentials, validation, throttling and connection failures have user-facing messages near the form. Errors have an alert role, receive focus and scroll into view. Incorrect credentials do not assert whether an account exists. |
| Owner name | The missing-name explanation survives the settings refresh. Saving shows an inline result and keeps the user in Settings. It does not silently return them to another section. |
| Invitation | Consent is a labelled native checkbox with a larger clickable container, aligned text and keyboard focus. Accept/decline buttons no longer have decorative check/cross icons. Consent is still required. |
| Key explanation | Mini App describes the 12-digit safety code as a stable key fingerprint, not an authenticator login code. The owner's comparison dialog no longer displays a ready-to-copy expected answer. The user enters the code read from the other participant. |
| Password | Registration still requires 12 characters. A visible hint explains that a phrase with spaces is accepted; paste and password-manager autocomplete remain available. |

The key protocol, backend activation engine, API contract and password minimum are unchanged. The green palette, leaf mark and typography remain. This is a targeted usability correction, not a complete visual redesign.

## Validation

- **102 frontend tests in 18 files passed**, with TypeScript and production build passing.
- New regressions cover two sequential comparisons, a lost key not affecting another person's comparison, history changing on refresh, read-only history requests, history-load failure propagation, and actionable authentication error messages.
- Hidden browser checks used the **local contract fixture**, with a 390 × 844 viewport. No real personal data, Telegram messages or live key material were used for those checks.
- Unknown-account sign-in produced a visible, focused error within the mobile viewport.
- Missing-name invitation attempt moved to Settings and retained its focused alert. Name save left `#settings` selected and showed the result next to the form.
- Two fixture trustees were compared sequentially. Both labels remained. After reload and password-only unlock, `#people` and both server verification labels remained; re-comparison for new writes was explained separately.
- Transfer navigation and the refresh control displayed history immediately. Service regression checks verify that a subsequent state/history generation replaces the previous one together; this browser run had no real activation events.
- Mini App consent enabled acceptance, Space toggled it off and disabled acceptance, and Russian/Kazakh labels were checked. There was no horizontal overflow at the tested width.
- The local Docker backend and web stand were started without deleting the database; the web image was rebuilt with these changes. Full physical-phone release and cancellation were **not rerun** during this usability pass.

Follow-up: repeat the affected flows on the actual POCO/iPhone stand after review. Screen-reader testing, the full device/key-lifecycle matrix and the broader visual redesign remain separate work.
