# MURA interface direction

MURA helps a person prepare private messages and files for chosen recipients. The cabinet should feel calm, personal and dependable. It is a working application, with no sales pitch or cinematic opening inside the account.

## Established choices

- Keep the green palette: navigation #153c32, action #214d40, text #233c32, page #f6f7f3, borders #e4e8df, check-in surface #e0e8d2.
- Use locally bundled Golos Text with Arial and sans-serif fallbacks. No remote font requests. Body text 14–16px; mobile form inputs at least 16px. Page titles 32–36px, section titles 22px, card titles 18px. The user's latest direction replaces the original system-font choice while retaining the palette.
- Keep content left aligned. One obvious primary action per work area. On the overview, show check-in, capsules and recent events. Transfer policy belongs in Settings; detailed explanations belong in Help.
- Use real capsules, recipient names and actionable states. Do not add invented statistics, testimonials, security guarantees or charts to fill space. Demo data must remain visibly identified.
- Reserve the strongest color for the next action. A capsule card contains its state, title, type and recipient. Avoid repeated labels and decorative icons when text already identifies the content.
- Visuals must relate to the task: capsule artwork represents a letter, documents or access keys according to the capsule category. Do not insert generic landscape or stock photographs to fill space. Actual personal cover photos require an explicit user-selected cover workflow, which is not implemented yet.

## Writing

Use short, direct Russian with reviewed Kazakh equivalents. Explain what the person can do, not the server implementation. Buttons name actions consistently. Errors give the next useful step. Avoid slogans, abstract phrases about a digital space, ornamental punctuation, arrows appended to labels and explanations of obvious controls.

Do not remove important information to make a screen shorter: encryption status, recipient identity, irreversible actions, waiting/cancellation conditions and validation errors must be available before the relevant decision. Additional capsule delay must appear in the final review.

## Interaction and review

Motion answers a person's action: opening, closing, selecting or confirming. Capsule artwork expands into detail windows using native View Transitions where supported, with a direct fallback. Layer movement, modal movement and confirmation rings provide visible feedback. Avoid routine fade-and-rise text navigation, scroll hijacking and looping decoration. Respect reduced motion. No animation should imply a real server success when an action is only simulated.

Use visible keyboard focus, native controls and meaningful labels. Do not imply that a static account label is a dropdown. Provide keyboard access to main content. Keep long titles readable and avoid horizontal overflow at phone widths.

Before delivering a change, inspect the actual overview, capsule flow, empty/error states and settings at desktop and phone widths. Check keyboard navigation, long text and reduced-motion rules. Run existing tests and production build. Screenshots and a self-review do not replace participant usability testing.

Changes must extend `src/frontend`; backend integration must reuse this interface and the reviewed OpenAPI contract. Preserve the account and Mini App entry points and existing readiness guards.

## Owner interface refinement

The account entry has a green editorial panel with an original vector letter illustration and a separate form column. On narrow screens the illustration is hidden so the form comes first. The illustration is decorative and contains no private content or security status. Login and registration share an explicit mode selector and a persistent password visibility control.

The connected cabinet separates Capsules, People, Transfer and Settings. Transfer contains readiness details, arming, cancellation and history; Capsules retains the current state, check-in action and a route to Transfer. Missing account names produce a short prompt that opens Settings, rather than putting every channel setting above the capsule list. Empty capsule and people screens offer the relevant action directly.

Keep the established palette, local Golos font, leaf mark and existing Lucide icons. The new illustration is inline SVG with no remote asset request. Changes to the illustration on hover respect reduced motion. At phone widths, all four navigation destinations and logout remain available. These layout changes do not alter the API contract, client cryptography or channel implementations.
