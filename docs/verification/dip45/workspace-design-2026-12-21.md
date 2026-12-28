# Workspace design — 21 December 2026

The user approved the revised sign-in screen and requested the same attention for the remaining screens. The existing green palette, leaf mark, local Golos Text font and backend integration are retained.

## References and assets

Reviewed the public pages of [Linear's interface refresh](https://linear.app/changelog/2026-03-12-ui-refresh), [Proton Drive file sharing](https://proton.me/drive/file-sharing) and [1Password's product](https://1password.com/product/password-manager). The useful patterns were consistent navigation and view controls, concise headings, quiet metadata, structured file/contact information, and a clear separation between primary actions and supporting details.

These are layout references, not sources of copied photographs, screenshots, logos or illustrations. The letter illustration already used at sign-in is reused in the workspace and check-in page. The address book is a new original SVG in `components/AddressBook.tsx`. Other interface icons use the existing Lucide dependency. No external asset or font downloads were added.

## Result

- **Capsules:** a letter composition for the empty state; actual capsule count when populated; compact document rows with title, recipient and saved state. The file picker has a visible attachment area. Technical trustee information is available in a disclosure, with a short explanation beside a blocked Save button.
- **People:** an address-book composition, compact contact headings, distinct role badges, invitation response and comparison state. Counts come from the loaded workspace, not illustrative numbers.
- **Transfer:** four lifecycle stages derived only from the server state, an explicit current status, readiness issues and a structured history with separate date, time, event and channel. The indicator does not advance independently or claim completion for NOT_ARMED.
- **Settings:** profile, Telegram, SMS and activation conditions have separate blocks. Existing API actions, validation and in-place name-save feedback remain.
- **Mobile cabinet:** a compact top bar and a fixed four-destination bottom navigation. Main content has bottom clearance. Selecting a destination starts at the top of that section.
- **Mini App:** tighter headers, invitation and key sections, aligned consent, consistent buttons, safety-code display and empty-capsule artwork. Browser-only fallback copy no longer claims that the backend has not been connected; compatibility probing is in a disclosure.
- **SMS check-in:** the same mark, letter artwork and message treatment. Tokens are still read from the fragment and removed from the address. Only the explicit answer button submits an answer.

Paper motion is limited to hover interaction on the letter/address book, with transitions disabled for reduced-motion preferences. The SVGs are decorative and hidden from assistive technology. Native form controls, labelled inputs, consent and modal focus behaviour are retained. No broad WCAG-conformance claim is made.

## Validation

- 102 existing frontend tests in 18 files passed; TypeScript and production build passed. Existing shared-chunk/SDK build warnings remain.
- Hidden-browser checks used only the labelled local contract fixture, including a desktop layout and a verified 390px viewport. No new physical-phone or real Telegram run is claimed.
- Viewed empty and populated capsule screens, people, settings, transfer and the fixture event list. The displayed history entry is seeded fixture data, not an activation or delivery measurement.
- Compared three fixture people sequentially, saved a text capsule, opened its contents, closed the dialog with Escape and checked focus return. Reopened the stored capsule after password-only unlock.
- Saved the profile name without leaving Settings. Checked mobile navigation, document-row layout and horizontal overflow at the verified viewport width.
- Checked Mini App consent, Russian/Kazakh rendering and accepted a fixture invitation; the key-code screen remained available.
- Checked invalid SMS-link feedback and its focus. The valid fixture link displayed an enabled answer button; after clicking it, the UI showed a saved response and next-check timestamp.

The local Docker web image is updated from this branch. API paths, encrypted-data handling, session-unlock rules, backend activation code and notification ownership are unchanged. The subsequent [Android cabinet check](android-layout-2026-12-21/README.md) records a user-operated POCO F6 and Redmi 10C check with 14 current screenshots. It does not repeat activation or verify the redesigned Mini App on native clients.
