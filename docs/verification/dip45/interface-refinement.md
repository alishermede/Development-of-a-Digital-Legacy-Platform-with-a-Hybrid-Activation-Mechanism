# Owner interface refinement

The account entry now separates its illustration from the working form. The connected cabinet has four destinations: Capsules, People, Transfer and Settings. Transfer controls are no longer inserted above every capsule. A missing name opens a short prompt leading to Settings; the complete account/channel form stays in Settings.

The green palette, leaf mark, bundled Golos font and existing Lucide icons remain. The decorative sealed-letter illustration is original inline SVG. No remote images, new packages or API changes were introduced. The password control from the preceding change remains available after blur. The capsule open affordance uses a folder icon rather than an appended arrow.

## Validation

- TypeScript build passes.
- Existing frontend suite: 82 tests across 13 files pass. No new test count is claimed for this layout change.
- Production build passes; the existing Telegram UI directive warnings and large shared chunk warning remain.
- Local mock browser: registration, recovery acknowledgement, login, name save, three fixture-key comparisons, capsule creation and encrypted save completed.
- Invitation dialog, transfer destination and settings inspected. Escape closes the capsule dialog and returns focus to its opening button.
- Desktop, 390px and 320px layouts inspected. At phone widths the illustration is hidden, all four navigation destinations and logout remain reachable, and the checked pages have no horizontal document overflow.
- Decorative hover movement has a reduced-motion override; no live success animation is added.

These are interface checks against the loopback fixture, using synthetic identities and content. They do not establish live backend integration, notification delivery, Telegram SecureStorage behavior or successful transfer between phones. Native Kazakh review and the planned stand/device session remain outstanding. The Mini App implementation and backend modules are unchanged by this PR.
