# Frontend review — 27 December 2026

Implemented a shared MURA presentation layer for owner entry, cabinet, Mini App, check-in and the browser file-save page. DESIGN.md records actual tokens and component rules. Impeccable is installed in the local Codex skills directory; its context engine could not bootstrap in the restricted cache, so the review used the installed playbooks, source and browser captures rather than claiming an engine audit.

Changes include readable type, white content surfaces, pine navigation, compact archive records, distinct person roles and invitation/key states, purposeful letter motion, reduced-motion support, native controls, and safe-area-aware bottom navigation. Refresh has a visible label in both cabinet and Mini App.

## Reload behaviour

An active backend session is restored after F5. The current URL fragment is retained. A dedicated unlock view identifies the account and section and requests only the master password; after unlocking, the same section opens. This change does not persist passwords or keys, does not add automatic unlock, and does not change session timeouts. An actual 401 still requires login; network failures remain retryable without assuming logout.

## Verification

- 351 tests across 38 files passed after the visual changes and new unlock-screen tests.
- After integrating the current PR #86 dependency, 19 tests covering file export, Mini App pages and session unlocking passed.
- TypeScript check and production build passed. Existing Telegram UI directive/chunk-size warnings remain.
- Browser fixture: registration, login, name save, three key comparisons, capsule creation, section navigation, refresh, logout and reload/unlock back to Settings.
- Captures at 320/390/1440px cover entry, populated cabinet, people, settings, activation, narrow dialog, RU/KK Mini App, check-in and invalid file-save link. Narrow page and activation-step overflow checks passed.
- Independent Impeccable finish review: ship for the captured visual scope, after fixing the 11px mobile navigation labels and refreshing captures.
- Captures are local in `.impeccable/review/` (ignored); they contain only fictional fixture data.

## Boundaries

No live phone or real-backend cycle was repeated. Successful file saving is covered by existing tests, not a newly captured Android/iPhone download. Screen-reader, WebKit and browser zoom verification remain outside this local pass. No shared bots, Docker or tunnel were started. Thesis PRs #100/#101 were not edited.

## Integration

The branch includes current PR #86 as its base dependency and preserves the confirmation-action fix from PR #84. Review the design delta against #86. Merge dependencies first, then retarget/rebase this PR onto main; do not merge older file-export commits independently over the reviewed #86 fixes.
