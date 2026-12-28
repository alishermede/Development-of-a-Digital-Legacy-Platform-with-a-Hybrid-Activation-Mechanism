# Mobile cabinet check, 21 December 2026

Aibyn checked the redesigned cabinet on POCO F6 and Redmi 10C and reported that the buttons worked. He supplied seven current cabinet screenshots per device. The screenshots were reviewed afterwards for visible layout problems.

| Area | POCO F6 | Redmi 10C |
| --- | --- | --- |
| Sign-in and cabinet access | Screenshot and user report | Screenshot and user report |
| Capsules and bottom navigation | Screenshot and user report | Screenshot and user report |
| People | Role and invitation labels visible | Role, invitation and comparison labels visible |
| Transfer and history | Released account, Telegram history | Pending check-in account, SMS history |
| Profile and activation settings | Screenshot and user report | Screenshot and user report |

No obvious text clipping or overlapping controls is visible in the supplied cabinet images. POCO was captured in Chrome; Redmi shows a browser custom tab. Browser versions and CSS viewport dimensions were not recorded. Different owner states and channel settings are visible; these images do not establish a synchronisation defect.

This session did not repeat release, cancellation, key replacement or file download, and does not verify two independent Telegram participants. The accidentally supplied Mini App screenshot at 01:44 belongs to the previous session and is excluded. The later iPhone follow-up is documented below.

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
## iPhone 15 Pro follow-up

The user supplied a further set of iPhone screenshots at 19:45 and 19:49. Fifteen cabinet images are included below, covering capsules, people, transfer status, the event history, profile, Telegram/SMS cards and activation settings. The login image is deliberately excluded because it displays credentials. The image set establishes rendered cabinet access, not a newly executed release, cancellation, phone verification or notification-delivery test. Browser version and CSS viewport size were not recorded.

The role, accepted-invitation and comparison labels are visually distinct. The event list remains readable while scrolling. Some captures show the browser toolbar covering the lowest part of the fixed navigation; other captures show the complete navigation after the toolbar retracts. Reachability with the toolbar expanded has not been established from still images alone.

Two settings images show the native iOS time input wider than neighbouring inputs. A CSS correction constrains its intrinsic width, uses border-box sizing and removes the native outer appearance while retaining the native time editor. A physical iPhone recheck of this correction is not claimed. The pre-correction screenshots are retained as defect evidence.

The bot and full Mini App flow were tested in the earlier session. These cabinet screenshots do not retest the redesigned Telegram WebView. A brief open-and-scroll check there is sufficient as a follow-up; another full activation cycle or screenshot set is not required for this visual change.

![Capsules upper view](screenshots/iphone-1.jpeg)

![Capsule row and bottom navigation](screenshots/iphone-2.jpeg)

![Time input and settings footer](screenshots/iphone-3.jpeg)

![Telegram and SMS cards](screenshots/iphone-4.jpeg)

![Profile](screenshots/iphone-5.jpeg)

![Time input width defect](screenshots/iphone-6.jpeg)

![Event history](screenshots/iphone-7.jpeg)

![Event history continued](screenshots/iphone-8.jpeg)

![Event history lower view](screenshots/iphone-9.jpeg)

![Event history notifications](screenshots/iphone-10.jpeg)

![History controls](screenshots/iphone-11.jpeg)

![Released state](screenshots/iphone-12.jpeg)

![People comparison labels](screenshots/iphone-13.jpeg)

![Event history notifications continued](screenshots/iphone-14.jpeg)

![People upper view](screenshots/iphone-15.jpeg)