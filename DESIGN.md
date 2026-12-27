---
name: "MURA"
description: "A clear working archive for letters, people and future transfer."
colors:
  pine: "#163d35"
  primary: "#205849"
  ink: "#192e29"
  muted: "#53665f"
  line: "#d5dfdb"
  paper: "#fff"
  surface: "#f3f6f5"
  selected: "#e7f1ec"
  attention: "#795619"
  attention-surface: "#fff6e5"
  error: "#8c3029"
  error-surface: "#fff1ef"
  focus: "#23765c"
typography:
  display:
    fontFamily: "\"Golos Text Variable\", sans-serif"
    fontSize: "clamp(38px, 4vw, 64px)"
    fontWeight: 500
    lineHeight: 1.13
    letterSpacing: "-.03em"
  headline:
    fontFamily: "\"Golos Text Variable\", sans-serif"
    fontSize: "clamp(32px, 3.2vw, 44px)"
    fontWeight: 600
    lineHeight: 1.12
    letterSpacing: "-.03em"
  title:
    fontSize: "24px"
    fontWeight: 550
    letterSpacing: "-.02em"
  body:
    fontFamily: "\"Golos Text Variable\", sans-serif"
    fontSize: "16px"
  label:
    fontSize: "14px"
    lineHeight: 1.6
rounded:
  chip: "4px"
  control: "8px"
  panel: "12px"
  dialog: "16px"
spacing:
  xs: "4px"
  sm: "8px"
  md: "12px"
  lg: "16px"
  xl: "24px"
  xxl: "32px"
  section: "48px"
components:
  button-primary:
    backgroundColor: "{colors.primary}"
    textColor: "{colors.paper}"
    rounded: "{rounded.control}"
    padding: "12px 18px"
  button-primary-hover:
    backgroundColor: "{colors.pine}"
  button-secondary:
    backgroundColor: "{colors.paper}"
    textColor: "{colors.primary}"
    rounded: "{rounded.control}"
    padding: "12px 18px"
  button-text:
    textColor: "{colors.primary}"
    rounded: "{rounded.control}"
    padding: "12px 18px"
  input:
    backgroundColor: "{colors.paper}"
    textColor: "{colors.ink}"
    rounded: "{rounded.control}"
    padding: "12px 14px"
  role-chip:
    backgroundColor: "{colors.surface}"
    textColor: "#354e44"
    rounded: "{rounded.chip}"
    padding: "4px 8px"
  navigation-item:
    rounded: "{rounded.control}"
    padding: "12px"
  person-card:
    backgroundColor: "{colors.paper}"
    rounded: "{rounded.panel}"
    padding: "28px"
  capsule-record:
    backgroundColor: "{colors.paper}"
    padding: "24px"
  activation-step:
    padding: "20px 16px"
---

# Design System: MURA

## Overview

**Creative North Star: "The Working Archive"**

MURA is a working personal archive with an open white canvas, a deep pine navigation rail and clear Cyrillic typography. Letters, people and server-supplied transfer state lead the composition; selected green fields and restrained amber attention surfaces support action.

The existing MURA wordmark and leaf remain the identity. The geometric letter is a quiet entry illustration; populated workspaces use document records and readable forms rather than repeated decorative introductions.

**Key Characteristics:**

- Content before ornament.
- Flat records, bounded forms and visible state.
- One Golos Text family across owner and Telegram surfaces.
- Explicit focus and reduced-motion support.

## Colors

White paper and pine establish the workspace; green marks action and selection, while amber and red carry attention and errors.

### Primary

- **Pine** (pine): desktop navigation, entry story and cabinet/auth primary hover.
- **Archive Green** (primary): actions, selected ink, verification and native control accent.

### Neutral

- **Paper**, **Quiet Surface**, **Selected Field** (paper, surface, selected): canvas, contextual sections and selected or positive feedback.
- **Archive Ink**, **Secondary Ink**, **Record Line** (ink, muted, line): reading hierarchy and structural borders.

### Semantic states

- **Amber Attention** (attention, attention-surface): unfinished prerequisites and waiting.
- **Error Red** (error, error-surface): failures with recovery text.
- **Focus Green** (focus): a 3px focus-visible outline with 3px offset.

**The State Has Words Rule.** Selection, invitation, verification and transfer states require text or structural cues alongside colour.

## Typography

**Display / Body / Label Fonts:** self-hosted Golos Text Variable with sans-serif fallback. One family supports RU and KK reading throughout; verification codes retain the family with tabular numerals and .06em tracking.

### Hierarchy

- **Display:** entry story only, using the display token and a 10ch measure.
- **Headline:** cabinet page title, using the headline token; mobile overrides are 34px below 940px and 30px below 380px. Auth is 36px, then 32px below 760px; Mini App is 32px, then 28px below 380px.
- **Title:** settings use the title token. Context headings are 22px/500, document titles 18px/550 with 1.4 line-height, and person names 20px/550.
- **Body:** 16px base; descriptions use 14–15px with 1.6–1.7 line-height. Labels use 14px. Auxiliary copy uses 12–13px; bottom navigation retains 12px labels even below 380px.

