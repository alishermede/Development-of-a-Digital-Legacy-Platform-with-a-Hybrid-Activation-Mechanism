# Editorial visual redesign, 22 December 2026

The user requested a complete visual pass after sharing three Instagram reels through Alisher. Existing account, capsule, invitation, key and activation operations remain connected to the same API. The branch is stacked on #77; no backend, migrations or account-management forms were changed.

## Reference review

The public reel captions and sampled playback frames were inspected in the signed-in browser. No private conversation content, credentials, media downloads or screenshots from Instagram are included in this repository. The full spoken plugin list from the third reel was not transcribed or independently verified.

- [fifbuilds](https://www.instagram.com/p/Ddh2J6Zppgb/): the caption lists Lenis, GSAP, Vanta and React Bits. Visual examples use depth, moving objects and animated interfaces. React Bits and Lenis repositories were consulted as references. MURA uses original CSS paper layers and finite transitions; none of these packages was installed or copied.
- [marcelodesignxh](https://www.instagram.com/p/DeM4Xlhhkgu/): hero composition and moving product imagery. Applied as a large editorial entry cover with one relevant paper object and a clear separate sign-in form.
- [julianames.ai](https://www.instagram.com/p/Dg_mVstMtWf/): the caption discusses five Claude design plugins; sampled frames show contrasting typography, fine divisions, component compositions and 21st.dev. Applied as a consistent visual system, without claiming to have installed the five tools or copying a third-party design.

## Implementation

`editorial-design.css` is the isolated visual layer loaded last by the owner, Mini App and check-in entries. `ArchiveScene.tsx` is an original decorative paper/envelope/address composition; its layers use CSS and simple inline SVG geometry, with no third-party image assets or external requests. The existing leaf wordmark remains until a separate logo direction is selected.

The account entry has a dark green editorial cover, system Georgia display typography and white form surface. The workspace has a compact left rail, white work area, smaller corner radii, hairline divisions, document rows and distinct roles/statuses. Settings, modal forms, transfer and Mini App use matching typography and control shapes. Green remains reserved for navigation, actions and selected states.

Motion is finite: cover/object entrances, short section entrances and paper-layer hover movement. Native scrolling remains. No scroll hijacking, continuous rendering loop, loading animation gate or extra runtime dependency is added. Reduced-motion rules remove these transitions and restore fixed paper positions. The 320px cabinet hides decorative artwork to keep space for the text. Inputs remain at least 16px on narrow layouts to avoid focus zoom.

## Validation

- 113 tests in 20 files passed; TypeScript and production build passed. Existing SDK directive/shared-chunk build warnings remain.
- Browser inspection used only local synthetic fixtures. Inspected account entry, capsules, people, transfer, profile/channel settings, create-capsule modal, Mini App and check-in page.
- Observed 1280px desktop, 390px and 320px viewports. Document scroll width equalled client width in the checked narrow cabinet views. No input overflow in Settings at 320px. The capsule dialog fitted within the 390px viewport and kept its own scrolling.
- Registered/signed in with a fake account, saved a display name without leaving Settings, opened and closed the capsule dialog with Escape and observed focus return.
- Reopened the cabinet with the same session, used password-only unlock and returned to the requested section.
- Mini App fixture: consent was required, invitation acceptance succeeded and the registered-key/code screen appeared. Russian/Kazakh strings were inspected.
- Valid check-in fixture: page did not submit on opening; an explicit button click produced the saved-response state and disabled the button.

No native-phone run, real Telegram delivery or new release/cancellation cycle is claimed. Production CSP was not loosened; there are no new inline style attributes, remote fonts or remote media. Docker and shared bots were not started, so this branch does not interfere with Alisher's stand. A final native WebView glance remains a follow-up after integration, not a requirement to repeat the full activation cycle.

## Readability follow-up

After the merge with the account and key-update work, the newer forms and notices got the same style: password change, recovery, account deletion, person actions and dialogs, the key-update notice with the approval question, the capsule form and its question before closing.

- `--mura-muted` is now `#5b6860` and is used for all secondary text of the cabinet, the Mini App and the check-in page.
- Up to 940px wide no text is smaller than 12px and buttons are at least 44px high.
- Checked on the local fixture in Chrome at 320, 390, 768 and 1440px, 39 screens at each width: enabled text has a contrast of at least 4.5:1, and no page or dialog scrolls sideways. Decorative artwork captions and disabled controls are outside this check.
