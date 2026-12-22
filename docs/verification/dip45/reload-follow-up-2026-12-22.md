# Reload and surface follow-up, 22 December 2026

A page reload used to treat any failed session lookup as anonymous. Only an explicit 401 now selects normal sign-in. Network, timeout, 403 and server errors show a retry screen; the normal account forms are not displayed while session status is unknown. A successful lookup retains the existing password-only unlock and the URL section hash. No unwrapped key or password is persisted, and no backend session lifetime is changed.

The four transfer stages are numbered 1 to 4. The owner cabinet and account-entry surface use white; green navigation, emphasis and the existing illustrations remain. The layout reference was Linear's interface refresh (https://linear.app/changelog/2026-03-12-ui-refresh), particularly the separation of navigation and working content. No colour is treated as proof of AI authorship.

## Verification

113 tests in 20 files passed, including session restoration for 401 versus offline/timeout/403/500 and successful retry. TypeScript and production build passed. In a hidden browser with synthetic fixture data: registered and signed in, opened Transfer, reloaded the page, saw password-only unlock with the email already supplied, unlocked and returned to Transfer. Stage labels showed 1, 2, 3, 4; the work surface computed to rgb(255,255,255). This is not a new native-phone or production authentication test.

## Integration boundary

This is a separate PR stacked on #76 so Alisher's in-progress account features can be reconciled explicitly. Existing password/recovery/deletion/reinvite forms, backend and API contract are unchanged. In connected.tsx, the changes are limited to initial session restoration and the loading/retry render before the existing forms. The new restore helper and screen are separate files. No migration or data reset is required.