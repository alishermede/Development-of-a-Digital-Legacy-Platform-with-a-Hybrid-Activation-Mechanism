# Frontend ownership and integration

The existing owner cabinet in `src/frontend` is the frontend to connect to the backend. Do not replace it with a second owner UI. Aibyn maintains the owner cabinet, the account integration and Mini App interface; coordinate API changes with him.

- React/Vite entry `index.html`: cabinet, capsule draft flow, people, activity and settings. Its current in-memory data must be replaced incrementally with API-backed state.
- `connected.html`: crypto-backed registration/login/logout and the API-connected owner cabinet (capsules, people, settings). Uses the existing cabinet styles and components. `index.html` remains the explicitly local visual prototype.
- `mini.html`: Telegram role interface and storage capability check. Server validation of initData and actual invitation/confirmation flows remain required.
- Canonical API: `prototype/api/openapi.yaml`; client types currently target PR #40 v0.3.1. Production frontend and API must share one HTTPS origin, with `/api/v1` routed to the backend. GitHub Pages alone hosts only static resources.
- Client encryption stays in the browser through `src/crypto-core`; server authorization, activation readiness, timers and release guards stay authoritative on the backend.

Integration order: merge crypto/API prerequisites, merge account frontend, implement server account methods, wire the existing capsule/person/settings screens, then test actual multi-phone owner/trustee/recipient flows. Preserve explicit demo labels until the corresponding data and action use the real API.

## Interface motion

The cabinet retains its green palette and uses locally bundled Golos Text. Capsule artwork represents letters, documents or access keys according to category; no arbitrary stock photography is used. Check-in settings are a separate icon button rather than an underlined label. Native View Transitions expand capsule artwork into the detail dialog, with a direct fallback. Layer movement and a confirmation ring provide visible motion without an animation framework. These effects do not indicate a successful server action in the demo; check-in remains explicitly local. Motion is disabled under `prefers-reduced-motion`. No remote font or video request is added.

References studied on 11 December 2026:

- [UI/UX examples supplied by Aibyn](https://www.instagram.com/p/Dgsuu7HOfMY/): observed confirmation pulse and focus staging; adapted interaction ideas, no copied assets.
- [Linear interface refresh](https://linear.app/now/behind-the-latest-design-refresh): consistent action placement and quieter navigation.
- [Stripe frontend experience](https://stripe.com/blog/connect-front-end-experience): controlled motion and reduced-motion support.

The exact animation of every example in the video is not replicated. Motion is limited to useful feedback in this product.

## Content and hierarchy revision

Removed the overview statistics row and repeated transfer explainer; policy controls remain in Settings and Help. The overview now prioritizes check-in, capsules and recent events. Removed instructional subtitles for obvious actions, card category icons and repeated recipient labels. Shortened draft-flow notices while preserving the no-encryption warning. Settings show selected people by name and disclose the detailed check-in schedule on demand. The final draft review includes the per-capsule delay.

Additional references: [NN/g writing for the web](https://www.nngroup.com/articles/be-succinct-writing-for-the-web/) and [DWP hint-text guidance](https://design-system.dwp.gov.uk/guidance/hint-text). These changes apply concise, task-focused content; they have not yet been validated in a participant usability study. Kazakh copy remains subject to native-speaker review.
