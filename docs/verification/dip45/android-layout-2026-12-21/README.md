# Android cabinet check, 21 December 2026

Aibyn checked the redesigned cabinet on POCO F6 and Redmi 10C and reported that the buttons worked. He supplied seven current cabinet screenshots per device. The screenshots were reviewed afterwards for visible layout problems.

| Area | POCO F6 | Redmi 10C |
| --- | --- | --- |
| Sign-in and cabinet access | Screenshot and user report | Screenshot and user report |
| Capsules and bottom navigation | Screenshot and user report | Screenshot and user report |
| People | Role and invitation labels visible | Role, invitation and comparison labels visible |
| Transfer and history | Released account, Telegram history | Pending check-in account, SMS history |
| Profile and activation settings | Screenshot and user report | Screenshot and user report |

No obvious text clipping or overlapping controls is visible in the supplied cabinet images. POCO was captured in Chrome; Redmi shows a browser custom tab. Browser versions and CSS viewport dimensions were not recorded. Different owner states and channel settings are visible; these images do not establish a synchronisation defect.

This session did not repeat release, cancellation, key replacement or file download, and does not verify two independent Telegram participants. The accidentally supplied Mini App screenshot at 01:44 belongs to the previous session and is excluded. No current iPhone check is claimed.

Initial prelogin requests through the new temporary tunnel returned 403 FORBIDDEN. Its exact HTTPS origin was added to the local stand allowlist while retaining origin checks. A synthetic prelogin request then returned 200. The user subsequently confirmed successful button checks. No password reset or account-data deletion was performed.

The laptop layout was inspected in a hidden browser at 1280 by 720 using synthetic local fixture data. Capsules, People, Transfer and Settings use left navigation, with two-column channel settings. The inspected document width matched its 1265px client width without horizontal overflow. This is a viewport check, not a new real-account activation test.

The browser tab title is now MURA for the owner, connected and Mini App entries; check-in already used MURA.

## POCO F6

![Sign-in](screenshots/poco-1.jpg)

![Capsules](screenshots/poco-2.jpg)

![People](screenshots/poco-3.jpg)

![Transfer](screenshots/poco-4.jpg)

![History](screenshots/poco-5.jpg)

![Profile](screenshots/poco-6.jpg)

![Activation settings](screenshots/poco-7.jpg)

## Redmi 10C

![Sign-in](screenshots/redmi-1.jpg)

![Capsules](screenshots/redmi-2.jpg)

![People](screenshots/redmi-3.jpg)

![Transfer](screenshots/redmi-4.jpg)

![History](screenshots/redmi-5.jpg)

![Profile](screenshots/redmi-6.jpg)

![Activation settings](screenshots/redmi-7.jpg)