## Layout

Desktop cabinet uses a 232px pine rail, a 64px breadcrumb bar and main content bounded to 1320px with 40px 48px 72px padding. People and account sections use two columns; capsule records remain one column. Native labels sit above fields; the account profile form is bounded to 540px.

At 941–1100px main padding becomes 32px. At 940px and below the rail becomes a white brand/account header plus four-column fixed bottom navigation, with 64px minimum navigation targets and safe-area padding. Content reserves 116px plus the bottom safe area. People and account sections become one column; activation retains two columns. At 380px and below horizontal content padding becomes 16px.

Entry uses a 46%/54% split, a form bounded to 600px and a hidden story below 760px. Mini App is bounded to 680px; browser save to 560px. Frontmatter records reused spacing; contextual 20px, 28px, 36px, 40px and 72px values remain valid where authored.

## Elevation & Depth

Most surfaces are flat: white, subtle fills and single borders define records. Capsule and person hover states do not lift or scale.

### Shadow Vocabulary

- **Dialog:** 0 24px 80px #122e2930; distinguishes a blocking layer.
- **Selected auth switch:** 0 2px 5px #163d3512; a small cue for the selected authentication segment.
- **Current activation:** inset 0 -3px #205849; a structural underline.

## Shapes

Controls use 8px corners, panels 12px and dialogs 16px. Role chips use 4px; avatars and activation numbers are circular. The auth switch uses a 10px frame and 7px segments; document marks use 6px. Document rows have square joins within a clipped 12px outer list. The entry letter uses polygon folds and a circular seal.

## Components

- **Buttons — deliberate actions.** Cabinet controls have 44px minimum height, 12px 18px padding and primary, secondary or text variants. Primary hover darkens to pine; secondary hover fills selected green and strengthens the border. Mini App controls are at least 48px with 12px 16px padding; auth submit is 52px. All use the common focus outline. Disabled buttons retain native disabled behaviour and a not-allowed cursor; active press has no authored scale effect.
- **Inputs — native and legible.** Cabinet fields use 48px minimum height, 12px 14px padding and #98ada2 borders; auth fields use 52px and 14px 16px padding. Text remains 16px. Error explanations stay visible; errors do not rely on field colour alone.
- **Refresh — discoverable data updates.** Cabinet refresh shows “Обновить данные”; Mini App shows “Обновить” beside its icon. Keep the text visible, disable during pending work and retain loading/error feedback. Narrow Mini App actions may wrap rather than hide their labels.
- **Session unlock — continuity without persisted decrypted keys.** Reload keeps the authenticated route and presents its section title, account context and a separate 480px unlock panel on the quiet surface. The panel uses 12px corners, 32px desktop padding, a 52px password field and 48px submit action; recovery and logout remain visible. Below 380px panel padding becomes 24px 20px.
- **Navigation — persistent orientation.** Desktop items are at least 48px. Current navigation exposes aria-current="page" and selected fill; mobile keeps four visible labels. Inactive desktop hover uses #ffffff12.
- **Role chips — classification.** Quiet-surface bordered chips use the role-chip token; invitation acceptance and key verification remain independent text.
- **Capsule records — documents first.** A 48px by 56px document mark precedes title, recipients and persistence state. Open and delete remain separate actions. Hover fills #f7faf8; fine-pointer hover may underline the title. Mobile moves deletion below the open action.
- **People cards — identity before status.** Name and 48px avatar lead, followed by roles, invitation and verification. Padding is 28px desktop, 24px mobile and 20px on narrow screens. Names and action groups wrap.
- **Activation journey — ordered progress.** Four numbered steps become two columns below 1100px. Current state uses selected green, an inset underline and aria-current. State comes from the server; animation never advances it.
- **Feedback — readable surfaces.** Green, amber or red fills pair with borders and explanatory text. Existing live announcements and dismiss/retry actions remain. Key-update notices keep actual running, waiting, failed and completed states.
- **Mini App consent and confirmation — explicit participation.** Consent is a native checkbox in a bordered label; checked state uses selected green. Final confirmation and cancellation stack at full width. File output exposes one save action. Empty states remain plain; the final stylesheet hides decorative empty artwork.
- **Entry letter — quiet signature.** Paper enters once over 700ms and responds to fine-pointer hover or focus within the story. Its transition is 600ms; content arrival is 240ms; button colour/border transitions are 180ms. Reduced motion removes authored animation and transitions and retains a static -5deg letter rotation.

## Do's and Don'ts

### Do:

- **Do** use #205849 for primary actions and #163d35 for their cabinet/auth hover state.
- **Do** preserve visible labels, server-derived activation state, consent, cancellation and recovery.
- **Do** wrap long names, translations and verification codes within their containers.
- **Do** reserve authored entrance and letter motion for prefers-reduced-motion: no-preference.

### Don't:

- **Don't** replace the existing MURA wordmark and leaf with a medical capsule logo.
- **Don't** imply success from a person’s role or use colour as the only outcome signal.
- **Don't** add fabricated counts, testimonials, activity or security promises.
- **Don't** introduce remote fonts, stock imagery, perpetual particles or scroll hijacking.
